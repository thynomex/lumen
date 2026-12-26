package com.lumen.audio.ui.theme

import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumSeedThemeTest {
    @Test fun grayscaleStaysNeutralInBothModesAndTextRemainsLegible() {
        for (dark in listOf(false, true)) {
            for (seed in listOf(0xff000000, 0xff808080, 0xffffffff)) {
                val scheme = expressiveSchemeFromSeed(seed.toInt(), dark)
                for (color in listOf(scheme.primary, scheme.background, scheme.surface)) {
                    val channels = listOf(color.red, color.green, color.blue)
                    assertTrue(channels.max() - channels.min() < 0.025f)
                }
                assertTrue(ColorUtils.calculateContrast(scheme.onSurface.toArgb(), scheme.surface.toArgb()) >= 4.5)
            }
        }
    }

    @Test fun albumAndThemeChangesRecomputeThePalette() {
        val warm = expressiveSchemeFromSeed(0xffbd3927.toInt(), false)
        val cool = expressiveSchemeFromSeed(0xff1257dc.toInt(), false)
        val night = expressiveSchemeFromSeed(0xff1257dc.toInt(), true)
        assertTrue(warm.primary.red > warm.primary.blue)
        assertTrue(cool.primary.blue > cool.primary.red)
        assertTrue(ColorUtils.calculateLuminance(night.surface.toArgb()) < ColorUtils.calculateLuminance(cool.surface.toArgb()))
    }
}
