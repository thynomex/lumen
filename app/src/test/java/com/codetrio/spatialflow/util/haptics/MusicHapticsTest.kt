package com.codetrio.spatialflow.util.haptics

import org.junit.Assert.assertTrue
import org.junit.Test

class MusicHapticsTest {
    @Test fun decodedFallbackResumesOnlyWhenPostEqTapStopsDelivering() {
        val source = HapticPlayout(31)
        assertTrue(source.acceptsDecoded(0))
        source.markTap(100)
        assertTrue(source.accepts(source, postEq = true, 100, 105))
        assertTrue(!source.accepts(source, postEq = false, 97, 105))
        assertTrue(!source.acceptsDecoded(250))
        assertTrue(source.acceptsDecoded(251))
        assertTrue(!source.accepts(source, postEq = true, 100, 251))
    }

    @Test fun seekSessionSwitchAndPauseDiscardPendingAudio() {
        val source = HapticPlayout(31)
        source.markTap(100)
        val seek = HapticPlayout(31)
        val handoff = HapticPlayout(32)
        val paused = HapticPlayout(null)
        for (next in listOf(seek, handoff, paused)) {
            assertTrue(!next.accepts(source, postEq = true, 100, 101))
            assertTrue(!next.accepts(source, postEq = false, 100, 101))
        }
        assertTrue(seek.acceptsDecoded(101))
        assertTrue(!paused.acceptsDecoded(101))
        assertTrue(!paused.accepts(paused, postEq = true, 100, 101))
    }
}
