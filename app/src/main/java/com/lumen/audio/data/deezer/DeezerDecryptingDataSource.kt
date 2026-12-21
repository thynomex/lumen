package com.lumen.audio.data.deezer

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.IOException
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Reads a deezer:// stream URI over its https upstream and Blowfish-decrypts every third 2048-byte
 * chunk in memory (BF_CBC_STRIPE), mirroring the release's DeezerDecryptingDataSource.
 */
class DeezerDecryptingDataSource(private val upstream: DataSource) : DataSource by upstream {
    private val buffer = ByteArray(DeezerStreamUri.chunkSize)
    private var upstreamOpen = false
    private var blowfish: ByteArray? = null
    private val cipher: Cipher = Cipher.getInstance("Blowfish/CBC/NoPadding")
    private var chunkIndex: Long = 0
    private var buffered = 0
    private var bufferedOffset = 0
    private var bytesRemaining: Long = -1

    override fun open(dataSpec: DataSpec): Long {
        check(!upstreamOpen)
        val (https, key, salt) = DeezerStreamUri.unwrap(dataSpec.uri)
            ?: throw IOException("Invalid Deezer stream URI")
        blowfish = DeezerStreamUri.blowfishKey(key, salt)
        val position = dataSpec.position
        val chunkStart = position - position % buffer.size
        val offsetInChunk = (position - chunkStart).toInt()
        chunkIndex = chunkStart / buffer.size
        val upstreamSpec = dataSpec.buildUpon()
            .setUri(https)
            .setPosition(chunkStart)
            .setLength(alignedLength(dataSpec, chunkStart))
            .build()
        upstreamOpen = true
        val opened = upstream.open(upstreamSpec)
        if (offsetInChunk > 0) {
            if (!fillBuffer() || offsetInChunk > buffered) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            bufferedOffset = offsetInChunk
        }
        bytesRemaining = if (dataSpec.length == C_LENGTH_UNSET) {
            if (opened == C_LENGTH_UNSET) C_LENGTH_UNSET else opened - offsetInChunk
        } else dataSpec.length
        return bytesRemaining
    }

    private fun alignedLength(dataSpec: DataSpec, chunkStart: Long): Long {
        if (dataSpec.length == C_LENGTH_UNSET || dataSpec.position > Long.MAX_VALUE - dataSpec.length) return C_LENGTH_UNSET
        val end = dataSpec.position + dataSpec.length
        val padding = (buffer.size - end % buffer.size) % buffer.size
        return if (end > Long.MAX_VALUE - padding) C_LENGTH_UNSET else end + padding - chunkStart
    }

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        buffered = 0
        bufferedOffset = 0
        blowfish = null
        bytesRemaining = C_LENGTH_UNSET
        if (upstreamOpen) {
            upstreamOpen = false
            upstream.close()
        }
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!upstreamOpen || bytesRemaining == 0L) return C_RESULT_END_OF_INPUT
        if (bufferedOffset >= buffered && !fillBuffer()) return C_RESULT_END_OF_INPUT
        val available = minOf(length, buffered - bufferedOffset)
        val copied = if (bytesRemaining == C_LENGTH_UNSET) available else minOf(available.toLong(), bytesRemaining).toInt()
        System.arraycopy(buffer, bufferedOffset, target, offset, copied)
        bufferedOffset += copied
        if (bytesRemaining != C_LENGTH_UNSET) bytesRemaining -= copied
        return copied
    }

    /** Pulls the next chunk from upstream, decrypting every third chunk with the derived key. */
    private fun fillBuffer(): Boolean {
        var filled = 0
        val chunk = buffer
        while (filled < chunk.size) {
            val read = upstream.read(chunk, filled, chunk.size - filled)
            if (read == C_RESULT_END_OF_INPUT) break
            filled += read
        }
        if (filled == 0) return false
        if (filled == chunk.size && chunkIndex % 3L == 0L) {
            val key = blowfish ?: return false
            try {
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "Blowfish"), IvParameterSpec(IV))
                val blockAligned = filled - (filled % 8)
                cipher.doFinal(chunk, 0, blockAligned, chunk, 0)
            } catch (error: Exception) {
                throw IOException("Deezer chunk decryption failed at index $chunkIndex", error)
            }
        }
        chunkIndex++
        buffered = filled
        bufferedOffset = 0
        return true
    }

    companion object {
        private const val C_LENGTH_UNSET = -1L
        private const val C_RESULT_END_OF_INPUT = -1

        /** Fixed IV used by Deezer's BF_CBC_STRIPE scheme. */
        private val IV = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7)

        /** Upstream factory shared with the rest of the player. */
        fun factory(upstreamFactory: DataSource.Factory): DataSource.Factory = DataSource.Factory { DeezerDecryptingDataSource(upstreamFactory.createDataSource()) }
    }
}
