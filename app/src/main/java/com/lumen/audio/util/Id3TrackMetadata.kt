package com.lumen.audio.util

import com.lumen.audio.model.ArtistCredit
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Tag
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer

/** Read the ID3 tag's declared encoding before Android's locale-based text guessing. */
internal object Id3TrackMetadata {
    private const val MAX_TAG_BYTES = 16 * 1024 * 1024
    private const val SMALL_TAG_THRESHOLD = 64 * 1024
    private val V22_TEXT_FRAMES = setOf("TT2", "TP1", "TAL")
    private val V23_V24_TEXT_FRAMES = setOf("TIT2", "TPE1", "TALB")

    fun read(input: InputStream): LocalTrackMetadata? {
        return try {
            val stream = DataInputStream(input)
            val header = ByteArray(10).also(stream::readFully)
            val version = header[3].toInt()
            if (String(header, 0, 3, Charsets.US_ASCII) != "ID3" || version !in 2..4) return null
            val flags = header[5].toInt() and 0xFF
            var size = 0
            for (index in 6..9) {
                val byte = header[index].toInt()
                if (byte < 0) return null // The size uses seven bits per byte.
                size = (size shl 7) or byte
            }
            if (size !in 1..MAX_TAG_BYTES) return null

            val packet = if (size <= SMALL_TAG_THRESHOLD || (flags and 0xC0) != 0) {
                header.copyOf(header.size + size).also { stream.readFully(it, header.size, size) }
            } else {
                streamFilteredFrames(stream, header, version, size) ?: return null
            }
            val buffer = ByteBuffer.wrap(packet)
            val tag = when (version) {
                2 -> ID3v22Tag(buffer, "local audio")
                3 -> ID3v23Tag(buffer, "local audio")
                else -> ID3v24Tag(buffer, "local audio")
            }
            val artists = tag.getAll(FieldKey.ARTIST).mapNotNull(ArtistCredit::known).distinct()
            LocalTrackMetadata(tag.getFirst(FieldKey.TITLE), artists.joinToString(", "), tag.getFirst(FieldKey.ALBUM))
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Streams ID3v2 frames and skips binary payloads (such as multi-MB APIC artwork)
     * so only title/artist/album frames are materialized in memory.
     */
    private fun streamFilteredFrames(
        stream: DataInputStream,
        header: ByteArray,
        version: Int,
        tagSize: Int
    ): ByteArray? {
        val frameHeaderSize = if (version == 2) 6 else 10
        val kept = ByteArrayOutputStream(2048)
        kept.write(header, 0, 10)
        val frameHeader = ByteArray(frameHeaderSize)
        var remaining = tagSize
        while (remaining >= frameHeaderSize) {
            stream.readFully(frameHeader, 0, frameHeaderSize)
            remaining -= frameHeaderSize
            if (frameHeader[0].toInt() == 0) break // Padding reached.
            val frameId = if (version == 2) {
                String(frameHeader, 0, 3, Charsets.US_ASCII)
            } else {
                String(frameHeader, 0, 4, Charsets.US_ASCII)
            }
            val frameSize = when (version) {
                2 -> ((frameHeader[3].toInt() and 0xFF) shl 16) or
                    ((frameHeader[4].toInt() and 0xFF) shl 8) or
                    (frameHeader[5].toInt() and 0xFF)
                3 -> ((frameHeader[4].toInt() and 0xFF) shl 24) or
                    ((frameHeader[5].toInt() and 0xFF) shl 16) or
                    ((frameHeader[6].toInt() and 0xFF) shl 8) or
                    (frameHeader[7].toInt() and 0xFF)
                else -> {
                    val b0 = frameHeader[4].toInt()
                    val b1 = frameHeader[5].toInt()
                    val b2 = frameHeader[6].toInt()
                    val b3 = frameHeader[7].toInt()
                    if (b0 < 0 || b1 < 0 || b2 < 0 || b3 < 0) return null
                    (b0 shl 21) or (b1 shl 14) or (b2 shl 7) or b3
                }
            }
            if (frameSize < 0 || frameSize > remaining) return null
            val wanted = if (version == 2) frameId in V22_TEXT_FRAMES else frameId in V23_V24_TEXT_FRAMES
            if (wanted && frameSize <= SMALL_TAG_THRESHOLD) {
                kept.write(frameHeader, 0, frameHeaderSize)
                if (frameSize > 0) {
                    val payload = ByteArray(frameSize)
                    stream.readFully(payload)
                    kept.write(payload)
                }
            } else {
                skipFully(stream, frameSize)
            }
            remaining -= frameSize
        }
        val bytes = kept.toByteArray()
        val bodySize = bytes.size - 10
        if (bodySize <= 0) return null
        bytes[6] = ((bodySize shr 21) and 0x7F).toByte()
        bytes[7] = ((bodySize shr 14) and 0x7F).toByte()
        bytes[8] = ((bodySize shr 7) and 0x7F).toByte()
        bytes[9] = (bodySize and 0x7F).toByte()
        return bytes
    }

    private fun skipFully(stream: DataInputStream, count: Int) {
        var remaining = count
        while (remaining > 0) {
            val skipped = stream.skipBytes(remaining)
            if (skipped <= 0) throw EOFException("Unexpected EOF while skipping ID3 frame")
            remaining -= skipped
        }
    }
}
