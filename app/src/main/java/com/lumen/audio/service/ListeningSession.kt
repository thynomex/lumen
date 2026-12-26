package com.lumen.audio.service

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import com.lumen.audio.data.db.HistoryEventEntity
import com.lumen.audio.data.db.PlaylistDao
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem
import com.lumen.audio.data.lastfm.PlaybackScrobbleReporter
import com.lumen.audio.viewmodel.ListeningHistoryAccumulator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

/** Keep one listening row and Last.fm play across UI destruction and reconnection. */
internal class ListeningSession(
    private val application: Context,
    private val playlistDao: PlaylistDao,
    private val scope: CoroutineScope,
    private val playbackReporter: PlaybackScrobbleReporter? = null
) {
    private companion object { const val TAG = "ListeningSession" }

    private val settings = application.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
    private var trackHistoryJob: Job? = null
    private var historySong: SongItem? = null
    private data class Credits(val artist: String?, val artistId: String?, val albumId: String?, val album: String?)
    private var historyCredits = MutableStateFlow(Credits(null, null, null, null))
    private val historyPlaying = MutableStateFlow(false)
    @Volatile private var activeAccumulator: ListeningHistoryAccumulator? = null

    private val pauseHistoryListener = SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
        if (key == null || key == "pause_history") {
            activeAccumulator?.setPlaying(
                historyPlaying.value && !preferences.getBoolean("pause_history", false),
                SystemClock.elapsedRealtime()
            )
        }
    }

    init { settings.registerOnSharedPreferenceChangeListener(pauseHistoryListener) }

    private fun reporter(): PlaybackScrobbleReporter = playbackReporter
        ?: com.lumen.audio.data.lastfm.LastFmRepository.getInstance(application).engine

    /** UI play intent remains visible through buffering; history counts only audible playback. */
    fun setPlaybackActive(active: Boolean) { historyPlaying.value = active }

    fun select(song: SongItem?) {
        // Metadata refreshes publish a new object for the same selection. Keep its listening row.
        val credit = Credits(ArtistCredit.known(song?.artist), song?.artistId?.trim()?.ifEmpty { null },
            song?.albumBrowseId?.trim()?.ifEmpty { null } ?: song?.albumId?.takeIf { it > 0 }?.toString(),
            song?.albumName?.trim()?.ifEmpty { null })
        if (song != null && historySong?.sameTrackAs(song) == true && trackHistoryJob?.isActive == true) {
            val prior = historyCredits.value
            historyCredits.value = Credits(credit.artist ?: prior.artist, credit.artistId ?: prior.artistId,
                credit.albumId ?: prior.albumId, credit.album ?: prior.album)
            return
        }
        historySong = song
        // A delayed final flush belongs to this listening session even after the next selection.
        val sessionCredits = MutableStateFlow(credit)
        historyCredits = sessionCredits
        val previous = trackHistoryJob
        previous?.cancel()
        trackHistoryJob = scope.launch(Dispatchers.IO) {
            // Finish the previous row before inserting another listening session.
            previous?.join()
            if (song == null) {
                reporter().onTrackStopped()
                return@launch
            }
            val lastFmEngine = reporter()
            val lastFmTrackKey = song.videoId ?: song.id.toString()
            var lastFmStarted = false
            var lastFmReportedMs = 0L
            val accumulator = ListeningHistoryAccumulator()
            val audible = ListeningHistoryAccumulator()
            activeAccumulator = accumulator
            accumulator.setPlaying(historyPlaying.value && !settings.getBoolean("pause_history", false), SystemClock.elapsedRealtime())
            val startedAt = System.currentTimeMillis()
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            var insertedId: Long? = null

            fun reportLastFmDelta(nowMs: Long) {
                val totalPlayed = audible.totalElapsedMs(nowMs)
                val delta = (totalPlayed - lastFmReportedMs).coerceAtLeast(0L)
                if (delta > 0L) {
                    lastFmReportedMs = totalPlayed
                    lastFmEngine.onPlaybackTick(lastFmTrackKey, delta, song.duration)
                }
            }

            suspend fun flush(force: Boolean) {
                val duration = accumulator.pendingDuration(SystemClock.elapsedRealtime(), force) ?: return
                // An insert may commit before cancellation is delivered. Keep its returned ID.
                withContext(NonCancellable) {
                    val id = insertedId
                    val credits = sessionCredits.value
                    if (id == null) {
                        insertedId = playlistDao.insertHistoryEvent(HistoryEventEntity(
                            songId = song.storageId, title = song.title, artist = credits.artist.orEmpty(),
                            duration = duration, thumbnailUrl = song.storedSource,
                            timestamp = startedAt, hourOfDay = hour, isExplicit = song.isExplicit,
                            albumId = credits.albumId, albumName = credits.album, artistId = credits.artistId
                        ))
                    } else {
                        playlistDao.updateListeningEvent(id, duration, credits.albumId, credits.album, credits.artistId, credits.artist)
                    }
                    accumulator.markPersisted(duration)
                }
            }

            try {
                historyPlaying.collectLatest { playing ->
                    val now = SystemClock.elapsedRealtime()
                    audible.setPlaying(playing, now)
                    accumulator.setPlaying(playing && !settings.getBoolean("pause_history", false), now)
                    if (!playing) {
                        if (lastFmStarted) reportLastFmDelta(now)
                        flush(force = true)
                    } else {
                        if (!lastFmStarted) {
                            lastFmStarted = true
                            lastFmEngine.onTrackStarted(
                                trackKey = lastFmTrackKey,
                                title = song.title,
                                artist = sessionCredits.value.artist.orEmpty(),
                                album = sessionCredits.value.album.orEmpty(),
                                durationMs = song.duration
                            )
                        }
                        var tickCount = 0
                        while (true) {
                            delay(10_000L)
                            tickCount++
                            reportLastFmDelta(SystemClock.elapsedRealtime())
                            if (tickCount % 3 == 0) {
                                flush(force = false)
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Unable to record listening history", error)
            } finally {
                val endNow = SystemClock.elapsedRealtime()
                audible.setPlaying(false, endNow)
                accumulator.setPlaying(false, endNow)
                if (activeAccumulator === accumulator) activeAccumulator = null
                if (lastFmStarted) {
                    reportLastFmDelta(endNow)
                }
                // The final small DB write must survive song change or service teardown.
                withContext(NonCancellable + Dispatchers.IO) {
                    try { flush(force = true) } catch (error: Exception) {
                        Log.e(TAG, "Unable to flush listening history", error)
                    }
                }
            }
        }
    }

    fun close() {
        settings.unregisterOnSharedPreferenceChangeListener(pauseHistoryListener)
        activeAccumulator?.setPlaying(false, SystemClock.elapsedRealtime())
        activeAccumulator = null
    }
}
