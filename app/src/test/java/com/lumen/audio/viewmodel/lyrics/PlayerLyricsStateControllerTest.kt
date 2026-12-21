package com.lumen.audio.viewmodel.lyrics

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

    private fun song(id: Long) = SongItem(id, "Title", "Artist", 10L, "/music/$id.mp3", 180_000L, 0L, "/music/$id.mp3")
}
