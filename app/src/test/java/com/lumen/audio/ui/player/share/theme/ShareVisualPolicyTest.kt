package com.lumen.audio.ui.player.share.theme

import com.lumen.audio.ui.player.canvas.CanvasArtwork
import java.util.Calendar
import java.util.GregorianCalendar
import org.junit.Assert.*
import org.junit.Test

class ShareVisualPolicyTest {
    @Test fun unavailableCanvasRetriesOnlyADistinctAlternativeThenUsesFluid() {
        val artwork = CanvasArtwork(animatedVertical = " ", videoUrlVertical = "primary", videoUrl = "alternate")
        val (primary, other) = ShareVideoBackgroundPolicy.resolveCanvasUrls(artwork)
        assertEquals("primary", primary)
        assertEquals("alternate", ShareVideoBackgroundPolicy.nextCanvasUrl(primary!!, other))
        assertNull(ShareVideoBackgroundPolicy.nextCanvasUrl(other!!, other))
        assertEquals(ShareBackdropSource.FLUID,
            ShareVideoBackgroundPolicy.resolveShareBackdropSource(true, false, ShareBackdropSource.CANVAS))
        assertEquals(ShareBackdropSource.FLUID,
            ShareVideoBackgroundPolicy.resolveShareBackdropSource(true, true, ShareBackdropSource.FLUID))
        assertTrue(ShareVideoBackgroundPolicy.isHlsCanvasUrl("https://example.org/file.M3U8?v=1"))
    }

    @Test fun blurHasFourLevelsAndThreeOptionalDeepPasses() {
        val policy = ShareVideoBackgroundPolicy
        assertFalse(policy.kawaseBlurParamsForStrength(0f).enabled)
        assertFalse(policy.kawaseBlurParamsForStrength(0.1f).useLevel3)
        assertTrue(policy.kawaseBlurParamsForStrength(0.12f).useLevel3)
        assertFalse(policy.kawaseBlurParamsForStrength(0.28f).useLevel4)
        val deep = policy.kawaseBlurParamsForStrength(1f)
        assertTrue(deep.useLevel3 && deep.useLevel4)
        assertTrue(listOf(deep.offset1, deep.offset2, deep.offset3, deep.extraBounce1Offset,
            deep.extraBounce2Offset, deep.extraBounce3Offset).all { it > 0f && it <= 2f })
    }

    @Test fun seasonalWindowIncludesDecemberFirstThroughJanuarySixth() {
        fun available(year: Int, month: Int, day: Int) = ShareSeasonalTheme.availableThemes(
            GregorianCalendar(year, month, day)).map { it.id }
        assertTrue(available(2026, Calendar.NOVEMBER, 30).isEmpty())
        assertEquals(listOf("christmas"), available(2026, Calendar.DECEMBER, 1))
        assertEquals(listOf("christmas"), available(2027, Calendar.JANUARY, 6))
        assertTrue(available(2027, Calendar.JANUARY, 7).isEmpty())
        assertEquals(0f, ShareSeasonalTheme.greetingFadeAlpha(4_000L, 5_000L, 2.8f, ""), 0f)
        assertEquals(1f, ShareSeasonalTheme.greetingFadeAlpha(5_000L, 5_000L, 2.8f, "hello"), 0f)
    }
}
