package com.lumen.audio.service

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import com.lumen.audio.service.dsp.PcmSampleCodec

/** Keeps channel layout unchanged, so bypass can change after a sink flush without a format change. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class StereoBalanceProcessor(
    private val hapticConsumer: (Float, Float, Float, Float) -> Unit = { _, _, _, _ -> }
) : BaseAudioProcessor() {
    private var currentBalance = 0f
    @Volatile private var targetBalance = 0f
    @Volatile private var hapticsEnabled = false
    private var subBassFilterState = 0f
    private var bassFilterState = 0f
    private var midFilterState = 0f

    val processingRequested: Boolean get() = targetBalance != 0f || hapticsEnabled
    fun setBalance(balance: Float) { targetBalance = balance.coerceIn(-1f, 1f) }
    fun setHapticsEnabled(enabled: Boolean) { hapticsEnabled = enabled }

    override fun isActive(): Boolean = super.isActive() && processingRequested

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (PcmSampleCodec.bytesPerSample(inputAudioFormat.encoding) == 0) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        currentBalance = targetBalance
        subBassFilterState = 0f; bassFilterState = 0f; midFilterState = 0f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val output = replaceOutputBuffer(remaining)
        val balance = targetBalance
        if (hapticsEnabled) analyzeHaptics(inputBuffer)
        if (balance == 0f && currentBalance == 0f) {
            if (output !== inputBuffer) output.put(inputBuffer)
        } else {
            val channels = inputAudioFormat.channelCount
            val encoding = inputAudioFormat.encoding
            val bytesPerSample = PcmSampleCodec.bytesPerSample(encoding)
            val frames = inputBuffer.remaining() / (channels * bytesPerSample)
            val increment = if (frames > 0) (balance - currentBalance) / frames else 0f
            repeat(frames) {
                currentBalance += increment
                repeat(channels) { channel ->
                    val gain = when {
                        channels == 1 -> 1f
                        channel == 0 && currentBalance > 0 -> 1f - currentBalance
                        channel == 1 && currentBalance < 0 -> 1f + currentBalance
                        else -> 1f
                    }
                    if (gain == 1f) repeat(bytesPerSample) { output.put(inputBuffer.get()) }
                    else if (encoding == C.ENCODING_PCM_16BIT) output.putShort((inputBuffer.short * gain).toInt().toShort())
                    else {
                        val sample = PcmSampleCodec.read(inputBuffer, inputBuffer.position(), encoding)
                        PcmSampleCodec.write(output, output.position(), encoding, sample * gain)
                        inputBuffer.position(inputBuffer.position() + bytesPerSample)
                        output.position(output.position() + bytesPerSample)
                    }
                }
            }
            currentBalance = balance
        }
        output.flip()
    }

    private fun analyzeHaptics(buffer: ByteBuffer) {
        val encoding = inputAudioFormat.encoding
        val bytesPerSample = PcmSampleCodec.bytesPerSample(encoding)
        val channels = inputAudioFormat.channelCount
        val bytesPerFrame = bytesPerSample * channels
        val frameCount = buffer.remaining() / bytesPerFrame
        var subBass = 0f; var bass = 0f; var mid = 0f; var high = 0f; var count = 0
        for (frame in 0 until frameCount step 8) {
            val offset = buffer.position() + frame * bytesPerFrame
            val left = PcmSampleCodec.read(buffer, offset, encoding)
            val right = if (channels < 2) left else PcmSampleCodec.read(buffer, offset + bytesPerSample, encoding)
            val sample = (left + right) / 2f
            subBassFilterState = 0.007f * sample + 0.993f * subBassFilterState
            bassFilterState = 0.028f * sample + 0.972f * bassFilterState
            midFilterState = 0.42f * sample + 0.58f * midFilterState
            subBass += abs(subBassFilterState)
            bass += abs(bassFilterState - subBassFilterState)
            mid += abs(midFilterState - bassFilterState)
            high += abs(sample - midFilterState)
            count++
        }
        if (count > 0) hapticConsumer(
            (subBass / count * 4f).coerceIn(0f, 1f), (bass / count * 4f).coerceIn(0f, 1f),
            (mid / count * 4f).coerceIn(0f, 1f), (high / count * 4f).coerceIn(0f, 1f)
        )
    }
}
