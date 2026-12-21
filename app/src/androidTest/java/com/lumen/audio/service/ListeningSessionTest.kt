package com.lumen.audio.service

import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.lastfm.PlaybackScrobbleReporter
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ListeningSessionTest {
    @Test fun repeatedSelectionDuringUiHandoffDoesNotStartADuplicateLastFmPlay() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        val originalPauseHistory = prefs.all["pause_history"]
        prefs.edit().putBoolean("pause_history", true).commit()

        val starts = AtomicInteger()
        val ticks = AtomicInteger()
        val stopped = CountDownLatch(1)
        val firstStart = CountDownLatch(1)
        val reporter = object : PlaybackScrobbleReporter {
            override fun onTrackStarted(trackKey: String, title: String, artist: String, album: String, durationMs: Long) {
                starts.incrementAndGet()
                firstStart.countDown()
            }

            override fun onPlaybackTick(trackKey: String, playedDeltaMs: Long, totalDurationMs: Long) {
                ticks.incrementAndGet()
            }

            override fun onTrackStopped() { stopped.countDown() }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ListeningSession(context, MusicDatabase.getDatabase(context).playlistDao(), scope, reporter)
        val id = System.currentTimeMillis().coerceAtLeast(1L) + 8_000_000_000L
        val song = SongItem(id, "Handoff test", "Handoff artist", 0L, null, 180_000L, 0L)

        try {
            session.setPlaybackActive(true)
            session.select(song)
            assertTrue("The selected track should start its Last.fm session", firstStart.await(5, TimeUnit.SECONDS))

            // Service rebinding republishes the active song from its new service-owned ViewModel.
            session.select(song.withMetadata(title = "Refreshed title", artist = song.artist))
            session.setPlaybackActive(true)
            SystemClock.sleep(150L)

            assertEquals("One audible play should produce one Last.fm start callback", 1, starts.get())
            assertEquals("A short handoff should not cause duplicate playback ticks", 0, ticks.get())

            session.select(null)
            assertTrue("The listening session should stop cleanly", stopped.await(5, TimeUnit.SECONDS))
        } finally {
            scope.cancel()
            when (originalPauseHistory) {
                null -> prefs.edit().remove("pause_history").commit()
                is Boolean -> prefs.edit().putBoolean("pause_history", originalPauseHistory).commit()
            }
        }
    }
}
