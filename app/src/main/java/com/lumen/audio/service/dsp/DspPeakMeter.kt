package com.lumen.audio.service.dsp

import java.nio.ByteBuffer
import kotlin.math.abs

/** UI polling keeps snapshot allocations and observers off the audio thread. */
class DspPeakMeter {
    @Volatile var enabled = false
        set(value) {
            field = value
            if (!value) clear()
        }
    @Volatile private var packed = 0L
    @Volatile private var updated = 0L

    fun clear() { packed = 0L }

    fun peaks(now: Long = System.nanoTime()): Pair<Float, Float> {
        val pair = if (enabled && now - updated in 0L..250_000_000L) packed else 0L
        return Float.fromBits((pair ushr 32).toInt()) to Float.fromBits(pair.toInt())
    }

    internal fun measure(buffer: ByteBuffer, encoding: Int, channels: Int) {
        if (!enabled) return
        val stride = PcmSampleCodec.bytesPerSample(encoding)
        if (stride == 0 || channels !in 1..2) return
        val frame = stride * channels
        var index = buffer.position()
        var left = 0f
        var right = 0f
        while (index <= buffer.limit() - frame) {
            left = maxOf(left, abs(PcmSampleCodec.read(buffer, index, encoding)))
            if (channels == 2) right = maxOf(right, abs(PcmSampleCodec.read(buffer, index + stride, encoding)))
            index += frame
        }
        if (channels == 1) right = left
        packed = (left.toRawBits().toLong() shl 32) or right.toRawBits().toLong()
        updated = System.nanoTime()
    }
}
