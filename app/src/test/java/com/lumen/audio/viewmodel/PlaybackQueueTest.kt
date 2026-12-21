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

class PlaybackQueueTest {
    @Test fun selectingACreditedCopyRepairsTheQueuedOccurrenceWithoutReplacingItsPlaybackData() {
        val original = SongItem.createOnlineSong("Aa", "Title", "Unknown artist", "https://source",
            3210L, "cover", isExplicit = true).apply { albumName = "Album"; lufs = -8f; artworkVersion = 24 }
        val collision = SongItem.createOnlineSong("BB", "Other", null, null, 0, null)
        assertEquals(original.id, collision.id)
        val credited = SongItem.createOnlineSong("Aa", "Different title", " Lead & Guest ", null, 0, null, "UCcredit")
        val queue = listOf(original, collision, original)
        val updated = queue.mergeTrackMetadata(credited, credited.artist)
        assertEquals(2, updated.indexOfTrack(credited, 2))
        assertSame(collision, updated[1])
        for (index in listOf(0, 2)) {
            val entry = updated[index]
            assertEquals("Lead & Guest", entry.artist)
            assertEquals("UCcredit", entry.artistId)
            assertEquals("Title", entry.title)
            assertEquals("https://source", entry.path)
            assertEquals("cover", entry.thumbnailUrl)
            assertEquals(3210L, entry.duration)
            assertEquals("Album", entry.albumName)
            assertTrue(entry.isExplicit)
            assertEquals(-8f, entry.lufs)
            assertEquals(24L, entry.artworkVersion)
        }
        assertSame(updated, updated.mergeTrackMetadata(credited, "Unknown Artist"))
    }

    @Test fun restoreReconcilesBothDirectionsAtTheSavedDuplicateAndRetainsPosition() {
        val selected = SongItem(8, "Saved title", " Unknown artist ", 4, null, 500, 11, null)
        val other = selected.copy(id = 9, artist = "Other")
        val stored = selected.copy(title = "Queue title", artist = "From queue")
        val restored = PlaybackRestoreSnapshot(selected, listOf(selected, other, stored), 2, 278).withQueueCredit()
        assertEquals(2, restored.index)
        assertEquals(278L, restored.positionMs)
        assertSame(restored.song, restored.queue[2])
        assertEquals("Saved title", restored.song.title)
        assertEquals(listOf("From queue", "Other", "From queue"), restored.queue.map { it.artist })
        val inverse = PlaybackRestoreSnapshot(stored, listOf(other, selected), 1, 77).withQueueCredit()
        assertSame(inverse.song, inverse.queue[1])
        assertEquals("From queue", inverse.queue[1].artist)
        assertSame(other, inverse.queue.first())
    }

    @Test fun replacingAQueueCanRecoverAnUnselectedDuplicateFromEitherQueue() {
        val selected = SongItem(1, "A", "", 0, null, 0, 0, null)
        val other = selected.copy(id = 2, title = "B", artist = "Unknown artist")
        val previous = listOf(selected.copy(artist = "Artist A"))
        val queue = listOf(other, selected, other.copy(artist = "Artist B"))
        assertEquals(listOf("Artist B", "Artist A", "Artist B"),
            queue.retainQueueCredits(previous, null).map { it.artist })
        val restored = PlaybackRestoreSnapshot(selected, queue, 1, 500).withQueueCredit()
        assertEquals(1, restored.index)
        assertEquals(listOf("Artist B", "", "Artist B"), restored.queue.map { it.artist })
    }

    @Test fun restoringALegacyJsonSelectionWithNullArtistKeepsItsExternalUriAndQueueCredit() {
        val gson = com.google.gson.Gson()
        val json = """{"id":-17,"title":"Document","artist":null,"uriString":"content://docs/song-17"}"""
        val legacy = gson.fromJson(json, SongItem::class.java)
        val queued = gson.fromJson(json.replace("null", "\"Document artist\""), SongItem::class.java)
        val restored = PlaybackRestoreSnapshot(legacy, listOf(queued), 0, 101).withQueueCredit()
        assertEquals("Document artist", restored.song.artist)
        assertEquals("content://docs/song-17", restored.song.storedSource)
        assertEquals(101L, restored.positionMs)
    }

