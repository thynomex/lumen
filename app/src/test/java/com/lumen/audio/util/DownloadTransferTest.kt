package com.lumen.audio.util

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.util.concurrent.CancellationException

class DownloadTransferTest {
    @Test fun flacDependsOnCompletedPayloadAndFallbackAlwaysEncodesHigh() {
        val verified = DownloadTransfer.publication(DownloadFormat.FLAC, "audio/x-flac", "Medium", true)
        assertEquals("flac", verified.extension)
        assertFalse(verified.convert)
        for (mime in listOf("audio/flac", "audio/mp4", "audio/webm", "audio/mpeg")) {
            val output = DownloadTransfer.publication(DownloadFormat.FLAC, mime, "Low", false)
            assertTrue(output.convert)
            assertEquals("mp3", output.extension)
            assertEquals(DownloadFormat.MP3, output.format)
            val args = output.format.encodeArguments("in", "out.mp3", mime, output.quality).toList()
            assertTrue(args.contains("libmp3lame"))
            assertTrue(args.windowed(2).contains(listOf("-b:a", "320k")))
        }
        assertEquals("Low", DownloadTransfer.publication(DownloadFormat.MP3, "audio/webm", "Low", false).quality)
        assertTrue(DownloadTransfer.publication(DownloadFormat.MP3, "audio/mpeg", "Low", false).convert)
        assertEquals("ogg", DownloadTransfer.publication(DownloadFormat.ORIGINAL, "audio/webm", "Low", false).extension)
        assertEquals("opus", DownloadTransfer.publication(DownloadFormat.OPUS, "audio/mp4", "High", false).extension)
    }

    @Test fun secondMirrorFailureFallsBackOnce() = kotlinx.coroutines.runBlocking {
        var attempts = 0
        val failures = mutableListOf<Int>()
        val result = DownloadTransfer.losslessTransfer({ ++attempts }, { throw java.io.IOException() }, { failures.add(it) }, { 3 })
        assertEquals(listOf(1, 2), failures)
        assertEquals(3, result)
    }

    @Test fun successfulRetryAndCancellationNeverCallFallback() = kotlinx.coroutines.runBlocking {
        var n = 0
        val result = DownloadTransfer.losslessTransfer({ ++n }, { if (it == 1) throw java.io.IOException() else it }, {}, { error("fallback") })
        assertEquals(2, result)
        try {
            DownloadTransfer.losslessTransfer({ 1 }, { throw CancellationException() }, { error("rejected") }, { error("fallback") })
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
    }

    @Test fun downloadsKeepTheirActualContainer() {
        assertEquals("webm", DownloadTransfer.extensionFor("audio/webm; codecs=opus"))
        assertEquals("m4a", DownloadTransfer.extensionFor("audio/mp4"))
        assertEquals("mp3", DownloadTransfer.extensionFor("audio/mpeg"))
    }

    @Test fun webmIsPublishedAsActualOggWhileOtherContainersStayTheSame() {
        assertEquals("ogg", DownloadTransfer.publicationExtensionFor("audio/webm; codecs=opus"))
        assertEquals("ogg", DownloadTransfer.publicationExtensionFor("audio/webm; codecs=vorbis"))
        assertEquals("m4a", DownloadTransfer.publicationExtensionFor("audio/mp4"))
        assertEquals("mp3", DownloadTransfer.publicationExtensionFor("audio/mpeg"))
    }

    @Test fun remuxCopiesAudioPacketsAndKeepsPathsAsSeparateArguments() {
        val input = "/data/downloads/Artist song [id].webm"
        val output = "/data/downloads/Artist song [id].ogg"
        assertArrayEquals(arrayOf(
            "-nostdin", "-y", "-i", input, "-map", "0:a:0", "-vn", "-c:a", "copy", "-f", "ogg", output
        ), DownloadTransfer.oggRemuxArguments(input, output))
    }

    @Test fun muxedFallbackIsDownloadedAsMp4ThenPublishedAsAudioOnlyM4a() {
        assertEquals("mp4", DownloadTransfer.extensionFor("video/mp4; codecs=avc1,mp4a"))
        assertEquals("m4a", DownloadTransfer.publicationExtensionFor("video/mp4"))
        assertArrayEquals(arrayOf(
            "-nostdin", "-y", "-i", "track.mp4", "-map", "0:a:0", "-vn", "-c:a", "copy",
            "-f", "ipod", "track.m4a"
        ), DownloadTransfer.audioRemuxArguments("track.mp4", "track.m4a", "video/mp4"))
    }

    @Test fun muxedWebmFallbackCopiesOnlyAudioToOgg() {
        assertEquals("webm", DownloadTransfer.extensionFor("video/webm"))
        assertEquals("ogg", DownloadTransfer.publicationExtensionFor("video/webm"))
        assertArrayEquals(DownloadTransfer.oggRemuxArguments("track.webm", "track.ogg"),
            DownloadTransfer.audioRemuxArguments("track.webm", "track.ogg", "video/webm"))
    }

    @Test fun transferCopiesBytesWithoutClaimingPublicationIsComplete() {
        val audio = ByteArray(100_000) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        val copied = DownloadTransfer.copy(ByteArrayInputStream(audio), output, audio.size.toLong(), onProgress = progress::add)
        assertEquals(audio.size.toLong(), copied)
        assertArrayEquals(audio, output.toByteArray())
        assertEquals(99, progress.last())
        assertEquals(progress.distinct(), progress)
    }

    @Test fun truncatedAudioCannotBePublishedAsComplete() {
        assertThrows(EOFException::class.java) {
            DownloadTransfer.copy(ByteArrayInputStream(ByteArray(12)), ByteArrayOutputStream(), 20)
        }
    }

    @Test fun emptyUnknownLengthAudioFails() {
        assertThrows(EOFException::class.java) {
            DownloadTransfer.copy(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), -1)
        }
    }

    @Test fun validUnknownLengthAudioCompletes() {
        assertEquals(12L, DownloadTransfer.copy(ByteArrayInputStream(ByteArray(12)), ByteArrayOutputStream(), -1))
    }

    @Test fun cancellationStopsBeforeReadingMoreAudio() {
        val output = ByteArrayOutputStream()
        assertThrows(CancellationException::class.java) {
            DownloadTransfer.copy(ByteArrayInputStream(ByteArray(100_000)), output, 100_000, { throw CancellationException() })
        }
        assertEquals(0, output.size())
    }
}
