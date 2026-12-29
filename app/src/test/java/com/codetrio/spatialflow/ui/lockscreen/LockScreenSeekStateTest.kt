package com.codetrio.spatialflow.ui.lockscreen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LockScreenSeekStateTest {

    private val duration = 200_000L

    @Test
    fun playbackProgressDoesNotMoveThumbWhileDragging() {
        val state = LockScreenSeekState()
        state.startDrag(0.25f)
        state.drag(0.6f)

        assertEquals(0.6f, state.displayFraction(positionMs = 10_000L, durationMs = duration, nowMs = 0L), 0.0001f)
        assertEquals(0.6f, state.displayFraction(positionMs = 11_000L, durationMs = duration, nowMs = 100L), 0.0001f)
    }

    @Test
    fun releasedThumbIgnoresStaleProgressUntilSeekLands() {
        val state = LockScreenSeekState()
        state.startDrag(0.5f)
        val target = state.endDrag(duration, nowMs = 1_000L)
        assertEquals(100_000L, target)

        // A progress sample from before the seek must not pull the thumb back.
        assertEquals(0.5f, state.displayFraction(positionMs = 12_000L, durationMs = duration, nowMs = 1_100L), 0.0001f)

        // Once playback reports the new position, the bar follows playback again.
        assertEquals(0.505f, state.displayFraction(positionMs = 101_000L, durationMs = duration, nowMs = 1_300L), 0.0001f)
        assertEquals(0.06f, state.displayFraction(positionMs = 12_000L, durationMs = duration, nowMs = 1_400L), 0.0001f)
    }

    @Test
    fun heldTargetExpiresWhenSeekNeverLands() {
        val state = LockScreenSeekState(settleTimeoutMs = 1_000L)
        state.startDrag(0.9f)
        state.endDrag(duration, nowMs = 0L)

        assertEquals(0.9f, state.displayFraction(positionMs = 1_000L, durationMs = duration, nowMs = 999L), 0.0001f)
        assertEquals(0.005f, state.displayFraction(positionMs = 1_000L, durationMs = duration, nowMs = 1_000L), 0.0001f)
    }

    @Test
    fun releaseWithUnknownDurationDoesNotSeek() {
        val state = LockScreenSeekState()
        state.startDrag(0.4f)
        assertNull(state.endDrag(durationMs = 0L, nowMs = 0L))
    }

    @Test
    fun formatsMinutesAndHours() {
        assertEquals("1:24", formatLockScreenTime(84_000L))
        assertEquals("0:00", formatLockScreenTime(-5L))
        assertEquals("1:02:03", formatLockScreenTime(3_723_000L))
    }
}
