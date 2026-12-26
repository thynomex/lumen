package com.lumen.audio.viewmodel.lyrics

import com.lumen.audio.ui.player.forLyricsStudio
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.model.SongItem
import org.junit.Assert.*
import org.junit.Test

class PlayerLyricsStateControllerTest {
    @Test fun metadataRepairsReachOnlyTheSelectedRequestAndKeepTheFullCredit() {
        val repaired = mutableListOf<Triple<SongItem, String?, String?>>()
        val controller = PlayerLyricsStateController("LyricsTest", onMetadataRepaired = { original, title, artist ->
            repaired.add(Triple(original, title, artist))
        })
        val first = song(1)
        controller.clearForSongChange(first)
        val stale = controller.createCallback(1, true, "Instrumental", false)
        val selected = song(1)
        controller.clearForSongChange(selected)
        val active = controller.createCallback(1, true, "Instrumental", false)
        stale.onMetadataRepaired("Wrong title", "Wrong artist")
        active.onMetadataRepaired("Song (Live)", "Artist feat. Guest")
        assertEquals(1, repaired.size)
        assertSame(selected, repaired.single().first)
        assertEquals("Song (Live)", repaired.single().second)
        assertEquals("Artist feat. Guest", repaired.single().third)
    }

    @Test fun winnerFailuresAndTheCacheFoundCallbackReuseOneParsedList() {
        val controller = PlayerLyricsStateController("LyricsTest")
        controller.clearForSongChange(song(1))
        val callback = controller.createCallback(1, true, "Instrumental", false)
        val result = LyricsResult(providerName = "Winner").setSyncedLyrics("[00:01.00]First\n[00:02.00]Second")
        callback.onProviderResult("Winner", result)
        assertNull(controller.syncedLyrics.value)
        callback.onLyricsFound(result)
        val lines = controller.syncedLyrics.value
        assertSame(result.parsedLines, lines)
        repeat(8) { callback.onProviderResult("Failure$it", null) }
        callback.onLyricsFound(result)
        assertSame(lines, controller.syncedLyrics.value)
        assertEquals(9, controller.providerResults.value.size)
        assertEquals("First", lines!!.first().content)
    }

    @Test fun songChangeCancelsTheFetchAndInvalidatesCallbacksEvenForTheSameId() {
        var cancellations = 0
        val controller = PlayerLyricsStateController("LyricsTest") { cancellations++ }
        controller.clearForSongChange(song(1))
        val stale = controller.createCallback(1, true, "Instrumental", false)
        controller.clearForSongChange(song(1))
        val result = LyricsResult(plainLyrics = "Stale")
        stale.onProviderResult("Old", result)
        stale.onLyricsFound(result)
        assertNull(controller.plainLyrics.value)
        assertTrue(controller.providerResults.value.isEmpty())
        assertEquals(2, cancellations)
    }

    @Test fun laterCandidateCannotReplaceTheWinnerUntilTheEngineApprovesIt() {
        val controller = PlayerLyricsStateController("LyricsTest")
        controller.clearForSongChange(song(1))
        val callback = controller.createCallback(1, true, "Instrumental", false)
        val first = LyricsResult(providerName = "First", confidence = 0.85f).setSyncedLyrics("[00:01.00]First")
        val later = LyricsResult(providerName = "Later", confidence = 0.90f).setSyncedLyrics("[00:01.00]Later")
        callback.onProviderResult("First", first)
        callback.onLyricsFound(first)
        callback.onProviderResult("Later", later)
        assertSame(first.parsedLines, controller.syncedLyrics.value)
        assertEquals("First", controller.selectedProvider.value)
        assertSame(later, controller.providerResults.value["Later"])
        callback.onLyricsUpgraded(later)
        assertSame(later.parsedLines, controller.syncedLyrics.value)
        assertEquals("Later", controller.selectedProvider.value)
    }

    @Test fun refindKeepsOfflineAliasAndManualSelectionUntilSongChanges() {
        val controller = PlayerLyricsStateController("LyricsTest")
        controller.clearForSongChange(song(1))
        val callback = controller.createCallback(1, true, "Instrumental", false)
        val saved = LyricsResult(providerName = "Original").setSyncedLyrics("[00:01.00]Saved")
        val live = LyricsResult(providerName = "Original").setSyncedLyrics("[00:02.00]Live")
        callback.onProviderResult("Offline", saved)
        callback.onLyricsFound(saved)
        assertEquals("Offline", controller.selectedProvider.value)
        controller.selectProvider("Offline")
        callback.onProviderResult("Original", live)
        callback.onLyricsUpgraded(live)
        callback.onLyricsFound(live)
        assertSame(saved.parsedLines, controller.syncedLyrics.value)
        controller.clearForSongChange(song(2))
        controller.createCallback(2, true, "Instrumental", false).onLyricsFound(live)
        callback.onLyricsFound(saved)
        assertSame(live.parsedLines, controller.syncedLyrics.value)
        assertEquals("Original", controller.selectedProvider.value)
    }

    @Test fun selectingAnAlternateProviderUsesItsPreparedLyrics() {
        val controller = PlayerLyricsStateController("LyricsTest")
        controller.clearForSongChange(song(1))
        val callback = controller.createCallback(1, true, "Instrumental", false)
        val first = LyricsResult(plainLyrics = "First", providerName = "First", confidence = 0.9f).prepareParsedLines()
        val second = LyricsResult(providerName = "Second", confidence = 0.95f).setSyncedLyrics("[00:01.00]Second")
        callback.onProviderResult("First", first)
        callback.onProviderResult("Second", second)
        controller.selectProvider("First")
        assertEquals("First", controller.plainLyrics.value)
        assertNull(controller.syncedLyrics.value)
        controller.selectProvider("Second")
        assertSame(second.parsedLines, controller.syncedLyrics.value)
        assertNull(controller.plainLyrics.value)
    }

    @Test fun studioOffsetsDoNotAlterPreparedPlaybackOrLaterProviderResults() {
        val controller = PlayerLyricsStateController("LyricsTest")
        controller.clearForSongChange(song(1))
        val callback = controller.createCallback(1, true, "Instrumental", false)
        val result = LyricsResult(providerName = "Timing").setSyncedLyrics("[00:01.00]A\n[00:02.00]B")
        callback.onLyricsFound(result)
        val original = controller.syncedLyrics.value!!
        assertEquals(listOf(750L, 1750L), original.forLyricsStudio(250L).map { it.startTimeMs })
        assertEquals(listOf(1_000L, 2_000L), original.map { it.startTimeMs })
        assertSame(result.parsedLines, original)
        controller.clearForSongChange(song(2))
        callback.onLyricsFound(result)
        assertNull(controller.syncedLyrics.value)
    }

    private fun song(id: Long) = SongItem(id, "Title", "Artist", 10L, "/music/$id.mp3", 180_000L, 0L, "/music/$id.mp3")
}
