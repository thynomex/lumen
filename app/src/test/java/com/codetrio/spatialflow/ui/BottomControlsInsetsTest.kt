package com.codetrio.spatialflow.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BottomControlsInsetsTest {
    @Test
    fun visibleAppBarAlreadyIncludesSystemBar() {
        assertEquals(128f, bottomNavigationClearancePx(48, 128f, 0f), 0f)
    }

    @Test
    fun slidingAppBarKeepsSystemBarClear() {
        assertEquals(68f, bottomNavigationClearancePx(48, 128f, 60f), 0f)
        assertEquals(48f, bottomNavigationClearancePx(48, 128f, 100f), 0f)
        assertEquals(48f, bottomNavigationClearancePx(48, 128f, 128f), 0f)
    }

    @Test
    fun routeWithoutAppBarStillReservesSystemNavigation() {
        assertEquals(24f, bottomNavigationClearancePx(24, 0f, 0f), 0f)
        assertEquals(0f, bottomNavigationClearancePx(0, 0f, 0f), 0f)
    }
}
