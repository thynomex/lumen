package com.lumen.audio.ui.player

import com.lumen.audio.ui.canvas.CanvasTransitionStyle.*
import org.junit.Assert.*
import org.junit.Test

class ArtworkMotionTest {
    @Test fun timingsFollowTheOriginalTracks() {
        assertEquals(620, ArtworkMotion.timing(CROSSFADE).durationMillis)
        assertEquals(620, ArtworkMotion.timing(PUSH).durationMillis)
        assertEquals(820, ArtworkMotion.timing(FLIP).durationMillis)
        assertEquals(980, ArtworkMotion.timing(SHUFFLE).durationMillis)
        assertTrue(ArtworkMotion.timing(FLIP).easing.transform(0.6f) > 1f)
    }

    @Test fun shuffleHoldsTheDeckUntilTheCoverHasLanded() {
        assertEquals(0f, ArtworkMotion.deckDepth(0f), 1e-6f)
        assertEquals(1f, ArtworkMotion.deckDepth(0.44f), 1e-6f)
        assertEquals(1f, ArtworkMotion.deckDepth(0.68f), 1e-6f)
        assertEquals(0f, ArtworkMotion.deckDepth(1f), 1e-6f)
        assertEquals(1f, ArtworkMotion.dealDistance(0.16f), 1e-6f)
        assertEquals(0f, ArtworkMotion.dealDistance(0.64f), 1e-6f)
        for (frame in 1..100) {
            assertTrue(ArtworkMotion.dealDistance(frame / 100f) <= ArtworkMotion.dealDistance((frame - 1) / 100f))
        }
    }

    @Test fun horizontalSwipeRequiresMoreThan48DpAndNeverWraps() {
        assertNull(ArtworkMotion.swipeTarget(1, 3, 48f))
        assertNull(ArtworkMotion.swipeTarget(1, 3, -48f))
        assertEquals(2, ArtworkMotion.swipeTarget(1, 3, -49f))
        assertEquals(0, ArtworkMotion.swipeTarget(1, 3, 49f))
        assertNull(ArtworkMotion.swipeTarget(0, 3, 80f))
        assertNull(ArtworkMotion.swipeTarget(2, 3, -80f))
        assertNull(ArtworkMotion.swipeTarget(-1, 0, 80f))
    }
}
