package com.lumen.audio.data.db

data class HistoryTotals(val playCount: Int, val durationMs: Long)
data class HistorySongCount(
    val songId: String, val title: String, val artist: String, val thumbnailUrl: String?, val count: Int
)
data class HistoryArtistCount(val artist: String, val count: Int, val thumbnailUrl: String?, val durationMs: Long = 0L)

data class HistoryAlbumCount(val albumId: String?, val albumName: String, val artist: String,
    val count: Int, val durationMs: Long, val thumbnailUrl: String?)

data class RecapTrackRow(val songId: String, val title: String, val artist: String,
    val thumbnailUrl: String?, val count: Int, val durationMs: Long)

data class RecapTotalsRow(val plays: Int, val durationMs: Long, val distinctTracks: Int, val firstPlays: Int)

internal const val RECAP_PLAY = "duration >= 30000"
internal const val RECAP_WINDOW = "$RECAP_PLAY AND timestamp >= :start AND timestamp < :end"


/** Shared by the Room migration and the JVM migration contract test. */
internal object PlaybackDatabaseIndexes {
    val statements = listOf(
        "CREATE INDEX IF NOT EXISTS index_playlist_songs_playlistId_position_addedAt ON playlist_songs (playlistId, position, addedAt)",
        "CREATE INDEX IF NOT EXISTS index_playlist_songs_songId ON playlist_songs (songId)",
        "CREATE INDEX IF NOT EXISTS index_history_events_timestamp ON history_events (timestamp)",
        "CREATE INDEX IF NOT EXISTS index_history_events_songId ON history_events (songId)",
        "CREATE INDEX IF NOT EXISTS index_history_events_artist ON history_events (artist)"
    )
}
