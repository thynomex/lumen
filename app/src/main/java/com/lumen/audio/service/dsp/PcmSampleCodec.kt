package com.lumen.audio.service.dsp

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Media3 uses native-order buffers. Packed 24-bit samples are little endian. */
@androidx.annotation.OptIn(UnstableApi::class)
internal object PcmSampleCodec {
    const val MIN_RATE = 8_000
    const val MAX_RATE = 384_000

    fun bytesPerSample(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> 0
    }

    fun read(buffer: ByteBuffer, index: Int, encoding: Int): Float = when (encoding) {
        C.ENCODING_PCM_16BIT -> buffer.getShort(index) / 32768f
        C.ENCODING_PCM_24BIT -> {
            val low = buffer.get(index).toInt() and 255
            val middle = buffer.get(index + 1).toInt() and 255
            // The top byte carries the sign.
            val high = buffer.get(index + 2).toInt()
            ((high shl 16) or (middle shl 8) or low) / 8388608f
        }
        C.ENCODING_PCM_32BIT -> buffer.getInt(index) / 2147483648f
        C.ENCODING_PCM_FLOAT -> DspMath.clean(buffer.getFloat(index)).coerceIn(-16f, 16f)
        else -> error("Unsupported PCM encoding")
    }

    fun write(buffer: ByteBuffer, index: Int, encoding: Int, value: Float) {
        val sample = DspMath.clean(value).coerceIn(-1f, 1f)
        when (encoding) {
            C.ENCODING_PCM_16BIT -> buffer.putShort(index, (sample * 32768f).roundToInt().coerceAtMost(32767).toShort())
            C.ENCODING_PCM_24BIT -> {
                val pcm = (sample * 8388608f).roundToInt().coerceAtMost(8388607)
                buffer.put(index, pcm.toByte())
                buffer.put(index + 1, (pcm shr 8).toByte())
                buffer.put(index + 2, (pcm shr 16).toByte())
            }
            C.ENCODING_PCM_32BIT -> buffer.putInt(index, (sample * 2147483648.0).roundToInt())
            C.ENCODING_PCM_FLOAT -> buffer.putFloat(index, sample)
            else -> error("Unsupported PCM encoding")
        }
    }
}
