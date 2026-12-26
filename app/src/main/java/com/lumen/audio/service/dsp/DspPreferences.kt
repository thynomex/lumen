package com.lumen.audio.service.dsp

import android.content.SharedPreferences

object DspPreferences {
    const val PREFS_NAME = "AppSettings"
    const val PREFIX = "float_dsp_"

    fun isDspKey(key: String?): Boolean = key == null || key.startsWith(PREFIX)

    fun load(preferences: SharedPreferences): DspConfig {
        val gains = FloatArray(DspBands.MAX_COUNT) { preferences.safeFloat("gain_$it", 0f) }
        val quality = FloatArray(DspBands.MAX_COUNT) { preferences.safeFloat("q_$it", 0.707f) }
        return DspConfig(
            eqEnabled = preferences.safeBoolean("eq", false),
            preampDb = preferences.safeFloat("preamp", 0f),
            bands = DspBands(
                gains, quality, preferences.safeEnum("eq_mode", EqMode.GRAPHIC_10),
                FloatArray(DspBands.COUNT) { preferences.safeFloat("hz_$it", DspBands.FREQUENCIES_HZ[it]) },
                List(DspBands.COUNT) { preferences.safeEnum("filter_$it", DspBands.defaultFilter(it)) }
            ),
            replayGain = ReplayGainSettings(
                preferences.safeEnum("replay_mode", ReplayGainMode.OFF),
                preferences.safeFloat("replay_preamp", 0f), preferences.safeFloat("replay_untagged", 0f),
                preferences.safeBoolean("replay_clip", true)
            ),
            binaural = BinauralParameters(
                preferences.safeBoolean("binaural", false), preferences.safeFloat("strength", 0.5f),
                preferences.safeFloat("room", 0.3f), preferences.safeBoolean("crossfeed", true)
            ),
            realtime8D = Realtime8DParameters(
                preferences.safeBoolean("orbit", false), preferences.safeFloat("speed", 0.14f),
                preferences.safeFloat("depth", 0.75f), preferences.safeFloat("wet", 0.15f)
            ),
            reverb = ReverbParameters(
                try { ReverbSpace.valueOf(preferences.getString(PREFIX + "reverb_space", "OFF") ?: "OFF") } catch (_: IllegalArgumentException) { ReverbSpace.OFF } catch (_: ClassCastException) { ReverbSpace.OFF },
                preferences.safeFloat("reverb_wet", 0.25f), preferences.safeFloat("reverb_decay", 0.5f)
            )
        ).sanitized()
    }

    fun save(preferences: SharedPreferences, config: DspConfig) {
        val safe = config.sanitized()
        val editor = preferences.edit()
            .putString(PREFIX + "reverb_space", safe.reverb.space.name)
            .putFloat(PREFIX + "reverb_wet", safe.reverb.wet).putFloat(PREFIX + "reverb_decay", safe.reverb.decay)
            .putBoolean(PREFIX + "eq", safe.eqEnabled).putFloat(PREFIX + "preamp", safe.preampDb)
            .putBoolean(PREFIX + "binaural", safe.binaural.enabled).putFloat(PREFIX + "strength", safe.binaural.strength)
            .putFloat(PREFIX + "room", safe.binaural.roomSize).putBoolean(PREFIX + "crossfeed", safe.binaural.crossfeedEnabled)
            .putBoolean(PREFIX + "orbit", safe.realtime8D.enabled).putFloat(PREFIX + "speed", safe.realtime8D.speedHz)
            .putFloat(PREFIX + "depth", safe.realtime8D.depth).putFloat(PREFIX + "wet", safe.realtime8D.reverbWet)
        editor.putString(PREFIX + "eq_mode", safe.bands.mode.name)
            .putString(PREFIX + "replay_mode", safe.replayGain.mode.name)
            .putFloat(PREFIX + "replay_preamp", safe.replayGain.preampDb)
            .putFloat(PREFIX + "replay_untagged", safe.replayGain.untaggedDb)
            .putBoolean(PREFIX + "replay_clip", safe.replayGain.preventClipping)
        for (band in 0 until DspBands.COUNT) {
            editor.putFloat(PREFIX + "hz_$band", safe.bands.parametricFrequency(band))
            editor.putString(PREFIX + "filter_$band", safe.bands.parametricFilter(band).name)
        }
        for (band in 0 until DspBands.MAX_COUNT) {
            editor.putFloat(PREFIX + "gain_$band", safe.bands.gainDb(band))
            editor.putFloat(PREFIX + "q_$band", safe.bands.q(band))
        }
        editor.apply()
    }

    private inline fun <reified T : Enum<T>> SharedPreferences.safeEnum(key: String, fallback: T): T =
        try { getString(PREFIX + key, null)?.let { enumValueOf<T>(it) } ?: fallback }
        catch (_: ClassCastException) { fallback }
        catch (_: IllegalArgumentException) { fallback }

    private fun SharedPreferences.safeFloat(key: String, fallback: Float): Float =
        try { getFloat(PREFIX + key, fallback) } catch (_: ClassCastException) { fallback }

    private fun SharedPreferences.safeBoolean(key: String, fallback: Boolean): Boolean =
        try { getBoolean(PREFIX + key, fallback) } catch (_: ClassCastException) { fallback }
}
