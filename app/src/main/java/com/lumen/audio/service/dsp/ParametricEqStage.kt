package com.lumen.audio.service.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal class ParametricEqStage {
    private val filters = FloatArray(DspBands.MAX_COUNT * STRIDE)
    private val targets = FloatArray(DspBands.MAX_COUNT * COEFFICIENTS)
    private val increments = FloatArray(DspBands.MAX_COUNT * COEFFICIENTS)
    private var activeMask = 0
    private var targetMask = 0
    private var rampRemaining = 0
    private var rampFrames = 240
    private var preamp = 1f
    private var targetPreamp = 1f
    private var preampIncrement = 0f
    var left = 0f
        private set
    var right = 0f
        private set

    fun reset(sampleRate: Int) {
        filters.fill(0f)
        targets.fill(0f)
        increments.fill(0f)
        for (band in 0 until DspBands.MAX_COUNT) filters[band * STRIDE] = 1f
        rampFrames = (sampleRate / 200).coerceAtLeast(1)
        rampRemaining = 0
        activeMask = 0
        targetMask = 0
        preamp = 1f
        targetPreamp = 1f
    }

    fun update(coefficients: FloatArray, mask: Int, gain: Float) {
        targetMask = mask
        activeMask = activeMask or mask
        targetPreamp = gain
        preampIncrement = (gain - preamp) / rampFrames
        for (band in 0 until DspBands.MAX_COUNT) {
            val source = band * COEFFICIENTS
            val destination = band * STRIDE
            for (coefficient in 0 until COEFFICIENTS) {
                val target = coefficients[source + coefficient]
                targets[source + coefficient] = target
                increments[source + coefficient] = (target - filters[destination + coefficient]) / rampFrames
            }
        }
        rampRemaining = rampFrames
    }

    fun process(inputLeft: Float, inputRight: Float) {
        if (rampRemaining > 0) {
            preamp += preampIncrement
            for (band in 0 until DspBands.MAX_COUNT) {
                if (activeMask and (1 shl band) == 0) continue
                val destination = band * STRIDE
                val source = band * COEFFICIENTS
                for (coefficient in 0 until COEFFICIENTS) filters[destination + coefficient] += increments[source + coefficient]
            }
            if (--rampRemaining == 0) {
                preamp = targetPreamp
                activeMask = targetMask
                for (band in 0 until DspBands.MAX_COUNT) {
                    val destination = band * STRIDE
                    for (coefficient in 0 until COEFFICIENTS) filters[destination + coefficient] = targets[band * COEFFICIENTS + coefficient]
                    if (activeMask and (1 shl band) == 0) {
                        for (state in COEFFICIENTS until STRIDE) filters[destination + state] = 0f
                    }
                }
            }
        }
        var sampleLeft = inputLeft * preamp
        var sampleRight = inputRight * preamp
        var mask = activeMask
        while (mask != 0) {
            // Skip inactive bands in one bit operation rather than walking all slots
            // for every sample when a small subset of EQ filters is enabled.
            val band = Integer.numberOfTrailingZeros(mask)
            val offset = band * STRIDE
            val filteredLeft = filters[offset] * sampleLeft + filters[offset + 5]
            val filteredRight = filters[offset] * sampleRight + filters[offset + 7]
            filters[offset + 5] = DspMath.clean(filters[offset + 1] * sampleLeft - filters[offset + 3] * filteredLeft + filters[offset + 6])
            filters[offset + 6] = DspMath.clean(filters[offset + 2] * sampleLeft - filters[offset + 4] * filteredLeft)
            filters[offset + 7] = DspMath.clean(filters[offset + 1] * sampleRight - filters[offset + 3] * filteredRight + filters[offset + 8])
            filters[offset + 8] = DspMath.clean(filters[offset + 2] * sampleRight - filters[offset + 4] * filteredRight)
            sampleLeft = DspMath.clean(filteredLeft)
            sampleRight = DspMath.clean(filteredRight)
            mask = mask and (mask - 1)
        }
        left = sampleLeft
        right = sampleRight
    }

    companion object {
        private const val STRIDE = 9
        private const val COEFFICIENTS = 5

        fun activeMask(config: DspConfig): Int {
            var mask = 0
            if (config.eqEnabled) for (band in 0 until config.bands.size) {
                if (abs(config.bands.gainDb(band)) > DspBands.SILENCE_DB) mask = mask or (1 shl band)
            }
            return mask
        }

        fun preamp(config: DspConfig): Float {
            val eq = if (config.eqEnabled && abs(config.preampDb) > DspBands.SILENCE_DB) config.preampDb else 0f
            return 10.0.pow((eq + config.trackGainDb) / 20.0).toFloat()
        }

        fun coefficients(config: DspConfig, sampleRate: Int): FloatArray {
            val result = FloatArray(DspBands.MAX_COUNT * COEFFICIENTS)
            val mask = activeMask(config)
            for (band in 0 until DspBands.MAX_COUNT) {
                val offset = band * COEFFICIENTS
                result[offset] = 1f
                if (mask and (1 shl band) == 0) continue
                val frequency = config.bands.frequency(band).toDouble().coerceAtMost(sampleRate * 0.45)
                val amplitude = 10.0.pow(config.bands.gainDb(band) / 40.0)
                val omega = 2.0 * PI * frequency / sampleRate.coerceIn(PcmSampleCodec.MIN_RATE, PcmSampleCodec.MAX_RATE)
                val cosine = cos(omega)
                val alpha = sin(omega) / (2.0 * config.bands.q(band))
                val shelf = 2.0 * sqrt(amplitude) * alpha
                val numerator0: Double
                val numerator1: Double
                val numerator2: Double
                val denominator0: Double
                val denominator1: Double
                val denominator2: Double
                when (config.bands.filter(band)) {
                    EqFilter.LOW_SHELF -> {
                        numerator0 = amplitude * ((amplitude + 1) - (amplitude - 1) * cosine + shelf)
                        numerator1 = 2 * amplitude * ((amplitude - 1) - (amplitude + 1) * cosine)
                        numerator2 = amplitude * ((amplitude + 1) - (amplitude - 1) * cosine - shelf)
                        denominator0 = (amplitude + 1) + (amplitude - 1) * cosine + shelf
                        denominator1 = -2 * ((amplitude - 1) + (amplitude + 1) * cosine)
                        denominator2 = (amplitude + 1) + (amplitude - 1) * cosine - shelf
                    }
                    EqFilter.HIGH_SHELF -> {
                        numerator0 = amplitude * ((amplitude + 1) + (amplitude - 1) * cosine + shelf)
                        numerator1 = -2 * amplitude * ((amplitude - 1) + (amplitude + 1) * cosine)
                        numerator2 = amplitude * ((amplitude + 1) + (amplitude - 1) * cosine - shelf)
                        denominator0 = (amplitude + 1) - (amplitude - 1) * cosine + shelf
                        denominator1 = 2 * ((amplitude - 1) - (amplitude + 1) * cosine)
                        denominator2 = (amplitude + 1) - (amplitude - 1) * cosine - shelf
                    }
                    else -> {
                        numerator0 = 1 + alpha * amplitude
                        numerator1 = -2 * cosine
                        numerator2 = 1 - alpha * amplitude
                        denominator0 = 1 + alpha / amplitude
                        denominator1 = -2 * cosine
                        denominator2 = 1 - alpha / amplitude
                    }
                }
                val feedback2 = (denominator2 / denominator0).toFloat().coerceIn(-0.999999f, 0.999999f)
                val feedback1 = (denominator1 / denominator0).toFloat().coerceIn(-1f - feedback2 + 1e-7f, 1f + feedback2 - 1e-7f)
                result[offset] = (numerator0 / denominator0).toFloat()
                result[offset + 1] = (numerator1 / denominator0).toFloat()
                result[offset + 2] = (numerator2 / denominator0).toFloat()
                result[offset + 3] = feedback1
                result[offset + 4] = feedback2
            }
            return result
        }
    }
}
