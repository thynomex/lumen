package com.lumen.audio.service

import com.lumen.audio.model.SongItem
import org.junit.Assert.*
import org.junit.Test

class PlaybackSelectionTest {
    @Test fun externalSelectionOwnsItsMediaIdTitleAndArtistIncludingSameTrackRefreshes() {
        val state = PlaybackSelection()
        val external = SongItem(-42, "Title", " Credited Artist ", -1, "/track.flac", 4000, 10, "/track.flac")
        state.select(external)
        assertEquals("-42", state.mediaId)
        assertEquals("Title", state.title)
        assertEquals("Credited Artist", state.artist)
        state.select(external.copy(title = "Retagged title", artist = "Unknown artist"))
        assertEquals("-42", state.mediaId)
        assertEquals("Retagged title", state.title)
        assertEquals("Credited Artist", state.artist)
        state.select(external.copy(title = "Unknown Title", artist = ""))
        assertEquals("Retagged title", state.title)
        assertEquals("Credited Artist", state.artist)

        state.select(external.copy(id = -43, title = "Next", artist = "<unknown>"))
        assertEquals("-43", state.mediaId)
        assertEquals("Next", state.title)
        assertEquals("Unknown Artist", state.artist)
    }
}
