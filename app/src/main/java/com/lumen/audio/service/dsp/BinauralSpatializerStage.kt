package com.lumen.audio.service.dsp

import kotlin.math.PI
import kotlin.math.exp

internal class BinauralSpatializerStage {
    private var delayLeft = FloatArray(0)
    private var delayRight = FloatArray(0)
    private var mask = 0
    private var cursor = 0
    private var sampleRate = 48000
    private var smoothing = 0f
    private var shadowCoefficient = 0f
    private var shadowLeft = 0f
    private var shadowRight = 0f
    private var mix = 0f
    private var targetMix = 0f
    private var strength = 0f
    private var targetStrength = 0f
    private var room = 0f
    private var targetRoom = 0f
    private var crossfeed = 0f
    private var targetCrossfeed = 0f
    var left = 0f
        private set
    var right = 0f
        private set

    fun configure(rate: Int) {
        sampleRate = rate
        var capacity = 2
        while (capacity < rate * 0.00065 + 2) capacity = capacity shl 1
        delayLeft = FloatArray(capacity)
        delayRight = FloatArray(capacity)
        mask = capacity - 1
        smoothing = (1.0 - exp(-1.0 / (rate * 0.005))).toFloat()
        shadowCoefficient = (1.0 - exp(-2.0 * PI * 1200.0 / rate)).toFloat()
        reset()
    }

    fun reset() {
        delayLeft.fill(0f)
        delayRight.fill(0f)
        cursor = 0
        mix = 0f
        strength = 0f
        room = 0f
        crossfeed = 0f
        shadowLeft = 0f
        shadowRight = 0f
    }

    fun update(parameters: BinauralParameters) {
        targetMix = if (parameters.enabled) 1f else 0f
        targetStrength = parameters.strength
        targetRoom = parameters.roomSize
        targetCrossfeed = if (parameters.crossfeedEnabled) 1f else 0f
    }

    fun process(inputLeft: Float, inputRight: Float) {
        if (targetMix == 0f && mix < 1e-5f) {
            mix = 0f
            left = inputLeft
            right = inputRight
            return
        }
        mix += (targetMix - mix) * smoothing
        strength += (targetStrength - strength) * smoothing
        room += (targetRoom - room) * smoothing
        crossfeed += (targetCrossfeed - crossfeed) * smoothing
        delayLeft[cursor] = inputLeft
        delayRight[cursor] = inputRight
        val delay = sampleRate * (0.0003f + room * 0.00035f)
        val integral = delay.toInt()
        val fraction = delay - integral
        val near = (cursor - integral) and mask
        val far = (near - 1) and mask
        val delayedLeft = delayLeft[near] + (delayLeft[far] - delayLeft[near]) * fraction
        val delayedRight = delayRight[near] + (delayRight[far] - delayRight[near]) * fraction
        shadowLeft = DspMath.clean(shadowLeft + shadowCoefficient * (delayedLeft - shadowLeft))
        shadowRight = DspMath.clean(shadowRight + shadowCoefficient * (delayedRight - shadowRight))
        val amount = mix * strength
        val side = (inputLeft - inputRight) * 0.5f * amount * (0.12f + room * 0.18f)
        val feed = amount * crossfeed * 0.25f
        val inverseFeed = 1f / (1f + feed)
        left = (inputLeft + side + shadowRight * feed) * inverseFeed
        right = (inputRight - side + shadowLeft * feed) * inverseFeed
        cursor = (cursor + 1) and mask
    }
}
