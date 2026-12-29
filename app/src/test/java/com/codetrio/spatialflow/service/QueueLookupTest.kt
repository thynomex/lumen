package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.model.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class QueueLookupTest {
    @Test fun numericVideoIdsRespectQueueOrderAndTransitionsOnlyMatchExactSongIds() {
        val first = SongItem(-4L, "First", "", 0, null, 0, 0, null).apply { videoId = "7" }
        val second = first.copy(id = 7)
        val last = first.copy(id = Long.MIN_VALUE).apply { videoId = "007" }
        val songs = listOf(first, second, last, second.copy())
        assertSame(first, songs.findQueueSong("7"))
        assertSame(last, songs.findQueueSong("007"))
        assertSame(first, songs.findQueueSong("-4"))
        assertEquals(1, songs.indexOfTransition("7"))
        assertEquals(3, songs.indexOfTransition("7", expectedIndex = 3))
        assertEquals(1, songs.indexOfTransition("7", expectedIndex = 2))
        assertEquals(2, songs.indexOfTransition(Long.MIN_VALUE.toString()))
        for (invalid in listOf(null, "", "+7", "007", "9223372036854775808")) {
            assertEquals(-1, songs.indexOfTransition(invalid))
        }
    }
}
