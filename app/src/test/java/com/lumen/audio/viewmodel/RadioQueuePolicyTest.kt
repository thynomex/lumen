package com.lumen.audio.viewmodel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioQueuePolicyTest {
    @Test fun radioContinuationIsFetchedWithFiveOrFewerSongsRemaining() {
        assertFalse(shouldFetchAutoplayRadio(songsRemaining = 6, hasContinuation = true, autoplayEnabled = true))
        assertTrue(shouldFetchAutoplayRadio(songsRemaining = 5, hasContinuation = true, autoplayEnabled = true))
        assertTrue(shouldFetchAutoplayRadio(songsRemaining = 1, hasContinuation = true, autoplayEnabled = true))
    }

    @Test fun radioIsBootstrappedWithThreeOrFewerSongsRemaining() {
        assertFalse(shouldFetchAutoplayRadio(songsRemaining = 4, hasContinuation = false, autoplayEnabled = true))
        assertTrue(shouldFetchAutoplayRadio(songsRemaining = 3, hasContinuation = false, autoplayEnabled = true))
        assertTrue(shouldFetchAutoplayRadio(songsRemaining = 1, hasContinuation = false, autoplayEnabled = true))
    }

    @Test fun autoplayAndQueueCursorMustBeValid() {
        assertFalse(shouldFetchAutoplayRadio(songsRemaining = 1, hasContinuation = true, autoplayEnabled = false))
        assertFalse(shouldFetchAutoplayRadio(songsRemaining = 1, hasContinuation = false, autoplayEnabled = false))
        assertFalse(shouldFetchAutoplayRadio(songsRemaining = 0, hasContinuation = true, autoplayEnabled = true))
        assertFalse(shouldFetchAutoplayRadio(songsRemaining = -1, hasContinuation = false, autoplayEnabled = true))
    }
}
