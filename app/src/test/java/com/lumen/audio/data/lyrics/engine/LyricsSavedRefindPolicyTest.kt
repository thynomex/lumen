package com.lumen.audio.data.lyrics.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsSavedRefindPolicyTest {
    @Test
    fun ordinaryFetchKeepsSavedLyricsAsAnImmediateResult() {
        assertFalse(shouldSearchProvidersForSavedLyrics(refind = false, offlineOnly = false))
    }

    @Test
    fun explicitOnlineRefindSearchesProvidersAlongsideSavedLyrics() {
        assertTrue(shouldSearchProvidersForSavedLyrics(refind = true, offlineOnly = false))
    }

    @Test
    fun offlineOnlyRefindDoesNotSearchProviders() {
        assertFalse(shouldSearchProvidersForSavedLyrics(refind = true, offlineOnly = true))
    }
}