    @Test
    fun rapidNextAdvancesPastThePendingOccurrenceWhileAutomaticNextUsesTheAudibleOne() {
        val random = Random(4L)
        assertEquals(1, nextQueueIndex(4, 0, REPEAT_OFF, false, random))
        assertEquals(2, nextQueueIndex(4, 0, REPEAT_OFF, false, random, pendingIndex = 1))
        assertEquals(-1, nextQueueIndex(4, 0, REPEAT_OFF, false, random, pendingIndex = 3))
        assertEquals(0, nextQueueIndex(4, 0, REPEAT_ALL, false, random, pendingIndex = 3))
        assertEquals(2, nextQueueIndex(4, 0, REPEAT_ONE, false, random, pendingIndex = 2))
        repeat(10) { assertTrue(nextQueueIndex(4, 0, REPEAT_OFF, true, random, pendingIndex = 2) != 2) }
    }

    @Test
    fun previousUsesPendingSelectionEvenIfTheAudibleTrackHasPlayedForMinutes() {
        val random = Random(5L)
        assertNull(previousQueueIndex(4, 1, null, 3_001, REPEAT_OFF, false, random))
        assertEquals(0, previousQueueIndex(4, 1, null, 3_000, REPEAT_OFF, false, random))
        assertEquals(1, previousQueueIndex(4, 0, 2, 90_000, REPEAT_OFF, false, random))
        assertEquals(0, previousQueueIndex(4, 2, 0, 90_000, REPEAT_OFF, false, random))
        assertEquals(3, previousQueueIndex(4, 2, 0, 90_000, REPEAT_ALL, false, random))
        repeat(10) { assertTrue(previousQueueIndex(4, 0, 2, 90_000, REPEAT_OFF, true, random) != 2) }
    }

    @Test
    fun shuffleNextReusesThePreparedOccurrenceUnlessTheUserAlreadySkippedPastIt() {
        val random = Random(6L)
        assertEquals(3, nextQueueIndex(4, 0, REPEAT_ALL, true, random, preparedIndex = 3))
        assertEquals(0, nextQueueIndex(4, 0, REPEAT_ONE, true, random, preparedIndex = 3))
        assertEquals(1, nextQueueIndex(4, 0, REPEAT_OFF, false, random, preparedIndex = 3))
        repeat(10) {
            assertTrue(nextQueueIndex(4, 0, REPEAT_ALL, true, random, pendingIndex = 3, preparedIndex = 3) != 3)
        }
    }

    @Test
    fun nextHonorsQueueBoundariesAndPlaybackModes() {
        val random = Random(2L)
        assertEquals(-1, nextQueueIndex(0, -1, REPEAT_ALL, true, random))
        assertEquals(0, nextQueueIndex(3, -1, REPEAT_OFF, false, random))
        assertEquals(-1, nextQueueIndex(3, 2, REPEAT_OFF, false, random))
        assertEquals(0, nextQueueIndex(3, 2, REPEAT_ALL, false, random))
        assertEquals(1, nextQueueIndex(3, 1, REPEAT_ONE, true, random))
        assertEquals(2, nextQueueIndex(3, 1, REPEAT_ONE, false, random, manual = true))
        assertEquals(0, nextQueueIndex(3, 2, REPEAT_ONE, false, random, manual = true))
        repeat(10) { assertTrue(nextQueueIndex(3, 1, REPEAT_OFF, true, random) in listOf(0, 2)) }
    }

    @Test
    fun shuffledManualNextOnlyStartsANewCycleWhenRepeatAllIsEnabled() {
        val songs = listOf(
            SongItem(1, "A", "Artist", 0, null, 0, 0, null),
            SongItem(2, "B", "Artist", 0, null, 0, 0, null),
            SongItem(3, "C", "Artist", 0, null, 0, 0, null)
        )
        val played = songs.mapTo(mutableSetOf()) { it.storageId }
        val random = Random(7L)

        assertEquals(-1, nextQueueIndex(songs.size, 2, REPEAT_ONE, true, random,
            manual = true, songs = songs, playedIds = played))
        assertTrue(nextQueueIndex(songs.size, 2, REPEAT_ALL, true, random,
            manual = true, songs = songs, playedIds = played) in 0..1)
    }

    @Test
    fun nativeTransitionUsesThePreparedOccurrenceInsteadOfTheFirstMatchingId() {
        val first = SongItem(7, "First", "Artist", 0, null, 0, 0, null)
        val second = first.copy(title = "Second file")
        val last = first.copy(id = 8)
        val songs = listOf(first, second, first, last)
        assertEquals(1, songs.indexOfQueueEntry(7, 1))
        assertEquals(2, songs.indexOfQueueEntry(7, 2))
        assertEquals(3, songs.indexOfQueueEntry(8, 1))
        assertEquals(0, songs.indexOfQueueEntry(7, null))
        assertEquals(-1, songs.indexOfQueueEntry(9, 2))
    }
}
