package com.lumen.audio.ui.recap

import androidx.compose.runtime.Immutable
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.data.db.HistoryArtistCount
import com.lumen.audio.data.db.HistorySongCount
import com.lumen.audio.data.db.HistoryTotals
import java.util.Calendar
import java.util.Collections
import java.util.TimeZone

enum class RecapPeriod(val label: String) {
    WEEK("7 Days"), MONTH("30 Days"), YEAR("This Year"), ALL_TIME("All Time");

    fun startMs(nowMs: Long, timeZone: TimeZone = TimeZone.getDefault()): Long = when (this) {
        WEEK -> (nowMs - 7L * 86_400_000).coerceAtLeast(0)
        MONTH -> (nowMs - 30L * 86_400_000).coerceAtLeast(0)
        YEAR -> Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMs
            set(Calendar.MONTH, Calendar.JANUARY)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis.coerceAtLeast(0)
        ALL_TIME -> 0
    }
}

data class RecapAggregates(
    val totals: HistoryTotals = HistoryTotals(0, 0),
    val topTracks: List<HistorySongCount> = emptyList(),
    val topArtists: List<HistoryArtistCount> = emptyList(),
    val peakHour: Int? = null,
    val distinctTrackCount: Int = 0,
    val trackDurationMs: Map<String, Long> = emptyMap(),
    val listeningStreakDays: Int = 0,
    val topAlbums: List<com.lumen.audio.data.db.HistoryAlbumCount> = emptyList(),
    val firstPlays: Int = 0
)

enum class ListeningPersonality(val title: String, val description: String) {
    NEW_LISTENER("Your story starts here", "Play a few tracks to find your listening rhythm."),
    EXPLORER("The explorer", "New sounds keep finding their way into your day."),
    NIGHT_OWL("The night owl", "Your favorite listening hours begin after dark."),
    EARLY_BIRD("The early bird", "Music gets your mornings moving."),
    LOYAL_FAN("The loyal fan", "Your favorites are always worth another listen."),
    DAYDREAMER("The daydreamer", "You keep a soundtrack for the everyday moments.")
}

enum class RecapSlideKind { TOTALS, TOP_TRACK, COUNTDOWN, ARTISTS, RHYTHM, SUMMARY }

@Immutable
data class RecapTrack(val id: String, val title: String, val artist: String, val artworkUrl: String?, val plays: Int, val minutes: Long)

@Immutable
data class RecapArtist(val name: String, val plays: Int, val artworkUrl: String?, val portraitUrl: String? = null, val minutes: Long = 0L)

@Immutable
data class RecapStorySlide(
    val kind: RecapSlideKind,
    val period: RecapPeriod,
    val totalMinutes: Long,
    val tracksPlayed: Int,
    val topTracks: List<RecapTrack>,
    val topArtists: List<RecapArtist>,
    val peakHour: Int?,
    val diversityRatio: Double,
    val personality: ListeningPersonality,
    val listeningStreakDays: Int = 0,
    val playlistTracks: List<RecapTrack> = topTracks
) {
    val artworkUrl: String? get() = if (kind == RecapSlideKind.ARTISTS) topArtists.firstOrNull()?.let { it.portraitUrl ?: it.artworkUrl }
        else topTracks.firstOrNull()?.artworkUrl
}

object RecapStoryModel {
    fun build(aggregates: RecapAggregates, period: RecapPeriod = RecapPeriod.ALL_TIME): List<RecapStorySlide> {
        val plays = aggregates.totals.playCount.coerceAtLeast(0)
        val minutes = aggregates.totals.durationMs.coerceAtLeast(0) / 60_000
        val diversity = if (plays > 0) (aggregates.distinctTrackCount.toDouble() / plays).coerceIn(0.0, 1.0) else 0.0
        val hour = aggregates.peakHour?.takeIf { it in 0..23 }
        val rankedTracks = Collections.unmodifiableList(aggregates.topTracks.take(10).map { row ->
            RecapTrack(row.songId, row.title, ArtistCredit.display(row.artist), row.thumbnailUrl, row.count.coerceAtLeast(0),
                aggregates.trackDurationMs[row.songId]?.coerceAtLeast(0)?.div(60_000) ?: 0)
        })
        val tracks = rankedTracks.subList(0, minOf(5, rankedTracks.size))
        val artists = Collections.unmodifiableList(aggregates.topArtists.take(5).map { row -> RecapArtist(ArtistCredit.display(row.artist), row.count.coerceAtLeast(0), row.thumbnailUrl, minutes = row.durationMs / 60_000L) })
        val personality = classify(plays, hour, diversity)
        val streak = aggregates.listeningStreakDays.coerceAtLeast(0)
        return Collections.unmodifiableList(RecapSlideKind.entries.map { kind ->
            RecapStorySlide(kind, period, minutes, plays, tracks, artists, hour, diversity, personality, streak,
                playlistTracks = if (kind == RecapSlideKind.SUMMARY) rankedTracks else tracks)
        })
    }

    fun classify(plays: Int, peakHour: Int?, diversityRatio: Double): ListeningPersonality = when {
        plays <= 0 -> ListeningPersonality.NEW_LISTENER
        diversityRatio >= 0.7 && plays >= 5 -> ListeningPersonality.EXPLORER
        peakHour in listOf(22, 23, 0, 1, 2, 3, 4) -> ListeningPersonality.NIGHT_OWL
        peakHour != null && peakHour in 5..9 -> ListeningPersonality.EARLY_BIRD
        diversityRatio < 0.25 && plays >= 5 -> ListeningPersonality.LOYAL_FAN
        else -> ListeningPersonality.DAYDREAMER
    }
}
