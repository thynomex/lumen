package com.lumen.audio.data.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersistedArtistRepairTest {
    @Test fun bulkPlaylistNormalizesMissingArtistsAndReusesCreditsFromTheBatchAndHistory() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, MusicDatabase::class.java).build()
        try {
            val dao = db.playlistDao()
            dao.insertHistoryEvent(HistoryEventEntity(songId = "heard", title = "Track", artist = "History performer",
                duration = 2000, thumbnailUrl = null, timestamp = 42, hourOfDay = 9))
            val first = PlaylistSongEntity(id = 110, playlistId = 77, position = 8, songId = "uncredited",
                title = "Track", artist = "  Unknown ARTIST\t", album = "Album", duration = 7000,
                thumbnailUrl = "cover", addedAt = 10, lufs = -9f, isExplicit = true)
            val input = listOf(first, first.copy(songId = "duplicate", artist = "<unknown>"),
                first.copy(songId = "heard", artist = "Unknown Artist"),
                first.copy(songId = "duplicate", title = "Second occurrence", artist = "  Lead feat. Guest  "))
            val playlistId = dao.createPlaylistWithSongs(PlaylistEntity(title = "Queue"), input)

            val rows = dao.getSongsForPlaylist(playlistId).first()
            val credits = listOf("", "Lead feat. Guest", "History performer", "Lead feat. Guest")
            assertEquals(input.mapIndexed { index, song ->
                song.copy(id = 0, playlistId = playlistId, position = index, artist = credits[index])
            }, rows.map { it.copy(id = 0) })
        } finally {
            db.close()
        }
    }

    @Test fun creditedPlaybackRepairsExistingPlaylistAndHistoryRowsAndALaterSparseInsert() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, MusicDatabase::class.java).build()
        try {
            val dao = db.playlistDao()
            val legacy = PlaylistSongEntity(playlistId = 7, songId = "id", title = "Title", artist = " UnKnOwn artist\t",
                album = "Album", duration = 7000, position = 5, lufs = -9f, isExplicit = true)
            dao.insertPlaylistSongRow(legacy)
            dao.insertPlaylistSongRow(legacy.copy(playlistId = 8, artist = "Existing credit"))
            val visit = HistoryEventEntity(songId = "id", title = "Title", artist = "<unknown>", duration = 3900,
                thumbnailUrl = null, timestamp = 1234, hourOfDay = 9)
            dao.insertHistoryRow(visit)
            dao.insertHistoryRow(visit.copy(songId = "other"))
            dao.reconcileArtists(mapOf("id" to "Primary feat. Guest"))
            val repaired = dao.getSongsForPlaylist(7).first().single()
            assertEquals(legacy.copy(id = repaired.id, artist = "Primary feat. Guest"), repaired)
            assertEquals("Existing credit", dao.getSongsForPlaylist(8).first().single().artist)
            val history = dao.getAllHistoryEventsFlow().first()
            assertEquals("Primary feat. Guest", history.single { it.songId == "id" }.artist)
            assertEquals(3900L, history.single { it.songId == "id" }.duration)
            assertEquals("<unknown>", history.single { it.songId == "other" }.artist)
            // A late flush after an artist repair must still use the persisted credit.
            dao.insertPlaylistSong(legacy.copy(songId = "late", artist = "Performer"))
            dao.insertHistoryEvent(visit.copy(songId = "late", artist = "Unknown Artist"))
            assertEquals("Performer", dao.getAllHistoryEventsFlow().first().single { it.songId == "late" }.artist)
        } finally {
            db.close()
        }
    }
}
