package com.lumen.audio.util

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.io.File
import java.nio.ByteBuffer

@RunWith(AndroidJUnit4::class)
class OfflineDownloadTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun mislabeledLossyFileFallsBackAndNativeFlacIsRetained() = runBlocking {
        val input = File.createTempFile("payload-", ".part", context.cacheDir)
        val mp3 = File.createTempFile("fallback-", ".mp3", context.cacheDir)
        val flac = File.createTempFile("verified-", ".flac", context.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("artwork/red.mp3").use { source ->
                input.outputStream().use { source.copyTo(it) }
            }
            val plan = DownloadTransfer.publication(DownloadFormat.FLAC, "audio/flac", "Low", SongDownloader.isNativeFlac(input))
            assertEquals(DownloadFormat.MP3,plan.format)
            assertTrue(plan.convert)
            SongDownloader.remuxToAudio(input,mp3,"audio/flac",plan.format,plan.quality)
            LocalAudioTagWriter.write(mp3,"Fixture","Artist","Album")
            val probe = com.arthenica.ffmpegkit.FFprobeKit.getMediaInformation(mp3.absolutePath).mediaInformation
            val audio = probe.streams.first { it.type == "audio" }
            assertEquals("mp3",audio.codec)
            assertEquals("320000",audio.allProperties.optString("bit_rate"))
            assertEquals("Album",probe.tags.optString("album"))
            SongDownloader.remuxToAudio(input,flac,"audio/mpeg",DownloadFormat.FLAC,"High")
            assertTrue(SongDownloader.isNativeFlac(flac))
            val keep = DownloadTransfer.publication(DownloadFormat.FLAC, "audio/mpeg", "Low", SongDownloader.isNativeFlac(flac))
            assertEquals(DownloadFormat.FLAC,keep.format)
            assertFalse(keep.convert)
        } finally { input.delete(); mp3.delete(); flac.delete() }
    }

    @Test fun explicitDownloadFormatsProducePlayableOpusMp3AndFlac() = runBlocking {
        val input = File.createTempFile("release-audio-", ".mp3", context.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("artwork/red.mp3").use { source ->
                input.outputStream().use { target -> source.copyTo(target) }
            }
            for ((format, codec, mime) in listOf(
                Triple(DownloadFormat.OPUS, "opus", "audio/opus"),
                Triple(DownloadFormat.MP3, "mp3", "audio/mpeg"),
                Triple(DownloadFormat.FLAC, "flac", "audio/flac")
            )) {
                val output = File.createTempFile("release-format-", ".${format.extension}", context.cacheDir)
                try {
                    withTimeout(30_000) { SongDownloader.remuxToAudio(input, output, "audio/mpeg", format, "High") }
                    val encoded = com.arthenica.ffmpegkit.FFprobeKit.getMediaInformation(output.absolutePath).mediaInformation
                    assertEquals(codec, encoded?.streams?.singleOrNull { it.type == "audio" }?.codec)
                    val extractor = MediaExtractor()
                    try {
                        extractor.setDataSource(output.absolutePath)
                        val track = extractor.getTrackFormat(0)
                        val extractedMime = track.getString(MediaFormat.KEY_MIME)
                        // Android's FLAC extractor can expose decoded PCM samples.
                        assertTrue(extractedMime == mime || (format == DownloadFormat.FLAC && extractedMime == "audio/raw"))
                        assertTrue(track.getInteger(MediaFormat.KEY_SAMPLE_RATE) > 0)
                        extractor.selectTrack(0)
                        assertTrue(extractor.readSampleData(ByteBuffer.allocate(64 * 1024), 0) > 0)
                    } finally { extractor.release() }
                } finally { output.delete() }
            }
        } finally { input.delete() }
    }

    @Test fun onlineEntryFindsPublishedAudioAndRemembersItsUri() {
        val videoId = "offline-test-${System.nanoTime()}"
        val song = song(videoId)
        val file = AudioFileManager.createOutputFile(context, "Offline fixture - Test artist [$videoId].m4a")
        file.writeBytes(ByteArray(512) { (it % 127).toByte() })
        var published: Uri? = null
        try {
            published = AudioFileManager.publishFile(context, file)
            context.getSharedPreferences("downloaded_songs", Context.MODE_PRIVATE).edit()
                .putString(videoId, published.toString()).commit()
            assertEquals(published, SongDownloader.getDownloadedUri(context, song))
            // Recreated queue entries only need the video ID, without any extraction request.
            assertEquals(published, SongDownloader.getDownloadedUri(context, videoId))
            assertTrue(SongDownloader.isSongDownloaded(context, song(videoId)))
            context.contentResolver.openInputStream(published)!!.use {
                assertArrayEquals(file.readBytes(), it.readBytes())
            }
        } finally {
            published?.let { context.contentResolver.delete(it, null, null) }
            context.getSharedPreferences("downloaded_songs", Context.MODE_PRIVATE).edit().remove(videoId).commit()
            file.delete()
        }
    }

    @Test fun deletedDownloadFallsBackInsteadOfKeepingAStaleLocalUri() {
        val videoId = "deleted-test-${System.nanoTime()}"
        val file = AudioFileManager.createOutputFile(context, "Deleted fixture [$videoId].ogg")
        writeFixture(file, "tone-opus.ogg")
        var published: Uri? = null
        try {
            published = AudioFileManager.publishFile(context, file)
            assertEquals("audio/ogg", context.contentResolver.getType(published))
            context.getSharedPreferences("downloaded_songs", Context.MODE_PRIVATE).edit()
                .putString(videoId, published.toString()).commit()
            assertEquals(published, SongDownloader.getDownloadedUri(context, videoId))
            val deleted = context.contentResolver.delete(published, null, null)
            published = null
            assertEquals(1, deleted)
            assertNull(SongDownloader.getDownloadedUri(context, videoId))
            assertFalse(SongDownloader.isSongDownloaded(context, song(videoId)))
            assertFalse(context.getSharedPreferences("downloaded_songs", Context.MODE_PRIVATE).contains(videoId))
        } finally {
            published?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            context.getSharedPreferences("downloaded_songs", Context.MODE_PRIVATE).edit().remove(videoId).commit()
            file.delete()
        }
    }

    @Test fun webmOpusRemuxPublishesPlayableOggInTheMusicLibrary() = runBlocking {
        val videoId = "remux-test-${System.nanoTime()}"
        val source = AudioFileManager.createOutputFile(context, "Remux fixture [$videoId].webm")
        val output = AudioFileManager.createOutputFile(context, "Remux fixture [$videoId].ogg")
        writeFixture(source, "tone-opus.webm")
        var published: Uri? = null
        try {
            withTimeout(15_000) { SongDownloader.remuxWebmToOgg(source, output) }
            val signature = ByteArray(4)
            output.inputStream().use { assertEquals(4, it.read(signature)) }
            assertEquals("OggS", String(signature, Charsets.US_ASCII))
            published = AudioFileManager.publishFile(context, output)
            assertEquals("audio/ogg", context.contentResolver.getType(published))
            context.contentResolver.query(
                published, arrayOf(MediaStore.Audio.Media.IS_MUSIC, MediaStore.Audio.Media.DISPLAY_NAME),
                "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, null
            )!!.use { cursor ->
                assertTrue("Published Ogg must match the library music filter", cursor.moveToFirst())
                assertTrue(cursor.getString(1).endsWith(".ogg"))
            }
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, published, null)
                assertEquals(1, extractor.trackCount)
                assertEquals("audio/opus", extractor.getTrackFormat(0).getString(MediaFormat.KEY_MIME))
                extractor.selectTrack(0)
                assertTrue("Published audio must contain decodable packets", extractor.readSampleData(ByteBuffer.allocate(8192), 0) > 0)
            } finally { extractor.release() }
            val player = MediaPlayer()
            try {
                player.setDataSource(context, published)
                player.prepare()
                assertTrue("Published Opus must prepare for local playback", player.duration > 0)
            } finally { player.release() }
            assertTrue(source.isFile)
            assertTrue(output.parentFile!!.listFiles { file -> file.name.startsWith("download-remux-") }.isNullOrEmpty())
        } finally {
            published?.let { context.contentResolver.delete(it, null, null) }
            source.delete()
            output.delete()
        }
    }

    @Test fun failedWebmRemuxLeavesNoPartialOgg() = runBlocking {
        val source = AudioFileManager.createOutputFile(context, "Invalid fixture ${System.nanoTime()}.webm")
        val output = File(source.parentFile, "${source.nameWithoutExtension}.ogg")
        source.writeText("invalid webm input")
        try {
            try {
                withTimeout(15_000) { SongDownloader.remuxWebmToOgg(source, output) }
                fail("Invalid WebM must fail")
            } catch (_: IOException) {
                assertFalse(output.exists())
                assertTrue(output.parentFile!!.listFiles { file -> file.name.startsWith("download-remux-") }.isNullOrEmpty())
            }
        } finally {
            source.delete()
            output.delete()
        }
    }

    @Test fun muxedMp4FallbackPublishesPlayableAudioWithoutVideo() = runBlocking {
        val videoId = "muxed-remux-test-${System.nanoTime()}"
        val source = AudioFileManager.createOutputFile(context, "Muxed fixture [$videoId].mp4")
        val output = AudioFileManager.createOutputFile(context, "Muxed fixture [$videoId].m4a")
        writeFixture(source, "tone-muxed.mp4")
        var published: Uri? = null
        try {
            assertTrue(source.name.endsWith(".mp4"))
            try {
                AudioFileManager.publishFile(context, source)
                fail("Muxed video must never be published into the audio library")
            } catch (_: IOException) {
                // The source is allowed only as a temporary remux input.
            }
            val input = MediaExtractor()
            try {
                input.setDataSource(source.absolutePath)
                assertEquals("Fixture must contain both audio and video before remux", 2, input.trackCount)
            } finally { input.release() }
            withTimeout(15_000) { SongDownloader.remuxToAudio(source, output, "video/mp4") }
            published = AudioFileManager.publishFile(context, output)
            assertEquals("audio/mp4", context.contentResolver.getType(published))
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, published, null)
                assertEquals("Offline music must contain no video track", 1, extractor.trackCount)
                assertEquals("audio/mp4a-latm", extractor.getTrackFormat(0).getString(MediaFormat.KEY_MIME))
                extractor.selectTrack(0)
                assertTrue(extractor.readSampleData(ByteBuffer.allocate(8192), 0) > 0)
            } finally { extractor.release() }
            val player = MediaPlayer()
            try {
                player.setDataSource(context, published)
                player.prepare()
                assertTrue(player.duration > 0)
            } finally { player.release() }
        } finally {
            published?.let { context.contentResolver.delete(it, null, null) }
            source.delete()
            output.delete()
        }
    }

    @Test fun emptyFileCannotBecomeAnOfflineDownload() {
        val file = AudioFileManager.createOutputFile(context, "Empty fixture ${System.nanoTime()}.m4a")
        file.writeBytes(byteArrayOf())
        try {
            try {
                AudioFileManager.publishFile(context, file)
                fail("Empty files must not be published")
            } catch (_: IOException) {
                // Expected. No successful offline URI exists.
            }
        } finally {
            file.delete()
        }
    }

    private fun song(videoId: String) = SongItem.createOnlineSong(
        videoId, "Offline fixture", "Test artist", null, 30_000, null
    )

    private fun writeFixture(file: File, name: String) {
        InstrumentationRegistry.getInstrumentation().context.assets.open("audio/$name").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
    }
}
