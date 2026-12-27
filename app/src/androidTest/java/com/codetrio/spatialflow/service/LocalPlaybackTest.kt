package com.codetrio.spatialflow.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.util.PlaybackStateManager
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs against the real service and decoder with private, silent WAVs. No account or music files required. */
@RunWith(AndroidJUnit4::class)
class LocalPlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var service: AudioPlaybackService

    @Test fun rapidSkipsKeepTheFinalLocalTrackThroughSeekPauseAndResume() {
        val settings = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        val playbackBefore = PlaybackStateManager.getLastSelection(context)
        val positionBefore = PlaybackStateManager.getLastPosition(context)
        val flags = listOf("audio_focus", "crossfade_enabled", "automix_enabled", "autoplay_enabled",
            "skip_silence_enabled", "haptics_enabled")
        val settingsBefore = settings.snapshot(flags + listOf("crossmix_mode", "transport_effect"))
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
        try {
            // Disable transport effects so all four Next requests execute in one main-loop turn.
            assertTrue(settings.edit().apply {
                flags.forEach { putBoolean(it, false) }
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
            main {
                assertTrack(songs, 0)
                repeat(songs.lastIndex) { service.playNext() }
                assertEquals(songs.lastIndex, service.serviceCurrentIndex)
            }
            await("last skip did not take effect") {
                it.isPlaying && it.currentMediaItem?.mediaId == songs.last().id.toString() && it.currentPosition >= 600
            }
            main {
                assertTrack(songs, songs.lastIndex)
                service.seekTo(4_000)
            }
            await("seek did not resume on the final track") { it.isPlaying && it.currentPosition in 4_100L..9_000L }
            val pausedAt = main {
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
            main {
                assertTrack(songs, songs.lastIndex)
                assertFalse(service.isPlaying())
                assertEquals(pausedAt.toDouble(), service.getActivePlaybackPositionMs().toDouble(), 50.0)
                assertEquals(songs.last().id, PlaybackStateManager.getLastSong(context)?.id)
                assertEquals(songs.lastIndex, PlaybackStateManager.getLastIndex(context))
                assertEquals(songs.map { it.id }, PlaybackStateManager.getLastQueue(context).map { it.id })
                assertEquals(pausedAt.toDouble(), PlaybackStateManager.getLastPosition(context).toDouble(), 50.0)
                service.play()
            }
            await("resume did not advance from the paused position") { it.isPlaying && it.currentPosition >= pausedAt + 200L }
            main {
                assertTrack(songs, songs.lastIndex)
                service.stop()
            }
            await("stop did not return the player to idle") { !it.isPlaying && it.playbackState == Player.STATE_IDLE }
        } finally {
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
