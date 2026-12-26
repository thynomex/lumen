package com.lumen.audio.service.dsp

import kotlin.math.roundToInt

enum class ReverbSpace(val roomSize: Float, val damping: Float, val width: Float, val wet: Float) {
    OFF(0f, 0f, 0f, 0f), ROOM(0.58f, 0.45f, 0.65f, 0.18f),
    HALL(0.80f, 0.35f, 0.9f, 0.28f), PLATE(0.74f, 0.18f, 1f, 0.24f),
    SPRING(0.66f, 0.12f, 0.45f, 0.22f), STADIUM(0.89f, 0.5f, 1f, 0.32f)
}

data class ReverbParameters(val space: ReverbSpace = ReverbSpace.OFF, val wet: Float = 0.25f, val decay: Float = 0.5f) {
    val active: Boolean get() = space != ReverbSpace.OFF && wet > 0.001f
    internal fun sanitized() = copy(wet = finiteRange(wet, 0f, 0.75f, 0.25f), decay = finiteRange(decay, 0f, 1f, 0.5f))
}

/** Delay storage is allocated at stream configuration only. */
class MultiSpaceReverbStage {
    private var combs = emptyArray<FloatArray>()
    private var allpasses = emptyArray<FloatArray>()
    private val combIndex = IntArray(8)
    private val allpassIndex = IntArray(4)
    private val dampingState = FloatArray(8)
    private var enabled = false
    private var wet = 0f
    private var feedback = 0f
    private var damping = 0f
    private var feedbackInput = 0.18f
    private var dampingInput = 1f
    private var dryMix = 1f
    private var wetSame = 0f
    private var wetCross = 0f
    var left = 0f; private set
    var right = 0f; private set

    fun configure(sampleRate: Int) {
        require(sampleRate in PcmSampleCodec.MIN_RATE..PcmSampleCodec.MAX_RATE)
        val combLengths = intArrayOf(1116, 1188, 1277, 1356)
        val passLengths = intArrayOf(556, 441)
        combs = Array(8) { FloatArray(((combLengths[it / 2] + (it % 2) * 23) * sampleRate / 44100f).roundToInt().coerceAtLeast(1)) }
        allpasses = Array(4) { FloatArray(((passLengths[it / 2] + (it % 2) * 23) * sampleRate / 44100f).roundToInt().coerceAtLeast(1)) }
        reset()
    }
    fun reset() {
        for (line in combs) line.fill(0f)
        for (line in allpasses) line.fill(0f)
        combIndex.fill(0); allpassIndex.fill(0); dampingState.fill(0f)
        left = 0f; right = 0f
    }
    fun update(parameters: ReverbParameters) {
        enabled = parameters.active
        wet = parameters.wet
        feedback = (parameters.space.roomSize + (parameters.decay - 0.5f) * 0.16f).coerceIn(0f, 0.96f)
        damping = parameters.space.damping
        feedbackInput = 0.18f
        dampingInput = 1f - damping
        dryMix = 1f - wet
        wetSame = wet * (1f + parameters.space.width) * 0.5f
        wetCross = wet * (1f - parameters.space.width) * 0.5f
    }
    fun processSample(inputLeft: Float, inputRight: Float) {
        if (!enabled || combs.isEmpty()) { left = inputLeft; right = inputRight; return }
        var sumLeft = 0f
        var sumRight = 0f
        var i = 0
        while (i < 8) {
            val line = combs[i]
            val index = combIndex[i]
            val delayed = line[index]
            val filtered = DspMath.clean(delayed * dampingInput + dampingState[i] * damping)
            dampingState[i] = filtered
            line[index] = DspMath.clean((if (i and 1 == 0) inputLeft else inputRight) * feedbackInput + filtered * feedback)
            combIndex[i] = if (index + 1 == line.size) 0 else index + 1
            if (i and 1 == 0) sumLeft += delayed else sumRight += delayed
            i++
        }
        i = 0
        while (i < 4) {
            val line = allpasses[i]
            val index = allpassIndex[i]
            val value = if (i and 1 == 0) sumLeft else sumRight
            val delayed = line[index]
            line[index] = DspMath.clean(value + delayed * 0.5f)
            val result = DspMath.clean(delayed - value)
            if (i and 1 == 0) sumLeft = result else sumRight = result
            allpassIndex[i] = if (index + 1 == line.size) 0 else index + 1
            i++
        }
        left = DspMath.clean(inputLeft * dryMix + sumLeft * wetSame + sumRight * wetCross)
        right = DspMath.clean(inputRight * dryMix + sumRight * wetSame + sumLeft * wetCross)
    }
}
