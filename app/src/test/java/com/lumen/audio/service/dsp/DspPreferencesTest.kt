package com.lumen.audio.service.dsp

import android.content.SharedPreferences
import com.lumen.audio.ui.DebouncedPreferenceWrites
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

internal class MemoryPreferences {
    val values = mutableMapOf<String, Any?>()
    var writes = 0
    val api = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, arguments ->
        val key = arguments?.firstOrNull() as? String
        when (method.name) {
            "edit" -> editor()
            "getFloat" -> if (values.containsKey(key)) values[key] as Float else arguments!![1]
            "getBoolean" -> if (values.containsKey(key)) values[key] as Boolean else arguments!![1]
            "getString" -> if (values.containsKey(key)) values[key] as String else arguments!![1]
            "getAll" -> values.toMap()
            "contains" -> values.containsKey(key)
            else -> null
        }
    } as SharedPreferences

    private fun editor(): SharedPreferences.Editor {
        val pending = mutableMapOf<String, Any?>()
        lateinit var editor: SharedPreferences.Editor
        editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, arguments ->
            when (method.name) {
                "putFloat", "putBoolean", "putString" -> { pending[arguments!![0] as String] = arguments[1]; editor }
                "apply", "commit" -> { values.putAll(pending); writes++; if (method.name == "commit") true else null }
                else -> editor
            }
        } as SharedPreferences.Editor
        return editor
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DspPreferencesTest {
    @Test fun everySettingRoundTripsWithoutChangingExistingEffects() {
        val preferences = MemoryPreferences()
        preferences.values["bass_boost"] = 4f
        val expected = DspConfig(true, -4f, DspBands(FloatArray(10) { it - 5f }, FloatArray(10) { 1f + it / 5f }), BinauralParameters(true, 0.9f, 0.8f, false), Realtime8DParameters(true, 0.4f, 0.6f, 0.4f))
        DspPreferences.save(preferences.api, expected)
        assertEquals(expected, DspPreferences.load(preferences.api))
        assertEquals(4f, preferences.values["bass_boost"])
        assertEquals(1, preferences.writes)
    }

    @Test fun legacyBankSurvivesModeChangesAndCustomPresetsRestoreFilters() {
        val preferences = MemoryPreferences()
        preferences.values["float_dsp_gain_9"] = 3f
        val legacy = DspPreferences.load(preferences.api).bands
        assertEquals(EqMode.GRAPHIC_10, legacy.mode)
        val twenty = legacy.withMode(EqMode.GRAPHIC_20).withGain(19, -7f)
        assertEquals(3f, twenty.gainDb(9), 0f)
        val config = DspConfig(eqEnabled = true, bands = twenty,
            replayGain = ReplayGainSettings(ReplayGainMode.ALBUM, -2f, -3f, true))
        assertEquals((1 shl 19) or (1 shl 9), ParametricEqStage.activeMask(config))
        DspPreferences.save(preferences.api, config)
        assertEquals(config, DspPreferences.load(preferences.api))
        val parametric = config.copy(bands = twenty.withMode(EqMode.PARAMETRIC)
            .withFrequency(3, 630f).withQ(3, 1.2f).withFilter(3, EqFilter.HIGH_SHELF))
        assertEquals(1 shl 9, ParametricEqStage.activeMask(parametric))
        DspPreferences.save(preferences.api, parametric.copy(trackGainDb = -4f))
        assertEquals(parametric, DspPreferences.load(preferences.api))
        val store = CustomEqPresetStore(preferences.api)
        for (preset in listOf(config, parametric)) {
            assertTrue(store.save(CustomEqPreset.from("Test", preset)))
            val restored = store.list().single()
            assertTrue(restored.matches(preset))
            assertTrue(restored.matches(restored.applyTo(DspConfig())))
        }
    }

    @Test fun replayGainPrefersTheSelectedTagAndLimitsBoost() {
        val tags = ReplayGainTagReader.parseTagPairs(mapOf("REPLAYGAIN_TRACK_GAIN" to "-4.5 dB",
            "REPLAYGAIN_ALBUM_GAIN" to "+6.0 dB", "REPLAYGAIN_ALBUM_PEAK" to "1.0"))
        assertEquals(-4.5f, tags.resolveGainDb(ReplayGainMode.TRACK, 0f, 0f, true), 0f)
        assertEquals(0f, tags.resolveGainDb(ReplayGainMode.ALBUM, 0f, 0f, true), 0f)
        assertEquals(6f, tags.resolveGainDb(ReplayGainMode.ALBUM, 0f, 0f, false), 0f)
        assertEquals(-3f, ReplayGainTags().resolveGainDb(ReplayGainMode.TRACK, 5f, -3f, true), 0f)
        assertEquals(0f, tags.resolveGainDb(ReplayGainMode.OFF, 6f, 4f, false), 0f)
        assertTrue(DspConfig(trackGainDb = -4f).processingRequested)
        assertEquals(0.501f, ParametricEqStage.preamp(DspConfig(trackGainDb = -6f)), 0.001f)
    }

    @Test fun damagedOrOutOfRangePreferencesUseSafeDefaults() {
        val preferences = MemoryPreferences()
        preferences.values[DspPreferences.PREFIX + "eq"] = "true"
        preferences.values[DspPreferences.PREFIX + "gain_0"] = "wrong type"
        preferences.values[DspPreferences.PREFIX + "gain_1"] = Float.NaN
        preferences.values[DspPreferences.PREFIX + "preamp"] = 30f
        preferences.values[DspPreferences.PREFIX + "speed"] = Float.NEGATIVE_INFINITY
        val config = DspPreferences.load(preferences.api)
        assertFalse(config.eqEnabled)
        assertEquals(0f, config.bands.gainDb(0), 0f)
        assertEquals(0f, config.bands.gainDb(1), 0f)
        assertEquals(12f, config.preampDb, 0f)
        assertEquals(0.14f, config.realtime8D.speedHz, 0f)
        assertTrue(DspPreferences.isDspKey(null))
        assertFalse(DspPreferences.isDspKey("balance"))
    }

    @Test fun liveSnapshotsAreImmediateButDiskWritesAreDebouncedAndFlushOnDispose() = runTest {
        val preferences = MemoryPreferences()
        val processor = FloatDspChainProcessor()
        var latest = DspConfig()
        val writer = DebouncedPreferenceWrites(backgroundScope) { DspPreferences.save(preferences.api, latest) }
        repeat(60) { frame ->
            latest = latest.copy(eqEnabled = true, preampDb = frame / 10f)
            processor.setConfig(latest)
            assertEquals(latest, processor.config)
            writer.set("dsp", frame)
            advanceTimeBy(8)
        }
        assertEquals(0, preferences.writes)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(1, preferences.writes)
        assertEquals(latest, DspPreferences.load(preferences.api))
        latest = latest.copy(eqEnabled = false)
        writer.set("dsp", 1)
        writer.flush()
        assertEquals(2, preferences.writes)
        assertFalse(DspPreferences.load(preferences.api).eqEnabled)
    }
}
