package com.codetrio.spatialflow.service.dac

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer

/**
 * Audio processor that copies buffer to output, capturing live decoded PCM formats
 * directly from ExoPlayer's audio pipeline for telemetry and extracting
 * sample-rate-adaptive PCM data for real-time music haptics when in DSP mode.
 */
@OptIn(UnstableApi::class)
class AudioTelemetryProcessor(
    val observeOnly: Boolean = false
) : BaseAudioProcessor() {

    private val _pipelineStats = MutableStateFlow(PipelineAudioStats())
    val pipelineStats: StateFlow<PipelineAudioStats> = _pipelineStats.asStateFlow()

    @Volatile
    var isDspBypassed: Boolean = false
        set(value) {
            field = value
            updateState()
        }

    @Volatile
    var activeDspList: List<String> = emptyList()
        set(value) {
            field = value
            updateState()
        }

    private var currentSampleRate: Int = 44100
    private var currentChannels: Int = 2
    private var currentEncoding: Int = C.ENCODING_PCM_16BIT
    private var currentEncodingName: String = "16-bit PCM"

    // Analyze at most one recent window per callback, including large high-resolution buffers.
    private val monoScratch = FloatArray(2048)

    private fun downsampleStep(sampleRate: Int): Int = when {
        sampleRate > 96000 -> 8
        sampleRate > 48000 -> 4
        sampleRate >= 32000 -> 2
        else -> 1
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        currentSampleRate = if (inputAudioFormat.sampleRate > 0) inputAudioFormat.sampleRate else 44100
        currentChannels = inputAudioFormat.channelCount
        currentEncoding = inputAudioFormat.encoding
        val bitDepth = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_24BIT -> 24
            C.ENCODING_PCM_32BIT -> 32
            C.ENCODING_PCM_FLOAT -> 32
            C.ENCODING_PCM_16BIT -> 16
            else -> 16
        }
        currentEncodingName = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_FLOAT -> "32-bit Float PCM"
            C.ENCODING_PCM_24BIT -> "24-bit Packed PCM"
            C.ENCODING_PCM_32BIT -> "32-bit Integer PCM"
            C.ENCODING_PCM_16BIT -> "16-bit Integer PCM"
            else -> "PCM (Format ${inputAudioFormat.encoding})"
        }

        updateState()
        UsbDacManager.onDecoderFormatChanged(
            sampleRateHz = inputAudioFormat.sampleRate,
            bitDepth = bitDepth,
            encoding = inputAudioFormat.encoding,
            channelCount = inputAudioFormat.channelCount
        )
        return inputAudioFormat
    }

    private fun updateState() {
        _pipelineStats.value = PipelineAudioStats(
            pcmEncoding = currentEncodingName,
            sampleRateHz = currentSampleRate,
            channelCount = currentChannels,
            isDspBypassed = isDspBypassed,
            activeProcessors = if (isDspBypassed) emptyList() else activeDspList
        )
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        // Copies buffer to output for AudioTrack / downstream sink
        val buffer = replaceOutputBuffer(remaining)
        buffer.put(inputBuffer)
        buffer.flip()

        // Read-only PCM analysis for Apple Music-style music haptics (bypassed in bit-perfect or observe-only mode)
        if (!isDspBypassed && !observeOnly) {
            val service = com.codetrio.spatialflow.service.AudioPlaybackService.currentInstance ?: return
            val haptic = service.hapticManager
            // Ignore muted standby and preview players. The active processor changes on promotion.
            val source = haptic.decodedSource() ?: return
            if (service.telemetryProcessor === this) {
                analyzePcmForHaptics(buffer, remaining, currentEncoding, currentChannels, haptic, source)
            }
        }
    }

    private fun analyzePcmForHaptics(
        buffer: ByteBuffer,
        length: Int,
        encoding: Int,
        channels: Int,
        haptic: com.codetrio.spatialflow.util.PlayerHapticManager,
        source: com.codetrio.spatialflow.util.haptics.HapticPlayout,
    ) {
        val ch = channels.coerceAtLeast(1)
        val isStereo = ch >= 2
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            C.ENCODING_PCM_16BIT -> 2
            else -> return
        }
        val bytesPerFrame = bytesPerSample * ch
        val frameCount = length / bytesPerFrame
        if (frameCount <= 0) return

        val step = downsampleStep(currentSampleRate)
        val effectiveFs = (currentSampleRate / step).coerceAtLeast(8000)
        var count = 0
        val startPos = buffer.position()
        val limit = buffer.limit()
        var frameIdx = maxOf(0, frameCount - monoScratch.size * step)
        while (frameIdx < frameCount) {
            val bytePos = startPos + frameIdx * bytesPerFrame
            if (bytePos + bytesPerFrame > limit) break
            val sampleVal = decodeMonoSample(buffer, bytePos, encoding, isStereo, bytesPerSample)
            if (!sampleVal.isNaN() && !sampleVal.isInfinite()) {
                monoScratch[count++] = sampleVal
            }
            frameIdx += step
        }

        if (count > 0) {
            haptic.ingestPcmBlock(monoScratch, count, effectiveFs, source)
        }
    }

    private fun decodeMonoSample(
        buffer: ByteBuffer,
        bytePos: Int,
        encoding: Int,
        isStereo: Boolean,
        bytesPerSample: Int,
    ): Float {
        return when (encoding) {
            C.ENCODING_PCM_FLOAT -> {
                val left = buffer.getFloat(bytePos)
                val right = if (isStereo) buffer.getFloat(bytePos + 4) else left
                ((left + right) * 0.5f).coerceIn(-1.5f, 1.5f)
            }
            C.ENCODING_PCM_24BIT -> {
                val inv24 = 1.0f / 8388608.0f
                val left = decode24Bit(buffer, bytePos) * inv24
                val right = if (isStereo) decode24Bit(buffer, bytePos + bytesPerSample) * inv24 else left
                (left + right) * 0.5f
            }
            C.ENCODING_PCM_32BIT -> {
                val inv32 = 1.0f / 2147483648.0f
                val left = buffer.getInt(bytePos) * inv32
                val right = if (isStereo) buffer.getInt(bytePos + 4) * inv32 else left
                (left + right) * 0.5f
            }
            else -> {
                val left = buffer.getShort(bytePos).toFloat()
                val right = if (isStereo) buffer.getShort(bytePos + 2).toFloat() else left
                (left + right) * (0.5f / 32768f)
            }
        }
    }

    private fun decode24Bit(buffer: ByteBuffer, pos: Int): Int {
        val b0 = buffer.get(pos).toInt() and 0xFF
        val b1 = buffer.get(pos + 1).toInt() and 0xFF
        val b2 = buffer.get(pos + 2).toInt() and 0xFF
        val raw = (b2 shl 16) or (b1 shl 8) or b0
        return if ((raw and 0x800000) != 0) raw or -0x1000000 else raw
    }
}
