package com.lumen.audio.util

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.Charset

class Id3TrackMetadataTest {
    @Test fun readsIsoUtf16AndUtf8FramesInTheirDeclaredId3Version() {
        for ((version, encoding, charset) in listOf(
            Triple(3, 0, Charsets.ISO_8859_1),
            Triple(3, 1, Charsets.UTF_16),
            Triple(4, 3, Charsets.UTF_8)
        )) {
            val artist = if (version == 4) "MØ & 坂本龍一" else "Björk feat. MØ"
            val frames = frame("TIT2", "Act I - Finale", version, encoding, charset) +
                frame("TPE1", artist, version, encoding, charset) +
                frame("TALB", "Real album", version, encoding, charset)
            val file = header(version, frames.size) + frames + "audio payload".toByteArray()
            val stream = file.inputStream()
            assertEquals(LocalTrackMetadata("Act I - Finale", artist, "Real album"), Id3TrackMetadata.read(stream))
            assertEquals("audio payload", String(stream.readBytes(), Charsets.UTF_8))
        }
    }

    @Test fun malformedOrOversizedTagsLeaveTheNativeFallbackAvailable() {
        assertNull(Id3TrackMetadata.read("unrelated data".byteInputStream()))
        assertNull(Id3TrackMetadata.read(header(3, 256).inputStream()))
        assertNull(Id3TrackMetadata.read(header(4, 64 * 1024 * 1024).inputStream()))
        assertNull(Id3TrackMetadata.read(header(3, 1).also { it[6] = 0x80.toByte() }.inputStream()))
    }

    private fun frame(id: String, text: String, version: Int, encoding: Int, charset: Charset): ByteArray {
        val data = byteArrayOf(encoding.toByte()) + text.toByteArray(charset)
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { bytes ->
            bytes.writeBytes(id)
            if (version == 4) bytes.write(syncSafe(data.size)) else bytes.writeInt(data.size)
            bytes.writeShort(0)
            bytes.write(data)
        }
        return output.toByteArray()
    }

    private fun header(version: Int, size: Int) =
        "ID3".toByteArray() + byteArrayOf(version.toByte(), 0, 0) + syncSafe(size)

    private fun syncSafe(value: Int) = ByteArray(4) { index -> ((value ushr (21 - index * 7)) and 127).toByte() }
}
