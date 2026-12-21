package com.lumen.audio.ui.components

import androidx.compose.ui.unit.dp
import com.lumen.audio.ui.theme.GlassQuality
import com.lumen.audio.ui.theme.GlassStyle
import com.lumen.audio.ui.theme.GlassTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassChromePolicyTest {
    @Test fun api25Through30NeverRequestRenderEffect() {
        for (apiLevel in 25..30) {
            for (quality in GlassQuality.entries) {
                assertFalse(shouldBlurGlassBackdrop(apiLevel, quality, true))
                assertFalse(shouldBlurGlassBackdrop(apiLevel, quality, false))
            }
        }
    }

    @Test fun api31AndLaterOnlyBlurVisibleLiquidGlass() {
        for (apiLevel in listOf(31, 32, 33, 34, 35, 36, 37, Int.MAX_VALUE)) {
            for (quality in GlassQuality.entries) {
                assertEquals(quality == GlassQuality.LiquidGlass, shouldBlurGlassBackdrop(apiLevel, quality, true))
                assertFalse(shouldBlurGlassBackdrop(apiLevel, quality, false))
            }
        }
    }

    @Test fun invalidApiCannotRequestBlur() {
        assertFalse(shouldBlurGlassBackdrop(-1, GlassQuality.LiquidGlass, true))
    }

    @Test fun motionPreferenceAlwaysWins() {
        for (scale in listOf(0f, 0.5f, 1f, 10f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0f, resolveMotionScale(scale, true), 0f)
        }
    }

    @Test fun disabledSystemAnimationsSnap() {
        assertEquals(0f, resolveMotionScale(0f, false), 0f)
        assertEquals(0f, resolveMotionScale(-0f, false), 0f)
    }

    @Test fun validSystemScalesRemainUnchanged() {
        for (scale in listOf(0.01f, 0.5f, 1f, 2f, 10f)) {
            assertEquals(scale, resolveMotionScale(scale, false), 0f)
        }
    }

    @Test fun invalidSystemScalesFallBackToNormalMotion() {
        for (scale in listOf(-1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(1f, resolveMotionScale(scale, false), 0f)
        }
    }

    @Test fun motionSpringsAreReusableAndEffectsDoNotOvershoot() {
        assertTrue(ExpressiveFastSpatial.stiffness > ExpressiveDefaultSpatial.stiffness)
        assertTrue(ExpressiveDefaultSpatial.stiffness > ExpressiveSlowSpatial.stiffness)
        assertEquals(1f, ExpressiveFastEffects.dampingRatio, 0f)
        assertEquals(1f, ExpressiveDefaultEffects.dampingRatio, 0f)
        assertEquals(0, ExpressiveSnap.delay)
    }

    @Test fun offUsesOpaqueTintInBothThemes() {
        assertEquals(1f, GlassTokens.Chrome.surfaceColor(GlassQuality.Off, true).alpha, 0f)
        assertEquals(1f, GlassTokens.Chrome.surfaceColor(GlassQuality.Off, false).alpha, 0f)
    }

    @Test fun glassTranslucencyIsOrderedAndCalibratedInBothThemes() {
        for (isDark in listOf(true, false)) {
            val balanced = GlassTokens.Chrome.surfaceColor(GlassQuality.Balanced, isDark).alpha
            val liquid = GlassTokens.Chrome.surfaceColor(GlassQuality.LiquidGlass, isDark).alpha
            assertTrue(liquid in 0.65f..0.85f)
            assertTrue(balanced > liquid)
            assertTrue(balanced < 1f)
        }
        assertEquals(1.dp, GlassTokens.Chrome.borderWidth)
        assertEquals(24.dp, GlassTokens.CardRadius)
    }

    @Test fun lowCustomAlphaDoesNotGoNegative() {
        val style = GlassStyle(darkSurfaceAlpha = 0f, lightSurfaceAlpha = 0f)
        assertEquals(0f, style.surfaceColor(GlassQuality.LiquidGlass, true).alpha, 0f)
        assertEquals(0f, style.surfaceColor(GlassQuality.LiquidGlass, false).alpha, 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidAlphaIsRejected() { GlassStyle(darkSurfaceAlpha = Float.NaN) }

    @Test(expected = IllegalArgumentException::class)
    fun invalidBorderWidthIsRejected() { GlassStyle(borderWidth = (-1).dp) }

    @Test fun navigationDefaultsToFloatingWithGlassAndDockedWithoutIt() {
        for (style in listOf(null, "", "unknown")) {
            assertTrue(GlassNavigationDefaults.isFloating(style, "balanced"))
            assertTrue(GlassNavigationDefaults.isFloating(style, "liquid"))
            assertFalse(GlassNavigationDefaults.isFloating(style, "off"))
        }
    }

    @Test fun explicitNavigationStyleOverridesTheGlassDefault() {
        for (quality in listOf(null, "off", "balanced", "liquid")) {
            assertTrue(GlassNavigationDefaults.isFloating("floating", quality))
            assertFalse(GlassNavigationDefaults.isFloating("docked", quality))
        }
    }

    @Test fun navTranslationMatchesMainActivityExpansionContract() {
        assertEquals(0f, resolveGlassNavTranslation(0f, 0f, 104f), 0f)
        assertEquals(52f, resolveGlassNavTranslation(0f, 0.5f, 104f), 0f)
        assertEquals(72f, resolveGlassNavTranslation(20f, 0.5f, 104f), 0f)
        assertEquals(104f, resolveGlassNavTranslation(20f, 1f, 104f), 0f)
        assertEquals(104f, resolveGlassNavTranslation(104f, 0f, 104f), 0f)
    }

    @Test fun overshootAndMalformedNavValuesAreClamped() {
        assertEquals(0f, resolveGlassNavTranslation(-10f, -0.2f, 100f), 0f)
        assertEquals(100f, resolveGlassNavTranslation(200f, 1.2f, 100f), 0f)
        assertEquals(0f, resolveGlassNavTranslation(Float.NaN, Float.NaN, 100f), 0f)
        assertEquals(0f, resolveGlassNavTranslation(10f, 0.5f, Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, resolveGlassNavTranslation(10f, 0.5f, 0f), 0f)
    }

    @Test fun explicitSlideDistancePreservesExistingMainActivityTargets() {
        val distance = resolveGlassNavSlideDistance(104f, 120f)
        assertEquals(104f, distance, 0f)
        assertEquals(distance, resolveGlassNavTranslation(104f, 0f, distance), 0f)
        assertEquals(52f, resolveGlassNavTranslation(0f, 0.5f, distance), 0f)
    }

    @Test fun missingOrInvalidSlideDistanceUsesMeasuredChrome() {
        for (requested in listOf(null, 0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(120f, resolveGlassNavSlideDistance(requested, 120f), 0f)
        }
        assertEquals(0f, resolveGlassNavSlideDistance(null, Float.NaN), 0f)
        assertEquals(104f, resolveGlassNavSlideDistance(104f, Float.NaN), 0f)
    }

    @Test fun railAndBottomNavShareMainActivityDestinations() {
        assertEquals(listOf("explore", "library", "effects", "settings"), GlassNavigationDefaults.destinations.map { it.route })
        assertEquals(listOf("Explore", "Library", "Effects", "Settings"), GlassNavigationDefaults.destinations.map { it.label })
        assertEquals(4, GlassNavigationDefaults.destinations.map { it.route }.distinct().size)
        assertTrue(GlassNavigationDefaults.destinations.all { it.iconResId != 0 })
    }
}
