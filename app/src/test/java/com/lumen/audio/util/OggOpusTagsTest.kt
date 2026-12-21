package com.lumen.audio.util

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OggOpusTagsTest {
    @Test fun missingDownloadOrEditorFieldsNeverRemoveExistingOpusTags() {
        val input = fixture()
        try {
            LocalAudioTagWriter.updateTags(input, LocalTrackMetadata("Song", "Crédit feat. Guest", "Album"))
            LocalAudioTagWriter.updateTags(input, LocalTrackMetadata(" Unknown Title ", " unknown ARTIST ", "Unknown Album"), lyrics = "Lyrics")
            val comment = String(pages(input.readBytes())[1].payload, Charsets.UTF_8)
            for (field in listOf("TITLE=Song", "ARTIST=Crédit feat. Guest", "ALBUM=Album", "LYRICS=Lyrics")) {
                assertTrue(comment, field in comment)
            }
            assertFalse(comment, comment.contains("unknown", ignoreCase = true))
        } finally { input.delete() }
    }

    @Test fun largeCommentsRepaginateWithoutChangingAudioPayload() {
        val input = fixture()
        try {
            val audio = pages(input.readBytes()).last().payload
            OggOpusTags.write(input, mapOf("TITLE" to "x".repeat(140_000), "ARTIST" to "Artist"))
            val pages = pages(input.readBytes())
            assertTrue(pages.size >= 5)
            assertArrayEquals(audio, pages.last().payload)
            pages.forEachIndexed { index, page -> assertEquals(index, page.sequence); assertValidCrc(page.bytes) }
        } finally { input.delete() }
    }

    @Test fun malformedMetadataLeavesOriginalFileIntact() {
        val input = fixture(validTags = false)
        try {
            val original = input.readBytes()
            try { OggOpusTags.write(input, mapOf("TITLE" to "New")); fail("Malformed tags should fail") }
            catch (_: java.io.IOException) { }
            assertArrayEquals(original, input.readBytes())
        } finally { input.delete() }
    }

    @Test fun nonOggFilesAreNotSentToOpusWriter() {
        val file = File.createTempFile("not-ogg", ".mp3")
        try { file.writeText("ID3v2 data"); assertFalse(OggOpusTags.isOpus(file)) } finally { file.delete() }
    }

    @Test fun laterChainedStreamKeepsItsSequenceAndChecksum() {
        val file = fixture()
        try {
            val chain = page("Other stream".toByteArray(), 0, serial = 456)
            file.appendBytes(chain)
            OggOpusTags.write(file, mapOf("TITLE" to "x".repeat(140_000)))
            assertArrayEquals(chain, pages(file.readBytes()).last().bytes)
        } finally { file.delete() }
    }

    @Test fun directReaderPreservesFourByteUtf8NonBmpArtistAndTitle() {
        val file = fixture()
        try {
            val artist = "𝐒𝐮𝐛𝐚𝐫𝐮 💀" // 𝐒𝐮𝐛𝐚𝐫𝐮 💀
            val title = "PRETTY BOY V3 - (Clear Eyes remix)"
            OggOpusTags.write(file, mapOf("TITLE" to title, "ARTIST" to artist, "ALBUM" to "Remix"))
            val parsed = file.inputStream().use(OggOpusTags::read)
            assertNotNull(parsed)
            assertEquals(title, parsed!!.title)
            assertEquals(artist, parsed.artist)
            assertEquals("Remix", parsed.album)
        } finally { file.delete() }
    }

    @Test fun questionMarkCorruptionDetectorFlagsStagefrightRunsOnly() {
        assertTrue(LocalTrackMetadata.looksQuestionMarkCorrupted("???????????????????????? ????"))
        assertTrue(LocalTrackMetadata.looksQuestionMarkCorrupted("Artist ????"))
        assertFalse(LocalTrackMetadata.looksQuestionMarkCorrupted("?"))
        assertFalse(LocalTrackMetadata.looksQuestionMarkCorrupted("???"))
        assertFalse(LocalTrackMetadata.looksQuestionMarkCorrupted("Why?"))
        assertFalse(LocalTrackMetadata.looksQuestionMarkCorrupted("𝐒𝐮𝐛𝐚𝐫𝐮 💀"))
    }

    private fun fixture(validTags: Boolean = true): File {
        val head = "OpusHead".toByteArray() + ByteArray(11)
        val tags = if (validTags) "OpusTags".toByteArray() + ByteArray(8) else "Malformed OpusTags".toByteArray()
        val audio = byteArrayOf(11, 22, 33, 44)
        return File.createTempFile("opus-metadata-", ".ogg").apply {
            writeBytes(page(head, 0) + page(tags, 1) + page(audio, 2))
        }
    }

    private fun page(payload: ByteArray, sequence: Int, serial: Int = 123): ByteArray {
        val result = ByteArray(28) + payload
        "OggS".toByteArray().copyInto(result)
        result[26] = 1; result[27] = payload.size.toByte()
        ByteBuffer.wrap(result, 14, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(serial)
        ByteBuffer.wrap(result, 18, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(sequence)
        ByteBuffer.wrap(result, 22, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc(result))
        return result
    }

    private data class Page(val bytes: ByteArray, val payload: ByteArray, val sequence: Int)
    private fun pages(bytes: ByteArray): List<Page> {
        val pages = mutableListOf<Page>()
        var position = 0
        while (position < bytes.size) {
            val count = bytes[position + 26].toInt() and 255
            val size = (0 until count).sumOf { bytes[position + 27 + it].toInt() and 255 }
            val end = position + 27 + count + size
            pages.add(Page(bytes.copyOfRange(position, end), bytes.copyOfRange(position + 27 + count, end),
                ByteBuffer.wrap(bytes, position + 18, 4).order(ByteOrder.LITTLE_ENDIAN).int))
            position = end
        }
        return pages
    }

    private fun assertValidCrc(bytes: ByteArray) {
        val expected = ByteBuffer.wrap(bytes, 22, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val copy = bytes.copyOf().apply { fill(0, 22, 26) }
        assertEquals(expected, crc(copy))
    }

    private fun crc(bytes: ByteArray): Int {
        var value = 0
        bytes.forEach { byte ->
            value = value xor ((byte.toInt() and 255) shl 24)
            repeat(8) { value = if (value < 0) (value shl 1) xor 0x04c11db7 else value shl 1 }
        }
        return value
    }
}
