package com.codetrio.spatialflow.ui.library

import com.codetrio.spatialflow.model.SongItem
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceSongsTest {
    @Test fun searchKeepsDisplayedQueueOrderAcrossTiesAndStorageFilters() {
        val a = SongItem(1, "Echo", "Z", 0, "/storage/emulated/0/a", 1, 3, null)
        val b = a.copy(id = 2, title = "echo", artist = "A", duration = 2)
        val c = a.copy(id = 3, title = "A", artist = "Echo", path = null, data = "/storage/card/c", dateAdded = 4)
        val songs = listOf(a, a.copy(id = 4, title = "B"), b, c)
        val storage = songs.splitByStorage(false)
        assertEquals(true, storage.hasCard)
        assertEquals(listOf(c), storage.card)
        assertEquals(false, storage.phone.splitByStorage(false).hasCard)
        assertEquals(true, storage.phone.splitByStorage(true).hasCard)
        assertEquals(listOf(a, b), storage.phone.matchingSongs("ECHO"))
        val all = songs
        for ((key, expected) in mapOf(
            "A_Z" to listOf(c, a, b),
            "ARTIST" to listOf(b, c, a),
            "DATE_ADDED" to listOf(c, a, b),
            "DURATION" to listOf(b, a, c)
        )) {
            assertEquals(expected, all.orderedSongs(key, true).matchingSongs("Echo"))
            assertEquals(expected.reversed(), all.orderedSongs(key, false).matchingSongs("Echo"))
        }
    }
}
