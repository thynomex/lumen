package com.lumen.audio.viewmodel

import com.lumen.audio.model.SongItem
import com.lumen.audio.viewmodel.PlayerSharedViewModel.Companion.REPEAT_ALL
import com.lumen.audio.viewmodel.PlayerSharedViewModel.Companion.REPEAT_OFF
import com.lumen.audio.viewmodel.PlayerSharedViewModel.Companion.REPEAT_ONE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class QueueParityTest {
    private fun song(id: String) = SongItem.createOnlineSong(id, id, "Artist", null, 120_000, null)
    private val songs = listOf(song("Aa"), song("BB"), song("c"), song("c"))

    @Test fun manualNextBypassesRepeatOneAndWrapsWithoutChangingAutomaticRepeat() {
        val random = Random(1)
        assertEquals(1, nextQueueIndex(4, 1, REPEAT_ONE, false, random))
        assertEquals(2, nextQueueIndex(4, 1, REPEAT_ONE, false, random, manual = true))
        assertEquals(0, nextQueueIndex(4, 1, REPEAT_ONE, false, random, pendingIndex = 3, manual = true))
        assertEquals(-1, nextQueueIndex(4, 3, REPEAT_OFF, false, random, manual = true))
    }

    @Test fun shuffleUsesUnplayedVideoIdsDespiteHashCollisionsAndDuplicateOccurrences() {
        val random = Random(2)
        assertEquals(songs[0].id, songs[1].id)
        assertEquals(1, nextQueueIndex(4, 0, REPEAT_OFF, true, random, preparedIndex = 3, songs = songs, playedIds = setOf("Aa", "c")))
        assertEquals(3, nextQueueIndex(4, 0, REPEAT_OFF, true, random, preparedIndex = 3, songs = songs, playedIds = setOf("Aa")))
        val played = setOf("Aa", "BB", "c")
        assertEquals(-1, nextQueueIndex(4, 2, REPEAT_OFF, true, random, songs = songs, playedIds = played))
        repeat(12) {
            assertTrue(nextQueueIndex(4, 2, REPEAT_ALL, true, random, songs = songs, playedIds = played) in 0..1)
        }
    }

    @Test fun clearingUpcomingPreservesTheSelectedOccurrenceAndEarlierTracks() {
        assertEquals(songs.take(3), QueueClearMode.UPCOMING.retainedSongs(songs, 2))
        assertEquals(songs, QueueClearMode.UPCOMING.retainedSongs(songs, 3))
    }

    @Test fun clearingAllExceptCurrentKeepsTheExactDuplicateAtIndexZero() {
        val queue = songs + song("upcoming")
        val retained = requireNotNull(QueueClearMode.ALL_EXCEPT_CURRENT.retainedSongs(queue, 3))
        assertSame(queue[3], retained.single())
        assertEquals(0, retained.lastIndex)
    }

    @Test fun onlyClearingTheEntireQueueIsAllowedWithoutASelection() {
        for (cursor in listOf(-1, songs.size)) {
            assertNull(QueueClearMode.UPCOMING.retainedSongs(songs, cursor))
            assertNull(QueueClearMode.ALL_EXCEPT_CURRENT.retainedSongs(songs, cursor))
            assertEquals(emptyList<SongItem>(), QueueClearMode.ENTIRE_QUEUE.retainedSongs(songs, cursor))
        }
        assertEquals(emptyList<SongItem>(), QueueClearMode.ENTIRE_QUEUE.retainedSongs(songs, 1))
    }

    @Test fun disablingAutoplayRemovesOnlyMarkedFutureEntriesAndKeepsEqualManualCopies() {
        val history = song("history")
        val current = song("current")
        val automatic = song("automatic")
        val manualCopy = automatic.copy()
        val userAddition = song("user-addition")
        val queue = listOf(history, current, automatic, manualCopy, userAddition)
        val automaticEntries = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<SongItem, Boolean>()
        ).apply { add(automatic) }

        assertEquals(listOf(history, current, manualCopy, userAddition), queue.withoutUpcomingAutoplay(1, automaticEntries))
    }
}
