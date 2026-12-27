package com.codetrio.spatialflow.util.haptics

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

internal data class HapticSettings(
    val enabled: Boolean = false,
    val strength: Float = 0.8f,
    val mode: String = "full",
    val punchBoost: Boolean = true,
    val pauseInBackground: Boolean = true,
    val batterySaver: Boolean = true,
) {
    fun allowsMusic(foreground: Boolean, interactive: Boolean, powerSave: Boolean): Boolean =
        enabled && strength > 0f && (!pauseInBackground || (foreground && interactive)) &&
            (!batterySaver || !powerSave)
}

/** A fresh token is issued on every discontinuity, including seeks within the same session. */
internal class HapticPlayout(val sessionId: Int?) {
    @Volatile private var latestTap = -1_000L

    fun markTap(nowMs: Long) { latestTap = nowMs }

    fun acceptsDecoded(nowMs: Long): Boolean = sessionId != null && nowMs - latestTap > 150L

    fun accepts(source: HapticPlayout, postEq: Boolean, atMs: Long, nowMs: Long): Boolean =
        source === this && sessionId != null && nowMs - atMs in 0L..100L &&
            (postEq || acceptsDecoded(nowMs))
}

internal enum class Pulse(val durationMs: Long) {
    KICK(42), SNARE(19), BASS(65), DETENT(9), FAVORITE(28), CONTROL(17);

    fun amplitude(strength: Float, punchBoost: Boolean, level: Float = 1f): Int {
        val scale = when (this) {
            KICK -> if (punchBoost) 1f else 0.76f
            SNARE -> 0.58f
            BASS -> 0.47f
            DETENT -> 0.34f
            FAVORITE -> 0.78f
            CONTROL -> 0.58f
        }
        return (255 * strength * level * scale).toInt().coerceIn(0, 255)
    }
}

/** Lumen's kick, snare and bass envelope adapted for mono samples. One worker owns this state. */
internal class MusicHaptics {
    private var rate = 0
    private var bassCoefficient = 0f
    private var midCoefficient = 0f
    private var low = 0f
    private var mid = 0f
    private var bassAverage = 0f
    private var midAverage = 0f
    private var lastPulseMs = -1_000L
    private var lastKickMs = -1_000L
    private var lastSnareMs = -1_000L
    var level = 0f
        private set

    fun reset() {
        low = 0f
        mid = 0f
        bassAverage = 0f
        midAverage = 0f
        lastPulseMs = -1_000L
        lastKickMs = -1_000L
        lastSnareMs = -1_000L
        level = 0f
    }

    fun analyze(
        samples: FloatArray,
        count: Int,
        sampleRate: Int,
        nowMs: Long,
        mode: String,
        speed: Float = 1f,
        bassGain: Float = 1f,
        midGain: Float = 1f,
    ): Pulse? {
        if (count !in 1..samples.size || sampleRate <= 0) return null
        if (rate != sampleRate) {
            rate = sampleRate
            bassCoefficient = (1 - exp(-2 * PI * 115 / rate)).toFloat()
            midCoefficient = (1 - exp(-2 * PI * 2_400 / rate)).toFloat()
            low = 0f
            mid = 0f
        }
        var bassPower = 0f
        var midPower = 0f
        for (i in 0 until count) {
            val sample = if (samples[i].isFinite()) samples[i].coerceIn(-1f, 1f) else 0f
            low += bassCoefficient * (sample - low)
            mid += midCoefficient * (sample - mid)
            bassPower += low * low
            val band = mid - low
            midPower += band * band
        }
        val bass = sqrt(bassPower / count) * bassGain
        val mids = sqrt(midPower / count) * midGain
        val kick = bass > max(0.045f, bassAverage * 1.65f) && bass > mids * 0.65f
        val snare = mids > max(0.065f, midAverage * 1.85f) && mids > bass * 1.35f
        val smoothing = (count * 6f / rate).coerceIn(0.04f, 0.5f)
        bassAverage += smoothing * (bass - bassAverage)
        midAverage += smoothing * (mids - midAverage)

        // A long bass note must leave space for a new onset. Never stack two effects.
        val gap = nowMs - lastPulseMs
        if (gap < 60L) return null
        val tempo = speed.coerceIn(0.5f, 2f)
        val pulse = when {
            mode != "subbass" && kick && nowMs - lastKickMs >= 200 / tempo -> {
                lastKickMs = nowMs
                level = (bass * 5f).coerceIn(0.45f, 1f)
                Pulse.KICK
            }
            mode != "subbass" && snare && nowMs - lastSnareMs >= 150 / tempo -> {
                lastSnareMs = nowMs
                level = (mids * 4f).coerceIn(0.35f, 1f)
                Pulse.SNARE
            }
            mode != "beats" && gap >= 100L && bass > 0.055f && bass > mids * 0.75f -> {
                level = (bass * 3f).coerceAtMost(1f)
                Pulse.BASS
            }
            else -> return null
        }
        lastPulseMs = nowMs
        return pulse
    }
}
