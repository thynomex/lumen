package com.lumen.audio.service.dsp

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName

@Keep
data class CustomEqPreset(
    @SerializedName("name") val name: String,
    @SerializedName("preampDb") val preampDb: Float,
    @SerializedName("bandGainsDb") val bandGainsDb: List<Float>,
    @SerializedName("mode") val mode: EqMode? = null,
    @SerializedName("quality") val quality: List<Float>? = null,
    @SerializedName("frequencies") val frequencies: List<Float>? = null,
    @SerializedName("filters") val filters: List<EqFilter>? = null
) {
    fun applyTo(config: DspConfig): DspConfig = config.copy(
        eqEnabled = true, preampDb = preampDb,
        bands = DspBands(bandGainsDb.toFloatArray(), quality.orEmpty().toFloatArray(), mode ?: EqMode.GRAPHIC_10,
            frequencies.orEmpty().toFloatArray(), filters.orEmpty())
    )

    fun matches(config: DspConfig): Boolean {
        val expected = applyTo(config)
        val bands = config.bands
        return config.eqEnabled && expected.preampDb == config.preampDb && expected.bands.mode == bands.mode &&
            (0 until bands.size).all {
                expected.bands.gainDb(it) == bands.gainDb(it) && expected.bands.q(it) == bands.q(it) &&
                    expected.bands.frequency(it) == bands.frequency(it) && expected.bands.filter(it) == bands.filter(it)
            }
    }

    companion object {
        fun from(name: String, config: DspConfig): CustomEqPreset {
            val bands = config.bands
            val parametric = bands.mode == EqMode.PARAMETRIC
            return CustomEqPreset(name, config.preampDb, List(bands.size, bands::gainDb), bands.mode,
                List(bands.size, bands::q), if (parametric) List(bands.size, bands::frequency) else null,
                if (parametric) List(bands.size, bands::filter) else null)
        }
    }
}

/** All instances share a lock so a read/modify/write cannot lose another screen's edit. */
class CustomEqPresetStore(private val preferences: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(DspPreferences.PREFS_NAME, Context.MODE_PRIVATE))
    private val gson = com.lumen.audio.util.SharedJson.gson

    fun list(): List<CustomEqPreset> = synchronized(lock) { read() }
    fun save(preset: CustomEqPreset): Boolean = synchronized(lock) {
        val safe = sanitize(preset) ?: return@synchronized false
        val presets = read().toMutableList()
        val index = presets.indexOfFirst { it.name == safe.name }
        if (index >= 0) presets[index] = safe else {
            if (presets.size >= MAX_PRESETS) return@synchronized false
            presets.add(safe)
        }
        persist(presets)
    }
    fun rename(oldName: String, newName: String): Boolean = synchronized(lock) {
        val name = cleanName(newName)
        val presets = read().toMutableList()
        val index = presets.indexOfFirst { it.name == cleanName(oldName) }
        if (index < 0 || name.isEmpty() || presets.any { it.name == name && it.name != presets[index].name }) return@synchronized false
        presets[index] = presets[index].copy(name = name)
        persist(presets)
    }
    fun delete(name: String): Boolean = synchronized(lock) {
        val presets = read().toMutableList()
        if (!presets.removeAll { it.name == cleanName(name) }) return@synchronized false
        persist(presets)
    }
    private fun persist(presets: List<CustomEqPreset>): Boolean =
        preferences.edit().putString(KEY, gson.toJson(presets)).commit()

    private fun read(): List<CustomEqPreset> = try {
        val json = preferences.getString(KEY, "[]") ?: "[]"
        if (json.length > 131072) emptyList() else {
            val root = com.google.gson.JsonParser.parseString(json)
            if (!root.isJsonArray) emptyList() else root.asJsonArray.take(MAX_PRESETS).mapNotNull { element ->
                try { sanitize(gson.fromJson(element, CustomEqPreset::class.java)) } catch (_: RuntimeException) { null }
            }.distinctBy { it.name }
        }
    } catch (_: RuntimeException) { emptyList() }

    private fun sanitize(preset: CustomEqPreset?): CustomEqPreset? {
        preset ?: return null
        // Gson can populate nulls despite Kotlin's non-null DTO declarations.
        val name = cleanName(preset.name ?: return null)
        val gains = preset.bandGainsDb ?: return null
        val count = (preset.mode ?: EqMode.GRAPHIC_10).count
        if (name.isEmpty() || gains.size != count || preset.quality?.size?.let { it != count } == true ||
            preset.frequencies?.size?.let { it != DspBands.COUNT } == true ||
            preset.filters?.let { it.size != DspBands.COUNT || it.any { filter -> filter == null } } == true) return null
        return preset.copy(name = name, preampDb = finiteRange(preset.preampDb, -12f, 12f, 0f),
            bandGainsDb = gains.map { finiteRange(it, -12f, 12f, 0f) },
            quality = preset.quality?.map { finiteRange(it, 0.1f, 10f, 0.707f) },
            frequencies = preset.frequencies?.mapIndexed { i, hz -> finiteRange(hz, 20f, 20000f, DspBands.FREQUENCIES_HZ[i]) })
    }
    private fun cleanName(name: String): String = name.filter { !it.isISOControl() }.trim().take(48)

    companion object {
        const val KEY = "eq_custom_presets"
        const val MAX_PRESETS = 32
        private val lock = Any()
    }
}
