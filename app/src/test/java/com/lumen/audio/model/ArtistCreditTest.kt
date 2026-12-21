package com.lumen.audio.model

import org.junit.Assert.*
import org.junit.Test

class ArtistCreditTest {
    @Test fun unresolvedCreditsHaveOneDisplayAndCannotStartAnArtistSearch() {
        for (legacy in listOf(null, "", "  ", "<UNKNOWN> ", " Unknown ", "\tUnKnOwN ArTiSt\n", "<Unknown Artist>", "n/A", "External Source", "null")) {
            assertNull(ArtistCredit.known(legacy))
            assertEquals("Unknown Artist", ArtistCredit.display(legacy))
            assertFalse(ArtistCredit.canNavigate(" ", legacy))
        }
        assertTrue(ArtistCredit.canNavigate("UC123", null))
        assertTrue(ArtistCredit.canNavigate(null, " Unknown Mortal Orchestra "))
        assertEquals("Various Artists", ArtistCredit.display(" Various Artists "))
    }

    @Test fun legacyLocalPlaylistRowsRecoverTheirArtistAndMediaStoreGeneratedTitleTogether() {
        val song = SongItem(17, "Band - Song", " Unknown Artist ", 1, "/Music/Band - Song.aiff", 8000, 5)
        assertEquals("Band", song.artist)
        assertEquals("Song", song.title)
        assertEquals("Band", song.toPlaylistSongEntity(1).toSongItem().artist)
    }

    @Test fun onlineUrlsNeverBecomeTrackCreditsAndPlaylistsStoreMissingAsEmpty() {
        val song = SongItem.createOnlineSong("video", null, " unknown Artist ",
            "https://cdn.example/Not an Artist - Not a Title.opus", 1L, null)
        assertEquals("Unknown Title", song.title)
        assertEquals("", song.artist)
        val row = song.toPlaylistSongEntity(42, 3)
        assertEquals("video", row.songId)
        assertEquals("", row.artist)
        assertEquals(3, row.position)
        assertEquals("", row.copy(artist = " <UNKNOWN> ").toSongItem().artist)
        assertEquals("Band", row.copy(artist = " Band ").toSongItem().artist)
    }
}
