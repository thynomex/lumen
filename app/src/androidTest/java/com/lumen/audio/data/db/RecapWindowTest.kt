package com.lumen.audio.data.db

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.lumen.audio.ui.recap.RecapStorySource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class RecapWindowTest {
    @Test fun qualifiedRowsAndFirstPlaysUseTheSameExclusiveWindow() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, MusicDatabase::class.java).build()
        try {
            fun play(id: String, at: Long, duration: Long) = HistoryEventEntity(songId = id, title = id, artist = "Artist",
                duration = duration, timestamp = at, hourOfDay = 1, thumbnailUrl = null, artistId = "artist", albumId = "album", albumName = "Record")
            db.playlistDao().insertHistoryRows(listOf(play("old", 10, 30000), play("new", 11, 29999), play("new", 12, 30000),
                play("new", 13, 60000), play("old", 14, 30000), play("skip", 15, 29999), play("later", 16, 80000)))
            val result = RecapStorySource(db).loadRange(12, 16, TimeZone.getTimeZone("UTC"))
            assertEquals(HistoryTotals(3, 120000), result.totals)
            assertEquals(2, result.distinctTrackCount)
            assertEquals(1, result.firstPlays)
            assertEquals(120000L, result.topArtists.single().durationMs)
            assertEquals(3, result.topAlbums.single().count)
            assertEquals(listOf("new", "old"), result.topTracks.map { it.songId })
        } finally { db.close() }
    }
}
