package com.lumen.audio.service.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FiveBandPresetTest {
    @Test fun readsLegacyPresetsAndRejectsMalformedEntries() {
        val presets = FiveBandPreset.decode("Bad|NaN,2,3,4,5;;Nice|1,2,3,4,5;;Other|80,1,1,1,1;;Short|1,2")
        assertEquals(listOf(FiveBandPreset("Nice", listOf(1f, 2f, 3f, 4f, 5f))), presets)
        assertEquals(presets, FiveBandPreset.decode(FiveBandPreset.encode(presets)))
        assertFalse(FiveBandPreset.validName("Track|one"))
        assertFalse(FiveBandPreset.validName("treble boost"))
    }

    @Test fun trebleBoostMatchesTheFiveBandCurve() {
        assertEquals(listOf(-4f, -2f, 0f, 4f, 6f), FiveBandPreset.builtIns.single { it.name == "Treble Boost" }.gains)
    }
}
