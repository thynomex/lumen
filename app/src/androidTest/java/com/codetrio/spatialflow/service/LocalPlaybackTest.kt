package com.codetrio.spatialflow.service

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.db.MusicDatabase
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel
import com.codetrio.spatialflow.domain.error.DataError
import com.codetrio.spatialflow.domain.error.Result
import com.codetrio.spatialflow.domain.repository.StreamRepository
import com.codetrio.spatialflow.model.SongItem
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFprobeKit
import com.antonkarpenko.ffmpegkit.ReturnCode
import com.codetrio.spatialflow.util.FFmpegCommandBuilder
import com.codetrio.spatialflow.util.PlaybackStateManager
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the real service and decoder with silent WAVs, including through a controlled resolver. */
@RunWith(AndroidJUnit4::class)
class LocalPlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var service: AudioPlaybackService

    @Test fun nativeAudioPackagingPreservesTagsForAllDownloadFormats() {
        val input = File.createTempFile("lumen audio ", ".wav", context.cacheDir)
        val marker = "test metadata marker"
        try {
            writeSilence(input, 500)
            for (format in listOf("opus", "flac", "mp3")) {
                val output = File(context.cacheDir, "${input.name}.$format")
                try {
                    val args = with(FFmpegCommandBuilder) {
                        when (format) {
                            "opus" -> buildOpusPackageArgs(input.path, output.path, false, lyrics = marker)
                            "flac" -> buildFlacPackageArgs(input.path, output.path, lyrics = marker)
                            else -> buildMp3PackageArgs(input.path, output.path, lyrics = marker)
                        }
                    }
                    val session = FFmpegKit.executeWithArguments(args.toTypedArray())
                    assertTrue("$format conversion failed", ReturnCode.isSuccess(session.returnCode))
                    val info = FFprobeKit.getMediaInformation(output.path).mediaInformation
                    assertTrue("$format metadata missing", info.allProperties.toString().contains(marker))
                } finally {
                    output.delete()
                }
            }
        } finally {
            input.delete()
        }
    }

    @Test(timeout = 30_000L)
    fun loudnessAnalysisFinishesOnOggOpusWithRepeatedSeekTimestamps() {
        val input = File.createTempFile("loudness-probe-", ".wav", context.cacheDir)
        val output = File(context.cacheDir, input.name + ".opus")
        try {
            // Ogg pages can cover several targets of the original 500 ms seek loop.
            writeSilence(input, 6_000)
            val noise = ByteArray((input.length() - 44).toInt())
            java.util.Random(42L).nextBytes(noise)
            java.io.RandomAccessFile(input, "rw").use {
                it.seek(44L)
                it.write(noise)
            }
            val args = FFmpegCommandBuilder.buildOpusPackageArgs(input.path, output.path, false)
            val encoded = FFmpegKit.executeWithArguments(args.toTypedArray())
            assertTrue("Opus encode failed", ReturnCode.isSuccess(encoded.returnCode))
            val measured = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(8_000L) {
                    com.codetrio.spatialflow.player.LoudnessAnalyzer.analyzeLufsFast(output.path)
                }
            }
            assertTrue("Expected a finite Opus loudness, got $measured", measured?.isFinite() == true)
        } finally {
            output.delete()
            input.delete()
        }
    }

    @Test fun playNextAndShuffleEditsKeepTheSelectedTrackAndTheEditedQueue() {
        val songs = (1L..7L).map { SongItem(it, "Track $it", "", 0, null, 0, 0, null) }
        main {
            val app = context.applicationContext as Application
            val vm = PlayerSharedViewModel(app, MusicDatabase.getDatabase(app).playlistDao())
            vm.setSongList(songs.take(5), 2)
            vm.addToQueueNext(songs.first())
            assertEquals(listOf(2L, 3L, 1L, 4L, 5L), vm.songList.value.map { it.id })
            assertEquals(1, vm.currentSongIndex.value)
            vm.setShuffleEnabled(true)
            vm.addSongsToQueueNext(listOf(songs[1], songs[2], songs[5]))
            vm.addToQueue(songs[6])
            vm.removeSongAtIndex(vm.songList.value.indexOf(songs[3]))
            vm.setShuffleEnabled(false)
            assertEquals(listOf(3L, 2L, 6L, 1L, 5L, 7L), vm.songList.value.map { it.id })
            assertEquals(0, vm.currentSongIndex.value)
            vm.setShuffleEnabled(true)
            vm.clearUpcomingQueue()
            vm.setShuffleEnabled(false)
            assertEquals(listOf(songs[2]), vm.songList.value)
        }
    }

    @Test fun deletingDeviceSongPrunesDuplicatesFromShuffleAndSavedQueue() {
        val before = PlaybackStateManager.getLastSelection(context)
        val position = PlaybackStateManager.getLastPosition(context)
        val app = context.applicationContext as Application
        val removed = SongItem(11L, "Same title", "Fixture", 0, "/fixture/a.mp3", 500, 0)
        val current = SongItem(12L, "Same title", "Fixture", 0, "/fixture/b.mp3", 500, 0)
        val online = removed.copy(path = null, data = null).apply { videoId = "fixture" }
        try {
            main {
                val vm = PlayerSharedViewModel(app, MusicDatabase.getDatabase(app).playlistDao())
                vm.setSongList(listOf(removed, current, removed, online), 1)
                vm.setCurrentSong(current)
                vm.setShuffleEnabled(true)
                vm.onDeviceSongDeleted(removed)
                assertEquals(listOf(current, online), vm.songList.value)
                vm.setShuffleEnabled(false)
                assertEquals(0, vm.currentSongIndex.value)
                org.junit.Assert.assertSame(current, vm.currentSong.value)
                org.junit.Assert.assertSame(online, vm.songList.value.last())
            }
            PlaybackStateManager.flush(context)
            val saved = requireNotNull(PlaybackStateManager.getLastSelection(context))
            assertEquals(listOf(current.path, null), saved.queue.map { it.path })
            assertEquals(0, saved.index)
        } finally {
            if (before == null) PlaybackStateManager.clear(context)
            else PlaybackStateManager.saveState(context, before.song, position, before.queue, before.index)
            PlaybackStateManager.flush(context)
        }
    }

    @Test fun pausedQueueEditsPersistAndPendingSkipFollowsMovedDuplicate() {
        val before = PlaybackStateManager.getLastSelection(context)
        val position = PlaybackStateManager.getLastPosition(context)
        val app = context.applicationContext as Application
        val songs = listOf(1L, 2L, 1L, 4L).mapIndexed { index, id ->
            SongItem(id, "Entry $index", "", 0, null, 0, 0, null)
        }
        val vm = main { PlayerSharedViewModel(app, MusicDatabase.getDatabase(app).playlistDao()) }
        try {
            main {
                vm.setSongList(songs, 1)
                vm.setCurrentSong(songs[1])
                vm.setCurrentPosition(1700)
                vm.reorderQueue(0, 3)
            }
            PlaybackStateManager.flush(context)
            fun snapshot() = org.json.JSONObject(File(context.filesDir, "playback_queue.json").readText())
            val edited = snapshot()
            assertEquals(0, edited.getInt("index"))
            assertEquals(4, edited.getJSONArray("queue").length())
            assertEquals(2L, edited.getJSONArray("queue").getJSONObject(0).getLong("id"))
            assertEquals(1700L, PlaybackStateManager.getLastPosition(context))
            main {
                vm.skipDebouncer.skipTo(3, 4)
                vm.reorderQueue(3, 2)
                assertTrue(vm.skipDebouncer.setPendingAutoPlay(false))
                assertEquals(2, PlaybackStateManager.getLastIndex(context))
                assertEquals(0L, PlaybackStateManager.getLastPosition(context))
            }
            SystemClock.sleep(350)
            main {
                assertFalse(vm.skipDebouncer.hasPendingTarget)
                assertEquals(2, vm.currentSongIndex.value)
                org.junit.Assert.assertSame(songs[0], vm.currentSong.value)
            }
            PlaybackStateManager.flush(context)
            val saved = snapshot()
            assertEquals(2, saved.getInt("index"))
            assertEquals("Entry 0", saved.getJSONArray("queue").getJSONObject(2).getString("title"))
            assertEquals("Entry 0", saved.getJSONObject("song").getString("title"))
            main {
                vm.clearAllExceptCurrent()
                vm.removeSongAtIndex(0)
            }
            PlaybackStateManager.flush(context)
            assertFalse(File(context.filesDir, "playback_queue.json").exists())
        } finally {
            main { vm.skipDebouncer.cancel() }
            if (before == null) PlaybackStateManager.clear(context)
            else PlaybackStateManager.saveState(context, before.song, position, before.queue, before.index)
            PlaybackStateManager.flush(context)
        }
    }

    @Test fun rapidSkipsKeepTheFinalLocalTrackThroughSeekPauseAndResume() {
        val settings = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        val playbackBefore = PlaybackStateManager.getLastSelection(context)
        val positionBefore = PlaybackStateManager.getLastPosition(context)
        val flags = listOf("audio_focus", "crossfade_enabled", "automix_enabled", "autoplay_enabled",
            "skip_silence_enabled", "haptics_enabled")
        val settingsBefore = settings.snapshot(flags + listOf(
            "crossmix_mode", "transport_effect", "offline_only_mode", "realtime_quality_upgrade"
        ))
        val connected = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service = (binder as AudioPlaybackService.LocalBinder).getService()
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        val signals = mutableListOf<File>()
        var bound = false
        var controllerFuture: ListenableFuture<MediaController>? = null
        try {
            // Disable transport effects so all four Next requests execute in one main-loop turn.
            assertTrue(settings.edit().apply {
                flags.forEach { putBoolean(it, false) }
                putBoolean("offline_only_mode", false)
                putBoolean("realtime_quality_upgrade", false)
                putString("crossmix_mode", "OFF")
                putString("transport_effect", "OFF")
            }.commit())
            val songs = List(5) { index ->
                val file = File.createTempFile("lumen-playback-", ".wav", context.cacheDir)
                signals.add(file)
                val durationMs = 15_000 + index * 1_000
                writeSilence(file, durationMs)
                SongItem(
                    id = 7_100_000L + index, title = "Local sample $index", artist = "Test artist $index",
                    albumId = 0L, path = file.absolutePath, duration = durationMs.toLong(), dateAdded = 0L,
                    data = file.absolutePath,
                ).apply { contentUri = Uri.fromFile(file) }
            }
            bound = main {
                context.bindService(Intent(context, AudioPlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)
            }
            assertTrue("Local service binding rejected", bound)
            assertTrue("Local binder timed out", connected.await(15, TimeUnit.SECONDS))
            main {
                service.setServicePlaylist(songs, 0)
                service.playSongAtIndex(0)
            }
            await("first track did not advance") { it.isPlaying && it.currentPosition >= 150 }
            awaitMediaNotification(songs.first())
            main {
                assertTrack(songs, 0)
                repeat(songs.lastIndex) { service.playNext() }
                assertEquals(songs.lastIndex, service.serviceCurrentIndex)
            }
            await("last skip did not take effect") {
                it.isPlaying && it.currentMediaItem?.mediaId == songs.last().id.toString() && it.currentPosition >= 600
            }
            awaitMediaNotification(songs.last())
            val future = main {
                val token = SessionToken(context, ComponentName(context, AudioPlaybackService::class.java))
                MediaController.Builder(context, token).buildAsync()
            }
            controllerFuture = future
            val controller = future.get(15, TimeUnit.SECONDS)
            main {
                service.seekTo(0)
                controller.seekToPreviousMediaItem()
                controller.pause()
            }
            await("pause during a pending skip was ignored") {
                it.playbackState == Player.STATE_READY &&
                    it.currentMediaItem?.mediaId == songs[songs.lastIndex - 1].id.toString() && !it.playWhenReady
            }
            main {
                controller.seekToNextMediaItem()
                controller.pause()
                controller.play()
            }
            await("play did not resume the pending skip") {
                it.isPlaying && it.currentMediaItem?.mediaId == songs.last().id.toString() && it.currentPosition >= 200
            }
            main {
                assertTrack(songs, songs.lastIndex)
                service.seekTo(4_000)
            }
            await("seek did not resume on the final track") { it.isPlaying && it.currentPosition in 4_100L..9_000L }
            val pauseRequestedAt = main {
                service.pause()
                service.getActivePlaybackPositionMs()
            }
            await("player stayed active after pause") { !it.isPlaying && !it.playWhenReady }
            // Check the durable snapshot as well as the in-memory selection.
            PlaybackStateManager.flush(context)
            val saved = File(context.filesDir, "playback_queue.json").readText()
            val snapshot = org.json.JSONObject(saved)
            val cursor = context.getSharedPreferences("playback_position", Context.MODE_PRIVATE)
            val selected = cursor.getString("cursor_song_json", null)?.let { org.json.JSONObject(it) }
                ?: snapshot.getJSONObject("song")
            assertEquals(songs.last().id, selected.getLong("id"))
            assertEquals(songs.lastIndex.toLong(), cursor.getLong("current_index", snapshot.getLong("index")))
            SystemClock.sleep(350)
            val pausedAt = main { service.getActivePlaybackPositionMs() }
            assertEquals(pauseRequestedAt.toDouble(), pausedAt.toDouble(), 250.0)
            SystemClock.sleep(350)
            main {
                assertTrack(songs, songs.lastIndex)
                assertFalse(service.isPlaying())
                assertEquals(pausedAt.toDouble(), service.getActivePlaybackPositionMs().toDouble(), 50.0)
                assertEquals(songs.last().id, PlaybackStateManager.getLastSong(context)?.id)
                assertEquals(songs.lastIndex, PlaybackStateManager.getLastIndex(context))
                assertEquals(songs.map { it.id }, PlaybackStateManager.getLastQueue(context).map { it.id })
                assertEquals(pauseRequestedAt.toDouble(), PlaybackStateManager.getLastPosition(context).toDouble(), 50.0)
                service.play()
            }
            await("resume did not advance from the paused position") { it.isPlaying && it.currentPosition >= pausedAt + 200L }
            main {
                assertTrack(songs, songs.lastIndex)
                service.stop()
            }
            await("stop did not return the player to idle") { !it.isPlaying && it.playbackState == Player.STATE_IDLE }
            verifyResolveTransport(songs, controller)
        } finally {
            controllerFuture?.let { future -> main { MediaController.releaseFuture(future) } }
            try {
                if (bound) main {
                    try {
                        if (::service.isInitialized) service.dismissService()
                    } finally {
                        context.unbindService(connection)
                    }
                }
                instrumentation.waitForIdleSync()
            } finally {
                if (playbackBefore == null) PlaybackStateManager.clear(context)
                else PlaybackStateManager.saveState(context, playbackBefore.song, positionBefore, playbackBefore.queue, playbackBefore.index)
                PlaybackStateManager.flush(context)
                settings.restore(settingsBefore)
                signals.forEach { it.delete() }
            }
        }
    }

    private fun verifyResolveTransport(songs: List<SongItem>, controller: MediaController) {
        val outgoing = songs.first()
        val incoming = songs[2].copy().apply { contentUri = Uri.parse("innertube://lumenqatest") }
        val queue = songs.toMutableList().apply { this[2] = incoming }
        val originalRepository = main { service.streamRepository }
        try {
            for (resume in listOf(false, true)) {
                val resolver = ControlledResolver()
                main {
                    service.streamRepository = resolver
                    service.setServicePlaylist(queue, 0)
                    service.playSongAtIndex(0)
                }
                await("outgoing track did not start") { it.isPlaying && it.currentPosition >= 150 }
                main { service.playSongAtIndex(2) }
                resolver.awaitRequest()
                main {
                    val player = service.getPlayerInstance()
                    assertEquals(outgoing.id.toString(), player.currentMediaItem?.mediaId)
                    assertTrue("resolution stopped the outgoing track", player.isPlaying)
                    service.pause(useTransition = false)
                    if (resume) service.play(useTransition = false)
                    assertFalse("Play restarted the outgoing track", player.playWhenReady)
                }
                PlaybackStateManager.flush(context)
                assertEquals(incoming.id, PlaybackStateManager.getLastSong(context)?.id)
                assertEquals("outgoing clock was saved for the incoming track", 0L, PlaybackStateManager.getLastPosition(context))
                resolver.result.complete(Result.Success(songs[2].contentUri.toString()))
                await("resolved track did not honor the latest transport intent (resume=$resume)") {
                    it.currentMediaItem?.mediaId == incoming.id.toString() &&
                        it.playbackState == Player.STATE_READY && it.playWhenReady == resume &&
                        if (resume) it.isPlaying && it.currentPosition >= 200 else it.currentPosition == 0L
                }
            }

            for (seekDuringLookup in listOf(false, true)) {
                val resolver = ControlledResolver()
                main {
                    service.streamRepository = resolver
                    service.playSongAtIndex(2, autoPlay = false)
                }
                resolver.awaitRequest()
                resolver.result.complete(Result.Success(songs[2].contentUri.toString()))
                resolver.awaitResumeRequest()
                await("track was not ready for seeking") {
                    it.currentMediaItem?.mediaId == incoming.id.toString() &&
                        it.playbackState == Player.STATE_READY && !it.playWhenReady
                }
                if (seekDuringLookup) {
                    main { controller.seekTo(1_200L) }
                    await("controller seek did not reach the player") { it.currentPosition == 1_200L }
                }
                resolver.resumePosition.complete(Result.Success(4_000L))
                val expected = if (seekDuringLookup) 1_200L else 4_000L
                await("resume lookup did not preserve the expected position") { it.currentPosition == expected }
                if (seekDuringLookup) {
                    // Give the completed lookup time to marshal its result back to the player thread.
                    SystemClock.sleep(300)
                    main { assertEquals(expected, service.getPlayerInstance().currentPosition) }
                }
            }

            val failure = ControlledResolver()
            main {
                service.streamRepository = failure
                service.playSongAtIndex(2)
            }
            failure.awaitRequest()
            failure.result.complete(Result.Error(DataError.Network.NOT_FOUND))
            await("resolver failure did not reach the service") { service.currentPlaybackError != null }
            main { service.playSongAtIndex(3) }
            await("earlier failure advanced past the newly selected track") {
                it.currentMediaItem?.mediaId == songs[3].id.toString() && it.isPlaying && it.currentPosition >= 850
            }
            main { assertTrack(queue, 3) }
            val stopped = ControlledResolver()
            main {
                service.streamRepository = stopped
                service.playSongAtIndex(2)
            }
            stopped.awaitRequest()
            main { controller.stop() }
            await("controller Stop did not return to idle") { it.playbackState == Player.STATE_IDLE }
            stopped.result.complete(Result.Success(songs[2].contentUri.toString()))
            SystemClock.sleep(300)
            main {
                val player = service.getPlayerInstance()
                assertEquals(Player.STATE_IDLE, player.playbackState)
                assertFalse(player.playWhenReady)
                assertEquals(songs[3].id.toString(), player.currentMediaItem?.mediaId)
                assertEquals(incoming.id, service.currentSong?.id)
            }

            val restarted = ControlledResolver()
            main {
                service.streamRepository = restarted
                controller.play()
            }
            restarted.awaitRequest()
            main {
                val player = service.getPlayerInstance()
                assertEquals(songs[3].id.toString(), player.currentMediaItem?.mediaId)
                assertFalse("Play restarted the outgoing track", player.playWhenReady)
            }
            restarted.result.complete(Result.Success(songs[2].contentUri.toString()))
            await("Play after Stop did not start the selected track") {
                it.currentMediaItem?.mediaId == incoming.id.toString() && it.isPlaying && it.currentPosition >= 200
            }
            main { assertTrack(queue, 2) }
            PlaybackStateManager.flush(context)
            assertEquals(incoming.id, PlaybackStateManager.getLastSong(context)?.id)
            assertEquals(2, PlaybackStateManager.getLastIndex(context))
        } finally {
            main { service.streamRepository = originalRepository }
        }
    }

    private class ControlledResolver : StreamRepository {
        private val requested = CountDownLatch(1)
        private val resumeRequested = CountDownLatch(1)
        val result = CompletableDeferred<Result<String, DataError.Network>>()
        val resumePosition = CompletableDeferred<Result<Long, DataError.Network>>()

        fun awaitRequest() {
            assertTrue("stream resolution did not start", requested.await(10, TimeUnit.SECONDS))
        }

        fun awaitResumeRequest() {
            assertTrue("resume lookup did not start", resumeRequested.await(10, TimeUnit.SECONDS))
        }

        override suspend fun getStreamUrl(
            videoId: String, forceHighQuality: Boolean, title: String?, artist: String?,
            isrc: String?, overridePreferOpus: Boolean?, isRetry: Boolean, durationMs: Long?
        ): Result<String, DataError.Network> {
            check(videoId == "lumenqatest")
            requested.countDown()
            return result.await()
        }

        override suspend fun getPlaybackPosition(videoId: String): Result<Long, DataError.Network> {
            resumeRequested.countDown()
            return resumePosition.await()
        }
    }

    private fun awaitMediaNotification(song: SongItem) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        await("missing media notification or stale lock-screen metadata for ${song.title}") {
            notifications.activeNotifications.any { entry ->
                @Suppress("DEPRECATION")
                val token = entry.notification.extras
                    .getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION) ?: return@any false
                val metadata = android.media.session.MediaController(context, token).metadata
                metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) == song.title &&
                    metadata.getString(MediaMetadata.METADATA_KEY_ARTIST) == song.artist
            }
        }
    }

    private fun assertTrack(queue: List<SongItem>, index: Int) {
        val expected = queue[index]
        val player = service.getPlayerInstance()
        assertEquals(index, service.serviceCurrentIndex)
        assertEquals(expected.id, service.currentSong?.id)
        assertEquals(expected.id.toString(), player.currentMediaItem?.mediaId)
        assertEquals(expected.title, player.mediaMetadata.title?.toString())
        assertEquals(expected.artist, player.mediaMetadata.artist?.toString())
        assertEquals(expected.contentUri, service.getCurrentSourceUri())
        // Every file has a different length, proving the decoder changed along with the metadata.
        assertEquals(expected.duration.toDouble(), player.duration.toDouble(), 25.0)
    }

    private fun await(reason: String, ready: (Player) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (main {
                val player = service.getPlayerInstance()
                player.playerError?.let { throw AssertionError(reason, it) }
                ready(player)
            }) return
            SystemClock.sleep(50)
        }
        val playerState = main {
            val p = service.getPlayerInstance()
            "id=${p.currentMediaItem?.mediaId}, title=${p.mediaMetadata.title}, state=${p.playbackState}, " +
                "playing=${p.isPlaying}, playWhenReady=${p.playWhenReady}, position=${p.currentPosition}"
        }
        throw AssertionError("$reason ($playerState)")
    }

    private fun <T> main(block: () -> T): T {
        // FutureTask keeps assertion failures on the instrumentation thread instead of crashing the app.
        val task = FutureTask<T> { block() }
        instrumentation.runOnMainSync(task)
        return task.get()
    }

    private fun SharedPreferences.snapshot(keys: List<String>): Map<String, Any?> {
        val previous = all
        return keys.associateWith { previous[it] }
    }

    private fun SharedPreferences.restore(previous: Map<String, Any?>) {
        val editor = edit()
        for ((key, value) in previous) when (value) {
            null -> editor.remove(key)
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
        }
        check(editor.commit())
    }

    private fun writeSilence(file: File, durationMs: Int) {
        val sampleRate = 16_000
        val dataBytes = durationMs * (sampleRate / 1_000) * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2)
            putShort(2).putShort(16).put("data".toByteArray()).putInt(dataBytes)
        }
        file.outputStream().use {
            it.write(header.array())
            it.write(ByteArray(dataBytes))
        }
    }
}
