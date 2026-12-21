package com.lumen.audio.viewmodel

import org.junit.Assert.*
import org.junit.Test

class ListeningHistoryAccumulatorTest {
    @Test fun aThreeAndAHalfMinuteTrackRequiresSevenWritesInsteadOf209() {
        val history = ListeningHistoryAccumulator()
        history.setPlaying(true, 0L)
        val writes = mutableListOf<Long>()
        for (second in 1..210) {
            history.pendingDuration(second * 1000L)?.let { writes += it; history.markPersisted(it) }
        }
        assertEquals((1L..7L).map { it * 30_000L }, writes)
        history.setPlaying(false, 210_000L)
        assertNull(history.pendingDuration(210_000L, force = true))
    }

    @Test fun pauseFlushesTheRemainderAndDoesNotCountPausedTime() {
        val history = ListeningHistoryAccumulator()
        history.setPlaying(true, 1000L)
        history.setPlaying(false, 6500L)
        assertEquals(5500L, history.pendingDuration(6500L, force = true))
        history.markPersisted(5500L)
        assertNull(history.pendingDuration(500_000L, force = true))
        history.setPlaying(true, 500_000L)
        history.setPlaying(false, 502_500L)
        assertEquals(8000L, history.pendingDuration(600_000L, force = true))
    }

    @Test fun pausingHistoryMidTrackExcludesTheEntirePausedInterval() {
        val history = ListeningHistoryAccumulator()
        history.setPlaying(true, 10_000L)
        history.setPlaying(false, 25_000L) // History preference was enabled.
        history.setPlaying(false, 125_000L) // Still paused.
        history.setPlaying(true, 125_000L) // Preference was disabled again.
        history.setPlaying(false, 140_000L)

        assertEquals(30_000L, history.pendingDuration(140_000L, force = true))
    }

    @Test fun songChangeFlushesShortPlaysButNotAccidentalTaps() {
        val history = ListeningHistoryAccumulator()
        history.setPlaying(true, 0L)
        history.setPlaying(false, 1999L)
        assertNull(history.pendingDuration(1999L, force = true))
        history.setPlaying(true, 3000L)
        history.setPlaying(false, 3001L)
        assertEquals(2000L, history.pendingDuration(3001L, force = true))
    }

    @Test fun bufferingAndPlaybackPositionSeeksDoNotAddListeningTime() {
        val history = ListeningHistoryAccumulator()
        assertNull(history.pendingDuration(1_000_000L))
        history.setPlaying(true, 1_000_000L)
        history.setPlaying(false, 1_003_000L)
        history.setPlaying(false, 2_000_000L)
        assertEquals(3000L, history.pendingDuration(2_000_000L, force = true))
    }

    @Test fun repeatedPlayingCallbacksDoNotDoubleCount() {
        val history = ListeningHistoryAccumulator()
        history.setPlaying(true, 0L)
        history.setPlaying(true, 1000L)
        history.setPlaying(true, 2000L)
        assertEquals(3000L, history.pendingDuration(3000L, force = true))
    }
}
