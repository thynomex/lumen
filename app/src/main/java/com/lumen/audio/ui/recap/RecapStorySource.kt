package com.lumen.audio.ui.recap

import androidx.room.withTransaction
import com.lumen.audio.data.db.HistorySongCount
import com.lumen.audio.data.db.HistoryTotals
import com.lumen.audio.data.db.MusicDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import java.util.TimeZone

class RecapStorySource(private val database: MusicDatabase) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(period: RecapPeriod, nowMs: Long? = null, timeZone: TimeZone = TimeZone.getDefault()): Flow<List<RecapStorySlide>> =
        database.invalidationTracker.createFlow("history_events", emitInitialState = true).mapLatest {
            withContext(Dispatchers.IO) {
                RecapStoryModel.build(load(period, nowMs ?: System.currentTimeMillis(), timeZone), period)
            }
        }

    private suspend fun load(period: RecapPeriod, nowMs: Long, timeZone: TimeZone) =
        loadRange(period.startMs(nowMs, timeZone), nowMs, timeZone)

    suspend fun loadRange(start: Long, end: Long, zone: TimeZone): RecapAggregates = database.withTransaction {
        val dao = database.playlistDao()
        val totals = dao.recapTotals(start, end)
        val tracks = dao.recapTracks(start, end)
        RecapAggregates(
            totals = HistoryTotals(totals.plays, totals.durationMs),
            topTracks = tracks.map { HistorySongCount(it.songId, it.title, it.artist, it.thumbnailUrl, it.count) },
            topArtists = dao.recapArtists(start, end),
            peakHour = dao.recapPeak(start, end),
            distinctTrackCount = totals.distinctTracks,
            trackDurationMs = tracks.associate { it.songId to it.durationMs },
            listeningStreakDays = longestRecapStreak(dao.recapTimes(start, end), zone),
            topAlbums = dao.recapAlbums(start, end),
            firstPlays = totals.firstPlays
        )
    }
}

internal fun longestRecapStreak(times: List<Long>, zone: TimeZone): Int {
    var previous = Long.MIN_VALUE
    var current = 0
    var best = 0
    for (time in times) {
        val day = Math.floorDiv(time + zone.getOffset(time), 86_400_000L)
        if (day == previous) continue
        current = if (day == previous + 1) current + 1 else 1
        previous = day
        best = maxOf(best, current)
    }
    return best
}
