package com.lumen.audio.data.db

import androidx.room.*
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.util.LocalTrackMetadata
import kotlinx.coroutines.flow.Flow

data class StoredTrackArtist(val songId: String, val artist: String)

@Dao
interface PlaylistDao {

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun getAllPlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getPlaylistById(id: Long): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Update
    suspend fun updatePlaylist(playlist: PlaylistEntity)

    @Delete
    suspend fun deletePlaylist(playlist: PlaylistEntity)

    @Transaction
    suspend fun deletePlaylistWithSongs(playlistId: Long) {
        val playlist = getPlaylistById(playlistId) ?: return
        deleteAllSongsInPlaylist(playlistId)
        deletePlaylist(playlist)
    }

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY position ASC, addedAt ASC")
    fun getSongsForPlaylist(playlistId: Long): Flow<List<PlaylistSongEntity>>

    @Query("SELECT * FROM playlist_songs ORDER BY playlistId ASC, position ASC, addedAt ASC")
    suspend fun getAllPlaylistSongsOnce(): List<PlaylistSongEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSongRow(song: PlaylistSongEntity): Long

    @Transaction
    suspend fun insertPlaylistSong(song: PlaylistSongEntity): Long {
        val artist = reconcileArtists(mapOf(song.songId to song.artist))[song.songId]
        return insertPlaylistSongRow(song.copy(artist = artist.orEmpty()))
    }

    @Insert
    suspend fun insertPlaylistSongs(songs: List<PlaylistSongEntity>)

    @Transaction
    suspend fun createPlaylistWithSongs(playlist: PlaylistEntity, songs: List<PlaylistSongEntity>): Long {
        val id = insertPlaylist(playlist)
        insertPlaylistSongs(songs.mapIndexed { index, song ->
            song.copy(id = 0, playlistId = id, position = index, artist = ArtistCredit.known(song.artist).orEmpty())
        })
        reconcileArtists(songs.associate { it.songId to null })
        return id
    }

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun nextPosition(playlistId: Long): Int

    @Transaction
    suspend fun appendSongs(playlistId: Long, songs: List<PlaylistSongEntity>) {
        checkNotNull(getPlaylistById(playlistId)) { "Playlist was deleted" }
        val start = nextPosition(playlistId)
        insertPlaylistSongs(songs.mapIndexed { index, row ->
            row.copy(id = 0, playlistId = playlistId, position = start + index, artist = ArtistCredit.known(row.artist).orEmpty())
        })
        reconcileArtists(songs.associate { it.songId to null })
    }

    @Query("UPDATE playlists SET title = :title WHERE id = :id")
    suspend fun renamePlaylist(id: Long, title: String): Int

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun deletePlaylistSong(playlistId: Long, songId: String)

    @Query("UPDATE playlist_songs SET lufs = :lufs WHERE songId = :songId")
    suspend fun updateSongLufs(songId: String, lufs: Float)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun deleteAllSongsInPlaylist(playlistId: Long)

