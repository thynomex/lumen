package com.codetrio.spatialflow.ui.lockscreen

import androidx.compose.ui.graphics.Color
import com.codetrio.spatialflow.ui.player.ExtractedPaletteColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LockScreenPaletteTest {

    @Test
    fun defaultPaletteReproducesTheReferenceAccent() {
        val accent = LockScreenPalette.Default[LockScreenTone.AccentLight]
        // Reference lavender #B7BBFF, allowing for rounding in the OKLCH round trip.
        assertColorNear(Color(0xFFB7BBFF), accent, tolerance = 3)
    }

    @Test
    fun colorlessArtworkKeepsTheReferenceHue() {
        val gray = Color(0xFF808080)
        val palette = lockScreenPaletteFrom(swatches(gray, gray, Color(0xFF303030), Color(0xFF505050)))
        val hue = palette[LockScreenTone.AccentLight].toOklch().hue
        assertTrue("hue $hue", abs(shortestHueDelta(LockScreenPalette.DEFAULT_HUE + 1f, hue)) < 4f)
    }

    @Test
    fun vividArtworkMovesAccentsToItsHueWithoutChangingLightness() {
        val red = Color(0xFFD02020)
        val palette = lockScreenPaletteFrom(swatches(red, Color(0xFFF08080), Color(0xFF601010), Color(0xFF902020)))
        val redHue = red.toOklch().hue
        val accent = palette[LockScreenTone.AccentLight].toOklch()
        assertTrue("hue ${accent.hue} vs $redHue", abs(shortestHueDelta(redHue + 1f, accent.hue)) < 4f)
        assertEquals(LockScreenTone.AccentLight.lightness, accent.lightness, 0.01f)
        val glyph = palette[LockScreenTone.ButtonGlyph].toOklch()
        assertEquals(LockScreenTone.ButtonGlyph.lightness, glyph.lightness, 0.01f)
    }

    private fun swatches(vibrant: Color, lightVibrant: Color, darkVibrant: Color, dominant: Color) =
        ExtractedPaletteColors(
            dominant = dominant,
            vibrant = vibrant,
            darkMuted = darkVibrant,
            lightVibrant = lightVibrant,
            accent = vibrant,
            darkVibrant = darkVibrant,
        )

    private fun assertColorNear(expected: Color, actual: Color, tolerance: Int) {
        val channels = listOf(
            expected.red to actual.red,
            expected.green to actual.green,
            expected.blue to actual.blue,
        )
        channels.forEach { (e, a) ->
            assertTrue("expected $expected but was $actual", abs(e * 255f - a * 255f) <= tolerance)
        }
    }
}
