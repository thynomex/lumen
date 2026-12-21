package com.lumen.audio.service.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

internal class Realtime8DStage {
    private var earLeft = FloatArray(0)
    private var earRight = FloatArray(0)
    private var ambienceLeft = FloatArray(0)
    private var ambienceRight = FloatArray(0)
    private var earMask = 0
    private var ambienceMask = 0
    private var cursor = 0
    private var firstTap = 0
    private var secondTap = 0
    private var maxDelay = 0f
    private var smoothing = 0f
    private var shadowCoefficient = 0f
    private var shadowLeft = 0f
    private var shadowRight = 0f
    private var sine = 0.0
    private var cosine = 1.0
    private var stepSine = 0.0
    private var stepCosine = 1.0
    private var targetStepSine = 0.0
    private var targetStepCosine = 1.0
    private var mix = 0f
    private var targetMix = 0f
    private var depth = 0f
    private var targetDepth = 0f
    private var wet = 0f
    private var targetWet = 0f
    private var gainLeft = 1f
    private var gainRight = 1f
    private var gainLeftStep = 0f
    private var gainRightStep = 0f
    var left = 0f
        private set
    var right = 0f
        private set

    fun configure(rate: Int) {
        var earCapacity = 2
        while (earCapacity < rate * 0.00065 + 2) earCapacity = earCapacity shl 1
        var ambienceCapacity = 2
        while (ambienceCapacity < rate * 0.061 + 2) ambienceCapacity = ambienceCapacity shl 1
        earLeft = FloatArray(earCapacity)
        earRight = FloatArray(earCapacity)
        ambienceLeft = FloatArray(ambienceCapacity)
        ambienceRight = FloatArray(ambienceCapacity)
        earMask = earCapacity - 1
        ambienceMask = ambienceCapacity - 1
        firstTap = (rate * 0.037f).toInt()
        secondTap = (rate * 0.061f).toInt()
        maxDelay = rate * 0.00065f
        smoothing = (1.0 - exp(-1.0 / (rate * 0.005))).toFloat()
        shadowCoefficient = (1.0 - exp(-2.0 * PI * 1800.0 / rate)).toFloat()
        reset()
    }

    fun reset() {
        earLeft.fill(0f)
        earRight.fill(0f)
        ambienceLeft.fill(0f)
        ambienceRight.fill(0f)
        cursor = 0
        sine = 0.0
        cosine = 1.0
        mix = 0f
        depth = 0f
        wet = 0f
        shadowLeft = 0f
        shadowRight = 0f
        stepSine = 0.0
        stepCosine = 1.0
        gainLeft = 1f
        gainRight = 1f
        gainLeftStep = 0f
        gainRightStep = 0f
    }

    fun update(parameters: Realtime8DParameters, incrementSine: Double, incrementCosine: Double) {
        targetMix = if (parameters.enabled) 1f else 0f
        targetDepth = parameters.depth
        targetWet = parameters.reverbWet
        targetStepSine = incrementSine
        targetStepCosine = incrementCosine
    }

    fun process(inputLeft: Float, inputRight: Float) {
        if (targetMix == 0f && mix < 1e-5f) {
            mix = 0f
            left = inputLeft
            right = inputRight
            return
        }
        mix += (targetMix - mix) * smoothing
        depth += (targetDepth - depth) * smoothing
        wet += (targetWet - wet) * smoothing
        stepSine += (targetStepSine - stepSine) * smoothing
        stepCosine += (targetStepCosine - stepCosine) * smoothing
        val previousSine = sine
        sine = sine * stepCosine + cosine * stepSine
        cosine = cosine * stepCosine - previousSine * stepSine
        if (cursor and 1023 == 0) {
            val inverseLength = 1.0 / sqrt(sine * sine + cosine * cosine)
            sine *= inverseLength
            cosine *= inverseLength
        }
        val pan = (sine.toFloat() * depth).coerceIn(-1f, 1f)
        // Equal-power pan gains are recalculated once per 32-frame block and
        // interpolated between blocks to avoid two square roots per PCM frame.
        if (cursor and 31 == 0) {
            val targetGainLeft = sqrt(1f - pan)
            val targetGainRight = sqrt(1f + pan)
            gainLeftStep = (targetGainLeft - gainLeft) * INV_GAIN_BLOCK
            gainRightStep = (targetGainRight - gainRight) * INV_GAIN_BLOCK
        }
        gainLeft += gainLeftStep
        gainRight += gainRightStep
        val position = cursor and earMask
        earLeft[position] = inputLeft
        earRight[position] = inputRight
        val delay = abs(pan) * maxDelay
        val integral = delay.toInt()
        val fraction = delay - integral
        val near = (cursor - integral) and earMask
        val far = (near - 1) and earMask
        val delayedLeft = if (pan > 0f) earLeft[near] + (earLeft[far] - earLeft[near]) * fraction else inputLeft
        val delayedRight = if (pan < 0f) earRight[near] + (earRight[far] - earRight[near]) * fraction else inputRight
        shadowLeft = DspMath.clean(shadowLeft + shadowCoefficient * (delayedLeft - shadowLeft))
        shadowRight = DspMath.clean(shadowRight + shadowCoefficient * (delayedRight - shadowRight))
        val filteredLeft = delayedLeft + (shadowLeft - delayedLeft) * pan.coerceAtLeast(0f) * 0.45f
        val filteredRight = delayedRight + (shadowRight - delayedRight) * (-pan).coerceAtLeast(0f) * 0.45f
        val pannedLeft = filteredLeft * gainLeft
        val pannedRight = filteredRight * gainRight
        val tailLeft = ambienceLeft[(cursor - firstTap) and ambienceMask] * 0.65f + ambienceRight[(cursor - secondTap) and ambienceMask] * 0.35f
        val tailRight = ambienceRight[(cursor - firstTap) and ambienceMask] * 0.65f + ambienceLeft[(cursor - secondTap) and ambienceMask] * 0.35f
        ambienceLeft[cursor and ambienceMask] = DspMath.clean((pannedLeft * 0.3f + tailRight * 0.42f).coerceIn(-4f, 4f))
        ambienceRight[cursor and ambienceMask] = DspMath.clean((pannedRight * 0.3f + tailLeft * 0.42f).coerceIn(-4f, 4f))
        left = inputLeft + mix * (pannedLeft + wet * tailLeft - inputLeft)
        right = inputRight + mix * (pannedRight + wet * tailRight - inputRight)
        cursor++
    }

    companion object {
        private const val INV_GAIN_BLOCK = 1f / 32f

        fun incrementSine(parameters: Realtime8DParameters, rate: Int): Double = sin(2.0 * PI * parameters.speedHz / rate)
        fun incrementCosine(parameters: Realtime8DParameters, rate: Int): Double = cos(2.0 * PI * parameters.speedHz / rate)
    }
}