    @Query("SELECT COUNT(*) FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun getSongCountForPlaylistSync(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistoryRow(event: HistoryEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistoryRows(events: List<HistoryEventEntity>)

    @Transaction
    suspend fun insertHistoryEvent(event: HistoryEventEntity): Long {
        val artist = reconcileArtists(mapOf(event.songId to event.artist))[event.songId]
        return insertHistoryRow(event.copy(artist = artist.orEmpty()))
    }

    @Transaction
    suspend fun insertHistoryEvents(events: List<HistoryEventEntity>) {
        if (events.isEmpty()) return
        insertHistoryRows(events.map { event ->
            event.copy(eventId = 0, artist = ArtistCredit.known(event.artist).orEmpty())
        })
        reconcileArtists(events.associate { it.songId to null })
    }

    @Query("SELECT songId, artist FROM playlist_songs WHERE songId IN (:ids) UNION SELECT songId, artist FROM history_events WHERE songId IN (:ids)")
    suspend fun storedArtists(ids: List<String>): List<StoredTrackArtist>

    @Query("UPDATE playlist_songs SET artist = :artist WHERE songId = :songId AND artist IN (:oldValues)")
    suspend fun repairPlaylistArtists(songId: String, artist: String, oldValues: List<String>)

    @Query("UPDATE history_events SET artist = :artist WHERE songId = :songId AND artist IN (:oldValues)")
    suspend fun repairHistoryArtists(songId: String, artist: String, oldValues: List<String>)

    /** Resolve old spellings with the same rules as new metadata, preserving existing real credits. */
    @Transaction
    suspend fun reconcileArtists(candidates: Map<String, String?>): Map<String, String> {
        val resolved = mutableMapOf<String, String>()
        // The union binds each ID twice, including on devices with SQLite's 999-parameter limit.
        for (ids in candidates.keys.chunked(400)) {
            val stored = storedArtists(ids).groupBy({ it.songId }, { it.artist })
            for (id in ids) {
                val values = stored[id].orEmpty()
                val credit = ArtistCredit.known(candidates[id])
                    ?.takeUnless(LocalTrackMetadata::looksQuestionMarkCorrupted)
                    ?: values.mapNotNull(ArtistCredit::known)
                        .filterNot(LocalTrackMetadata::looksQuestionMarkCorrupted)
                        .distinctBy { it.lowercase() }
                        .singleOrNull() ?: continue
                resolved[id] = credit
                val missing = values.filter {
                    ArtistCredit.known(it) == null || LocalTrackMetadata.looksQuestionMarkCorrupted(it)
                }
                if (missing.isNotEmpty()) {
                    repairPlaylistArtists(id, credit, missing)
                    repairHistoryArtists(id, credit, missing)
                }
            }
        }
        return resolved
    }

    @Query("UPDATE history_events SET duration = :durationMs WHERE eventId = :eventId")
    suspend fun updateHistoryDuration(eventId: Long, durationMs: Long)

    @Query("SELECT COUNT(*) AS playCount, COALESCE(SUM(duration), 0) AS durationMs FROM history_events WHERE $RECAP_PLAY")
    fun getHistoryTotals(): Flow<HistoryTotals>

    @Query("SELECT songId, title, artist, thumbnailUrl, COUNT(*) AS count FROM history_events WHERE $RECAP_PLAY GROUP BY songId ORDER BY count DESC, MAX(timestamp) DESC LIMIT 10")
    fun getTopHistorySongs(): Flow<List<HistorySongCount>>

    @Query("SELECT artist, COUNT(*) AS count, SUM(duration) AS durationMs, MAX(NULLIF(thumbnailUrl, '')) AS thumbnailUrl FROM history_events WHERE $RECAP_PLAY GROUP BY artist ORDER BY count DESC, MAX(timestamp) DESC LIMIT 5")
    fun getTopHistoryArtists(): Flow<List<HistoryArtistCount>>

    @Query("SELECT hourOfDay FROM history_events WHERE $RECAP_PLAY GROUP BY hourOfDay ORDER BY COUNT(*) DESC, hourOfDay ASC LIMIT 1")
    fun getPeakListeningHour(): Flow<Int?>

    @Query("""SELECT COUNT(*) AS plays, COALESCE(SUM(duration),0) AS durationMs,
        COUNT(DISTINCT songId) AS distinctTracks,
        COUNT(DISTINCT CASE WHEN NOT EXISTS (
            SELECT 1 FROM history_events AS earlier WHERE earlier.songId = event.songId
            AND earlier.timestamp < :start AND earlier.duration >= 30000
        ) THEN event.songId END) AS firstPlays
        FROM history_events AS event WHERE $RECAP_WINDOW""")
    suspend fun recapTotals(start: Long, end: Long): RecapTotalsRow

    @Query("""SELECT songId, title, artist, thumbnailUrl, COUNT(*) AS count, SUM(duration) AS durationMs
        FROM history_events WHERE $RECAP_WINDOW GROUP BY songId
        ORDER BY count DESC, MAX(timestamp) DESC, songId LIMIT 10""")
    suspend fun recapTracks(start: Long, end: Long): List<RecapTrackRow>

    @Query("""SELECT artist, COUNT(*) AS count, MAX(NULLIF(thumbnailUrl,'')) AS thumbnailUrl,
        SUM(duration) AS durationMs FROM history_events WHERE $RECAP_WINDOW AND TRIM(artist) <> ''
        GROUP BY LOWER(TRIM(artist)) ORDER BY count DESC, MAX(timestamp) DESC, artist LIMIT 5""")
    suspend fun recapArtists(start: Long, end: Long): List<HistoryArtistCount>

    @Query("""SELECT albumId, TRIM(albumName) AS albumName, artist, COUNT(*) AS count,
        SUM(duration) AS durationMs, MAX(NULLIF(thumbnailUrl,'')) AS thumbnailUrl
        FROM history_events WHERE $RECAP_WINDOW AND TRIM(albumName) <> ''
        AND LOWER(TRIM(albumName)) NOT IN ('unknown album','<unknown>')
        GROUP BY COALESCE(NULLIF(TRIM(albumId),''), 'name:' || LOWER(TRIM(albumName)) || ':' || LOWER(TRIM(artist)))
        ORDER BY count DESC, MAX(timestamp) DESC, albumName LIMIT 5""")
    suspend fun recapAlbums(start: Long, end: Long): List<HistoryAlbumCount>

    @Query("SELECT hourOfDay FROM history_events WHERE $RECAP_WINDOW GROUP BY hourOfDay ORDER BY COUNT(*) DESC, hourOfDay LIMIT 1")
    suspend fun recapPeak(start: Long, end: Long): Int?

    @Query("SELECT timestamp FROM history_events WHERE $RECAP_WINDOW ORDER BY timestamp")
    suspend fun recapTimes(start: Long, end: Long): List<Long>

    @Query("""UPDATE history_events SET duration=:durationMs, albumId=COALESCE(:albumId,albumId),
        albumName=COALESCE(:albumName,albumName), artistId=COALESCE(:artistId,artistId),
        artist=COALESCE(NULLIF(:artist,''),artist) WHERE eventId=:eventId""")
    suspend fun updateListeningEvent(eventId: Long, durationMs: Long, albumId: String?, albumName: String?, artistId: String?, artist: String?)

    @Query("SELECT * FROM history_events ORDER BY timestamp DESC")
    fun getAllHistoryEventsFlow(): Flow<List<HistoryEventEntity>>

    @Query("DELETE FROM history_events")
    suspend fun clearAllHistory()
}
