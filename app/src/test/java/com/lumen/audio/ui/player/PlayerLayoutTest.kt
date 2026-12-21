package com.lumen.audio.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLayoutTest {
    @Test fun fullPlayerFadesAcrossLastEightyPercent() {
        assertEquals(0f, playerContentAlpha(0.2f), 0.0001f)
        assertEquals(0.5f, playerContentAlpha(0.6f), 0.0001f)
        assertEquals(1f, playerContentAlpha(1.1f), 0.0001f)
    }

    @Test fun portraitCentersArtworkAndClearsHeader() {
        val metrics = playerLayout(411.dp, 914.dp, 411, 48.dp, 24.dp, 1f)
        assertEquals(379.dp, metrics.artSize)
        assertEquals(137.5.dp, metrics.artTop)
        val compact = playerLayout(320.dp, 590.dp, 320, 28.dp, 24.dp, 1f)
        assertTrue(compact.artTop >= 108.dp)
        assertTrue(compact.artTop + compact.artSize <= 268.dp)
    }

    @Test fun landscapeCentersWithinSafeArea() {
        val metrics = playerLayout(914.dp, 411.dp, 411, 24.dp, 12.dp, 1f)
        assertEquals(351.dp, metrics.artSize)
        assertEquals(36.dp, metrics.artTop)
        assertTrue(metrics.twoPane)
    }

    @Test fun portraitWithThreeButtonNavigationAndLargerTextUsesAvailableArtworkSpace() {
        val metrics = playerLayout(411.dp, 869.dp, 411, 40.dp, 48.dp, 1.1f)
        assertTrue(metrics.artSize >= 365.dp)
        assertTrue(metrics.artTop >= 120.dp)
        assertTrue(metrics.artTop + metrics.artSize <= 869.dp - 48.dp - 333.dp)
        assertTrue(metrics.artSize * 0.85f > 411.dp * 0.75f)
    }
}
