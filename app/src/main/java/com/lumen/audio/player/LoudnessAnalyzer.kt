package com.lumen.audio.player

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import android.util.LruCache
import java.io.File
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

object LoudnessAnalyzer {

    private const val TAG = "LoudnessAnalyzer"
    private const val TIMEOUT_US = 10000L
    private const val INV_SHORT_MAX_SQ = 1.0 / (32767.0 * 32767.0)
    private val lufsCache = LruCache<String, Float>(512)

    /**
     * Analyzes the audio file at the given path and estimates its integrated loudness in LUFS.
     * This uses a fast RMS estimation to approximate BS.1770 LUFS.
     * @param path The absolute path to the local audio file.
     * @return Estimated LUFS, or null if analysis fails.
     */
    fun analyzeLufsFast(path: String): Float? {
        val file = File(path)
        val cacheKey = if (file.isFile) "$path:${file.length()}:${file.lastModified()}" else path
        lufsCache.get(cacheKey)?.let { return it }

        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var started = false
        return try {
            extractor.setDataSource(path)

            var audioTrackIndex = -1
            var format: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME)
                if (mime?.startsWith("audio/") == true) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }

            if (audioTrackIndex < 0 || format == null) return null

            extractor.selectTrack(audioTrackIndex)
            val mimeType = format.getString(MediaFormat.KEY_MIME) ?: return null
            val codec = MediaCodec.createDecoderByType(mimeType).also { decoder = it }

            codec.configure(format, null, null, 0)
            codec.start()
            started = true

            var totalSquareSum = 0.0
            var sampleCount = 0L
            var scratch = ShortArray(4096)

            val info = MediaCodec.BufferInfo()
            var isEOS = false

            // To make it fast, we skip large chunks of audio and sample periodically
            val skipIntervalUs = 500_000L // 0.5 sec
            var nextSampleTimeUs = 0L

            var lastSeekTargetUs = -1L

            while (!isEOS) {
                if (Thread.currentThread().isInterrupted) return null
                // Seek to the next sampling point before dequeueing an input buffer and flush stale decoder state.
                val currentSampleTime = extractor.sampleTime
                if (currentSampleTime > 0 && currentSampleTime < nextSampleTimeUs && nextSampleTimeUs != lastSeekTargetUs) {
                    lastSeekTargetUs = nextSampleTimeUs
                    extractor.seekTo(nextSampleTimeUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    if (extractor.sampleTime > currentSampleTime) {
                        codec.flush()
                    }
                }
                val inputBufferId = codec.dequeueInputBuffer(TIMEOUT_US)
                if (inputBufferId >= 0) {
                    val inputBuffer = codec.getInputBuffer(inputBufferId)
                    if (inputBuffer != null) {
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inputBufferId, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isEOS = true
                        } else {
                            codec.queueInputBuffer(inputBufferId, 0, sampleSize, extractor.sampleTime, 0)
                            nextSampleTimeUs = extractor.sampleTime + skipIntervalUs
                            extractor.advance()
                        }
                    }
                }

                var outputBufferId = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                while (outputBufferId >= 0) {
                    val outputBuffer = codec.getOutputBuffer(outputBufferId)
                    if (outputBuffer != null && info.size >= 2) {
                        val slice = outputBuffer.duplicate().apply {
                            position(info.offset)
                            limit(info.offset + info.size)
                            order(ByteOrder.LITTLE_ENDIAN)
                        }
                        val shortBuffer = slice.asShortBuffer()
                        val numSamples = shortBuffer.remaining()
                        if (numSamples > scratch.size) {
                            scratch = ShortArray(numSamples)
                        }
                        shortBuffer.get(scratch, 0, numSamples)
                        var blockSum = 0L
                        for (i in 0 until numSamples) {
                            val s = scratch[i].toLong()
                            blockSum += s * s
                        }
                        totalSquareSum += blockSum.toDouble() * INV_SHORT_MAX_SQ
                        sampleCount += numSamples
                    }

                    codec.releaseOutputBuffer(outputBufferId, false)

                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        isEOS = true
                    }
                    outputBufferId = codec.dequeueOutputBuffer(info, 0)
                }
            }

            if (sampleCount == 0L || totalSquareSum <= 0.0) return null

            val meanSquare = totalSquareSum / sampleCount
            val rms = sqrt(meanSquare)

            // Convert RMS to an estimated LUFS value.
            // A full scale sine wave (0 dBFS) has an RMS of -3 dB.
            // LUFS is roughly RMS_dBFS + offset (typically around -3 to 0 depending on the material).
            val rmsDb = 20 * log10(rms)

            // Rough approximation to BS.1770
            val estimatedLufs = (rmsDb + 3.0).toFloat()
            if (estimatedLufs.isFinite()) {
                lufsCache.put(cacheKey, estimatedLufs)
            }
            return estimatedLufs
        } catch (e: Exception) {
            Log.e(TAG, "Failed to analyze LUFS", e)
            null
        } finally {
            if (started) runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }
}
