package com.codetrio.spatialflow.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun getAllPlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    suspend fun backupPlaylists(): List<PlaylistEntity>

    @Query("""
        SELECT songs.* FROM playlist_songs AS songs
        INNER JOIN playlists ON playlists.id = songs.playlistId
        ORDER BY songs.playlistId, songs.position, songs.addedAt, songs.id
    """)
    suspend fun backupEntries(): List<PlaylistSongEntity>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getPlaylistById(id: Long): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Update
    suspend fun updatePlaylist(playlist: PlaylistEntity)

    @Delete
    suspend fun deletePlaylist(playlist: PlaylistEntity)

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY position ASC, addedAt ASC")
    fun getSongsForPlaylist(playlistId: Long): Flow<List<PlaylistSongEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSong(song: PlaylistSongEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSongs(songs: List<PlaylistSongEntity>): List<Long>

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun deletePlaylistSong(playlistId: Long, songId: String)

    @Query("UPDATE playlist_songs SET lufs = :lufs WHERE songId = :songId")
    suspend fun updateSongLufs(songId: String, lufs: Float)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun deleteAllSongsInPlaylist(playlistId: Long)

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun nextPosition(playlistId: Long): Int

    @Transaction
    suspend fun appendPlaylistSongs(songs: List<PlaylistSongEntity>) {
        val playlistId = songs.firstOrNull()?.playlistId ?: return
        val start = nextPosition(playlistId)
        insertPlaylistSongs(songs.mapIndexed { index, song ->
            require(song.playlistId == playlistId)
            song.copy(id = 0, position = start + index)
        })
    }

    @Query("SELECT * FROM playlists WHERE title = :title AND createdAt = :createdAt LIMIT 1")
    suspend fun findPlaylist(title: String, createdAt: Long): PlaylistEntity?

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY position, addedAt, id")
    suspend fun playlistEntries(playlistId: Long): List<PlaylistSongEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM history_events WHERE songId = :songId AND timestamp = :timestamp AND duration = :duration)")
    suspend fun hasPlay(songId: String, timestamp: Long, duration: Long): Boolean

    @Query("DELETE FROM playlists")
    suspend fun clearPlaylists()

    @Query("DELETE FROM playlist_songs")
    suspend fun clearPlaylistEntries()

    @Transaction
    suspend fun restoreLibrary(
        playlists: List<PlaylistEntity>?,
        songs: List<PlaylistSongEntity>,
        history: List<HistoryEventEntity>?,
        overwrite: Boolean
    ) {
        // Backup row IDs belong to the source database. Keep them only when unoccupied.
        val byPlaylist = songs.groupBy { it.playlistId }
        val ids = playlists.orEmpty().map { it.id }.toSet()
        require(ids.size == playlists.orEmpty().size && ids.containsAll(byPlaylist.keys)) {
            "Invalid playlist references in backup"
        }
        if (playlists != null && overwrite) {
            clearPlaylistEntries()
            clearPlaylists()
        }
        for (playlist in playlists.orEmpty()) {
            val match = if (overwrite) null else findPlaylist(playlist.title, playlist.createdAt)
            val target = match?.id ?: insertPlaylist(
                if (getPlaylistById(playlist.id) == null) playlist else playlist.copy(id = 0)
            )
            val entries = byPlaylist[playlist.id].orEmpty()
                .sortedWith(compareBy({ it.position }, { it.addedAt }))
            if (match == null) {
                insertPlaylistSongs(entries.map { it.copy(id = 0, playlistId = target) })
            } else {
                // Preserve intentional repeats while making repeated imports idempotent.
                val existing = playlistEntries(target).groupingBy { it.songId to it.addedAt }
                    .eachCount().toMutableMap()
                val additions = entries.filter { song ->
                    val key = song.songId to song.addedAt
                    val count = existing[key] ?: 0
                    if (count > 0) existing[key] = count - 1
                    count == 0
                }
                appendPlaylistSongs(additions.map { it.copy(playlistId = target) })
            }
        }
        if (history != null && overwrite) clearAllHistory()
        for (event in history.orEmpty()) {
            if (overwrite || !hasPlay(event.songId, event.timestamp, event.duration)) {
                insertHistoryEvent(event.copy(eventId = 0))
            }
        }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistoryEvent(event: HistoryEventEntity): Long

    @Query("SELECT * FROM history_events ORDER BY timestamp DESC")
    fun getAllHistoryEventsFlow(): Flow<List<HistoryEventEntity>>

    @Query("SELECT * FROM history_events ORDER BY timestamp DESC")
    suspend fun getAllHistoryEventsSync(): List<HistoryEventEntity>

    @Query("SELECT * FROM history_events ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentHistorySync(limit: Int): List<HistoryEventEntity>

    @Query("DELETE FROM history_events")
    suspend fun clearAllHistory()

    // Aggregate queries for Listening Recap (Instructions #12-16)
    @Query("SELECT COUNT(*) FROM history_events WHERE timestamp >= :since")
    fun getTotalPlaysCountFlow(since: Long = 0L): Flow<Int>

    @Query("SELECT COUNT(DISTINCT songId) FROM history_events WHERE timestamp >= :since")
    fun getUniqueSongsCountFlow(since: Long = 0L): Flow<Int>

    @Query("SELECT COALESCE(SUM(duration), 0) FROM history_events WHERE timestamp >= :since")
    fun getTotalListeningDurationFlow(since: Long = 0L): Flow<Long>

    @Query("SELECT songId, title, artist, MAX(NULLIF(TRIM(thumbnailUrl), '')) AS thumbnailUrl, COUNT(*) AS count, COALESCE(SUM(duration), 0) AS totalMs FROM history_events WHERE timestamp >= :since GROUP BY songId ORDER BY count DESC LIMIT :limit")
    fun getTopSongsFlow(limit: Int = 10, since: Long = 0L): Flow<List<TopSongRow>>

    @Query("SELECT artist, COUNT(*) AS count, MAX(NULLIF(TRIM(thumbnailUrl), '')) AS thumbnailUrl, COALESCE(SUM(duration), 0) AS totalMs FROM history_events WHERE timestamp >= :since GROUP BY artist ORDER BY count DESC LIMIT :limit")
    fun getTopArtistsFlow(limit: Int = 5, since: Long = 0L): Flow<List<TopArtistRow>>

    @Query("SELECT hourOfDay FROM history_events WHERE timestamp >= :since GROUP BY hourOfDay ORDER BY COUNT(*) DESC LIMIT 1")
    fun getPeakHourFlow(since: Long = 0L): Flow<Int?>

    // Bounded Recap event queries ([fromTimestamp, toTimestamp))
    @Query(
        """
        SELECT songId, title, artist, albumId, albumName, artistId, thumbnailUrl, timestamp, duration AS playTimeMs
        FROM history_events
        WHERE timestamp >= :fromTimestamp AND timestamp < :toTimestamp
        """
    )
    suspend fun recapEvents(fromTimestamp: Long, toTimestamp: Long): List<RecapEventRow>

    @Query(
        """
        SELECT DISTINCT songId FROM history_events
        WHERE timestamp < :beforeTimestamp AND songId IN (:songIds)
        """
    )
    suspend fun songsPlayedBefore(songIds: List<String>, beforeTimestamp: Long): List<String>

    @Query(
        """
        SELECT COALESCE(SUM(duration), 0) FROM history_events
        WHERE timestamp >= :fromTimestamp AND timestamp < :toTimestamp
        """
    )
    suspend fun listeningTotal(fromTimestamp: Long, toTimestamp: Long): Long

    @Query("SELECT MIN(timestamp) FROM history_events")
    suspend fun firstEventTimestamp(): Long?

    @Query(
        """
        SELECT MIN(timestamp) FROM history_events
        WHERE LOWER(TRIM(artist)) = :normalizedArtistName
        """
    )
    suspend fun firstEventTimestampForArtist(normalizedArtistName: String): Long?
}

data class RecapEventRow(
    val songId: String,
    val title: String,
    val artist: String,
    val albumId: String?,
    val albumName: String?,
    val artistId: String?,
    val thumbnailUrl: String?,
    val timestamp: Long,
    val playTimeMs: Long
)

data class TopSongRow(
    val songId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
    val count: Int,
    val totalMs: Long = 0L
)

data class TopArtistRow(
    val artist: String,
    val count: Int,
    val thumbnailUrl: String?,
    val totalMs: Long = 0L
)
