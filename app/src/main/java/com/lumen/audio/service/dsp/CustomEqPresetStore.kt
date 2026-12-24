package com.lumen.audio.service.dsp

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName

@Keep
data class CustomEqPreset(
    @SerializedName("name") val name: String,
    @SerializedName("preampDb") val preampDb: Float,
    @SerializedName("bandGainsDb") val bandGainsDb: List<Float>
)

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
        if (name.isEmpty() || gains.size != DspBands.COUNT) return null
        return CustomEqPreset(name, finiteRange(preset.preampDb, -12f, 12f, 0f),
            gains.map { finiteRange(it, -12f, 12f, 0f) })
    }
    private fun cleanName(name: String): String = name.filter { !it.isISOControl() }.trim().take(48)

    companion object {
        const val KEY = "eq_custom_presets"
        const val MAX_PRESETS = 32
        private val lock = Any()
    }
}
