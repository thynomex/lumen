package com.lumen.audio.service.dsp

import kotlin.math.abs

internal fun finiteRange(value: Float, minimum: Float, maximum: Float, fallback: Float): Float =
    if (value.isFinite()) value.coerceIn(minimum, maximum) else fallback

enum class EqMode(val label: String, val count: Int) {
    GRAPHIC_10("10 bands", 10), GRAPHIC_20("20 bands", 20), PARAMETRIC("Parametric", 10)
}

enum class EqFilter(val label: String) { LOW_SHELF("Low shelf"), PEAK("Peak"), HIGH_SHELF("High shelf") }
enum class ReplayGainMode(val label: String) { OFF("Off"), TRACK("Track"), ALBUM("Album") }

data class ReplayGainSettings(
    val mode: ReplayGainMode = ReplayGainMode.OFF,
    val preampDb: Float = 0f,
    val untaggedDb: Float = 0f,
    val preventClipping: Boolean = true
) {
    internal fun sanitized() = copy(
        preampDb = finiteRange(preampDb, -12f, 12f, 0f),
        untaggedDb = finiteRange(untaggedDb, -12f, 12f, 0f)
    )
}

/** The first ten slots retain the original Lumen frequency and preference assignments. */
class DspBands(
    gains: FloatArray = FloatArray(COUNT),
    quality: FloatArray = FloatArray(COUNT) { 0.707f },
    val mode: EqMode = EqMode.GRAPHIC_10,
    frequencies: FloatArray = FloatArray(0),
    filters: List<EqFilter> = emptyList()
) {
    private val gains = FloatArray(MAX_COUNT) { finiteRange(gains.getOrElse(it) { 0f }, -12f, 12f, 0f) }
    private val quality = FloatArray(MAX_COUNT) { finiteRange(quality.getOrElse(it) { 0.707f }, 0.1f, 10f, 0.707f) }
    private val frequencies = FloatArray(COUNT) {
        finiteRange(frequencies.getOrElse(it) { FREQUENCIES_HZ[it] }, 20f, 20000f, FREQUENCIES_HZ[it])
    }
    private val filters = List(COUNT) { filters.getOrElse(it) { defaultFilter(it) } }
    val size: Int get() = mode.count
    fun gainDb(index: Int): Float = gains[index]
    fun q(index: Int): Float = quality[index]
    fun frequency(index: Int): Float = when {
        index >= COUNT -> EXTRA_FREQUENCIES_HZ[index - COUNT]
        mode == EqMode.PARAMETRIC -> frequencies[index]
        else -> FREQUENCIES_HZ[index]
    }
    fun filter(index: Int): EqFilter = when (mode) {
        EqMode.PARAMETRIC -> filters[index]
        EqMode.GRAPHIC_10 -> defaultFilter(index)
        EqMode.GRAPHIC_20 -> when (index) {
            COUNT -> EqFilter.LOW_SHELF
            COUNT - 1 -> EqFilter.HIGH_SHELF
            else -> EqFilter.PEAK
        }
    }
    internal fun parametricFrequency(index: Int): Float = frequencies[index]
    internal fun parametricFilter(index: Int): EqFilter = filters[index]
    fun withMode(mode: EqMode) = DspBands(gains, quality, mode, frequencies, filters)
    fun withGain(index: Int, gainDb: Float) = DspBands(gains.copyOf().apply { this[index] = gainDb }, quality, mode, frequencies, filters)
    fun withQ(index: Int, q: Float) = DspBands(gains, quality.copyOf().apply { this[index] = q }, mode, frequencies, filters)
    fun withFrequency(index: Int, hz: Float) = DspBands(gains, quality, mode, frequencies.copyOf().apply { this[index] = hz }, filters)
    fun withFilter(index: Int, type: EqFilter) = DspBands(gains, quality, mode, frequencies, filters.toMutableList().apply { this[index] = type })
    internal fun hasGain(): Boolean = (0 until size).any { abs(gains[it]) > SILENCE_DB }
    override fun equals(other: Any?): Boolean = other is DspBands && mode == other.mode &&
        gains.contentEquals(other.gains) && quality.contentEquals(other.quality) &&
        frequencies.contentEquals(other.frequencies) && filters == other.filters
    override fun hashCode(): Int = 31 * (31 * (31 * gains.contentHashCode() + quality.contentHashCode()) +
        frequencies.contentHashCode()) + filters.hashCode() + mode.hashCode()

    companion object {
        const val COUNT = 10
        const val MAX_COUNT = 20
        const val SILENCE_DB = 0.05f
        val FREQUENCIES_HZ: List<Float> = java.util.Collections.unmodifiableList(listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f))
        private val EXTRA_FREQUENCIES_HZ = floatArrayOf(22f, 44f, 88f, 177f, 354f, 707f, 1414f, 2828f, 5657f, 11314f)
        fun defaultFilter(index: Int) = when (index) {
            0 -> EqFilter.LOW_SHELF
            COUNT - 1 -> EqFilter.HIGH_SHELF
            else -> EqFilter.PEAK
        }
    }
}

data class BinauralParameters(
    val enabled: Boolean = false,
    val strength: Float = 0.5f,
    val roomSize: Float = 0.3f,
    val crossfeedEnabled: Boolean = true
) {
    internal fun sanitized() = copy(strength = finiteRange(strength, 0f, 1f, 0.5f), roomSize = finiteRange(roomSize, 0f, 1f, 0.3f))
}

data class Realtime8DParameters(
    val enabled: Boolean = false,
    val speedHz: Float = 0.14f,
    val depth: Float = 0.75f,
    val reverbWet: Float = 0.15f
) {
    internal fun sanitized() = copy(
        speedHz = finiteRange(speedHz, 0.05f, 0.5f, 0.14f),
        depth = finiteRange(depth, 0f, 1f, 0.75f),
        reverbWet = finiteRange(reverbWet, 0f, 0.6f, 0.15f)
    )
}

data class DspConfig(
    val eqEnabled: Boolean = false,
    val preampDb: Float = 0f,
    val bands: DspBands = DspBands(),
    val binaural: BinauralParameters = BinauralParameters(),
    val realtime8D: Realtime8DParameters = Realtime8DParameters(),
    val reverb: ReverbParameters = ReverbParameters(),
    val replayGain: ReplayGainSettings = ReplayGainSettings(),
    // Set independently on each player. This must never be saved as an EQ preference.
    val trackGainDb: Float = 0f
) {
    val processingRequested: Boolean
        get() = (eqEnabled && (abs(preampDb) > DspBands.SILENCE_DB || bands.hasGain())) || binaural.enabled || realtime8D.enabled || reverb.active || abs(trackGainDb) > DspBands.SILENCE_DB

    fun sanitized(): DspConfig = copy(
        preampDb = finiteRange(preampDb, -12f, 12f, 0f),
        binaural = binaural.sanitized(),
        realtime8D = realtime8D.sanitized(),
        reverb = reverb.sanitized(),
        replayGain = replayGain.sanitized(),
        trackGainDb = finiteRange(trackGainDb, -18f, 18f, 0f)
    )
}

internal object DspMath {
    fun clean(value: Float): Float = if (!value.isFinite() || abs(value) < 1e-20f) 0f else value

    fun softClip(value: Float): Float {
        val bounded = if (value.isNaN()) 0f else value.coerceIn(-3f, 3f)
        val squared = bounded * bounded
        return (bounded * (27f + squared) / (27f + 9f * squared)).coerceIn(-1f, 1f)
    }
}
