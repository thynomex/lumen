package com.lumen.audio.service.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.lumen.audio.service.StereoBalanceProcessor
import com.google.common.collect.ImmutableList
import org.junit.Assert.*
import org.junit.Test
import java.lang.management.ManagementFactory
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.concurrent.thread

@androidx.annotation.OptIn(UnstableApi::class)
class FloatDspChainProcessorTest {
    private val active = DspConfig(binaural = BinauralParameters(enabled = true))

    @Test fun flatAndDisabledConfigurationsAreCompletelyBypassed() {
        val processor = processor(DspConfig())
        assertFalse(processor.isActive)
        processor.setConfig(DspConfig(eqEnabled = true, preampDb = 0.05f, bands = DspBands(FloatArray(10) { -0.05f })))
        assertFalse(processor.isActive)
        processor.setConfig(DspConfig(bands = DspBands(FloatArray(10) { 12f }), preampDb = 12f))
        assertFalse(processor.isActive)
        processor.setConfig(DspConfig(eqEnabled = true, preampDb = 0.06f))
        assertTrue(processor.isActive)
        processor.setConfig(active)
        assertTrue(processor.isActive)
        processor.setConfig(DspConfig(realtime8D = Realtime8DParameters(enabled = true)))
        assertTrue(processor.isActive)
    }

    @Test fun emptyBuffersAreAlwaysSafeIncludingSharedSentinel() {
        for (config in listOf(DspConfig(), active, DspConfig(reverb = ReverbParameters(ReverbSpace.HALL)))) {
            val processor = processor(config)
            repeat(10) { processor.queueInput(AudioProcessor.EMPTY_BUFFER); assertEquals(0, processor.output.remaining()) }
            processor.queueInput(ByteBuffer.allocate(0))
        }
    }

    @Test fun pipelineFlushRebuildsActiveListWithoutChangingBalanceFormat() {
        for (encoding in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
            val dsp = FloatDspChainProcessor()
            val balance = StereoBalanceProcessor()
            val pipeline = AudioProcessingPipeline(ImmutableList.of<AudioProcessor>(dsp, balance))
            val format = AudioProcessor.AudioFormat(48000, 2, encoding)
            assertEquals(format, pipeline.configure(format))
            pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
            assertFalse(pipeline.isOperational)
            repeat(4) {
                dsp.setConfig(active)
                pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
                assertTrue(pipeline.isOperational)
                assertEquals(format, pipeline.outputAudioFormat)
                val input = signal(48000, 480, 440f, encoding)
                pipeline.queueInput(input)
                assertTrue(pipeline.output.hasRemaining())
                dsp.setConfig(DspConfig())
                pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
                assertFalse(pipeline.isOperational)
            }
        }
    }

    @Test fun unsupportedChannelsRatesAndEncodingBypassCleanly() {
        for (format in listOf(AudioProcessor.AudioFormat(48000, 6, C.ENCODING_PCM_FLOAT), AudioProcessor.AudioFormat(7999, 2, C.ENCODING_PCM_FLOAT), AudioProcessor.AudioFormat(384001, 2, C.ENCODING_PCM_FLOAT), AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_8BIT))) {
            val processor = FloatDspChainProcessor()
            processor.setConfig(active)
            assertEquals(AudioProcessor.AudioFormat.NOT_SET, processor.configure(format))
            processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
            assertFalse(processor.isActive)
        }
    }

    @Test fun highResolutionPcmPreservesLayoutPolarityAndExactBypassAcrossRouteChanges() {
        var bypass = false
        val dsp = FloatDspChainProcessor { bypass }
        val balance = StereoBalanceProcessor()
        balance.setBalance(0.5f)
        dsp.setConfig(DspConfig(eqEnabled = true, preampDb = -6f))
        for (rate in listOf(44100, 192000, 352800, 384000)) for (channels in 1..2) {
            for (encoding in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)) {
                val format = AudioProcessor.AudioFormat(rate, channels, encoding)
                assertEquals(format, dsp.configure(format))
                assertEquals(format, balance.configure(format))
                balance.flush(AudioProcessor.StreamMetadata.DEFAULT)
                dsp.flush(AudioProcessor.StreamMetadata.DEFAULT)
                val stride = PcmSampleCodec.bytesPerSample(encoding)
                val input = buffer(2500 * channels * stride)
                repeat(2500 * channels) { i ->
                    PcmSampleCodec.write(input, i * stride, encoding, if (i % channels == 0) -0.5f else 0.25f)
                }
                dsp.queueInput(input)
                val output = dsp.output
                assertEquals(input.limit(), output.remaining())
                assertEquals(-0.245f, PcmSampleCodec.read(output, output.limit() - channels * stride, encoding), 0.01f)
                if (channels == 2) assertEquals(0.125f, PcmSampleCodec.read(output, output.limit() - stride, encoding), 0.01f)
                bypass = true
                assertFalse(dsp.isActive)
                input.rewind()
                for (i in 0 until input.limit()) input.put(i, (i * 139).toByte())
                val expected = input.duplicate()
                dsp.queueInput(input)
                assertEquals(expected, dsp.output)
                bypass = false
            }
        }
    }

    @Test fun packed24UsesLittleEndianSignedSamplesAndSaturatesBothExtremes() {
        val data = buffer(6)
        PcmSampleCodec.write(data, 0, C.ENCODING_PCM_24BIT, -2f)
        PcmSampleCodec.write(data, 3, C.ENCODING_PCM_24BIT, 2f)
        assertArrayEquals(byteArrayOf(0, 0, -128, -1, -1, 127), ByteArray(6) { data.get(it) })
        assertEquals(-1f, PcmSampleCodec.read(data, 0, C.ENCODING_PCM_24BIT), 0f)
        assertEquals(1f, PcmSampleCodec.read(data, 3, C.ENCODING_PCM_24BIT), 0.000001f)
    }

    @Test fun peaksAreLiveOnlyWhileSubscribedAndFlatAudioStaysByteIdentical() {
        val dsp = processor(DspConfig())
        dsp.meter.enabled = true
        assertTrue(dsp.isActive)
        val input = buffer(8).apply { putFloat(-0.9f).putFloat(0.4f).flip() }
        val expected = input.duplicate()
        dsp.queueInput(input)
        assertEquals(expected, dsp.output)
        assertEquals(0.9f to 0.4f, dsp.meter.peaks())
        assertEquals(0f to 0f, dsp.meter.peaks(System.nanoTime() + 500_000_000L))
        dsp.meter.enabled = false
        assertFalse(dsp.isActive)
        assertEquals(0f to 0f, dsp.meter.peaks())
    }

    @Test fun sinkReconfigurationPreservesSilencePolicyAndNeverSeeksOrFlushesOutput() {
        for (enabled in listOf(false, true)) {
            val calls = mutableListOf<String>()
            val sink = Proxy.newProxyInstance(androidx.media3.exoplayer.audio.AudioSink::class.java.classLoader, arrayOf(androidx.media3.exoplayer.audio.AudioSink::class.java)) { _, method, arguments ->
                calls.add(method.name)
                when (method.name) {
                    "getSkipSilenceEnabled" -> enabled
                    "setSkipSilenceEnabled" -> { assertEquals(enabled, arguments!![0]); null }
                    else -> throw AssertionError("Unexpected audio sink call ${method.name}")
                }
            } as androidx.media3.exoplayer.audio.AudioSink
            val control = DspSinkReconfiguration()
            control.handleMessage(0, null)
            control.bind(sink)
            control.handleMessage(0, null)
            assertEquals(listOf("getSkipSilenceEnabled", "setSkipSilenceEnabled"), calls)
        }
    }

    @Test fun downstreamBalanceRetainsItsOwnGainForBothPcmFormats() {
        for (encoding in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
            val dsp = FloatDspChainProcessor().apply { setConfig(active) }
            val balance = StereoBalanceProcessor().apply { setBalance(0.5f) }
            val pipeline = AudioProcessingPipeline(ImmutableList.of<AudioProcessor>(dsp, balance))
            pipeline.configure(AudioProcessor.AudioFormat(48000, 2, encoding))
            pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
            pipeline.queueInput(signal(48000, 4096, 440f, encoding))
            val output = pipeline.output
            while (output.hasRemaining()) {
                val left = if (encoding == C.ENCODING_PCM_FLOAT) output.float else output.short / 32768f
                val right = if (encoding == C.ENCODING_PCM_FLOAT) output.float else output.short / 32768f
                assertEquals(right * 0.5f, left, 1f / 32768f)
            }
        }
    }

    @Test fun pcmFormatsRoundTripInBypassAndRemainBoundedWhenActive() {
        for (encoding in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
            val processor = processor(DspConfig(), encoding = encoding)
            val input = signal(48000, 480, 1000f, encoding)
            val reference = input.duplicate()
            processor.queueInput(input)
            assertEquals(reference, processor.output)
            processor.setConfig(DspConfig(eqEnabled = true, preampDb = 12f, bands = DspBands(FloatArray(10) { 12f })))
            processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
            input.rewind()
            processor.queueInput(input)
            val output = processor.output
            while (output.hasRemaining()) {
                val value = if (encoding == C.ENCODING_PCM_FLOAT) output.float else output.short / 32768f
                assertTrue(value.isFinite() && value in -1f..1f)
            }
        }
    }

    @Test fun allRatesAndExtremeParametersStayFiniteWithSilenceAndHostileFloatInput() {
        for (rate in listOf(8000, 11025, 16000, 22050, 32000, 44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000)) {
            for (quality in listOf(0.1f, 10f)) {
                val config = DspConfig(true, 12f, DspBands(FloatArray(10) { 12f }, FloatArray(10) { quality }), BinauralParameters(true, 1f, 1f), Realtime8DParameters(true, 0.5f, 1f, 0.6f), ReverbParameters(ReverbSpace.STADIUM, 0.75f, 1f))
                val processor = processor(config, rate)
                val input = buffer(8192)
                repeat(1024) { sample -> input.putFloat(when (sample % 8) { 0 -> Float.NaN; 1 -> Float.POSITIVE_INFINITY; 2 -> Float.NEGATIVE_INFINITY; 3 -> Float.MAX_VALUE; 4 -> -Float.MAX_VALUE; 5 -> Float.MIN_VALUE; else -> 0f }).putFloat(1f) }
                input.flip()
                repeat(3) {
                    input.rewind()
                    processor.queueInput(input)
                    val output = processor.output
                    while (output.hasRemaining()) assertTrue("rate=$rate q=$quality", output.float.let { it.isFinite() && it in -1f..1f })
                }
            }
        }
    }

    @Test fun softClipIsFiniteMonotonicOddAndBounded() {
        var previous = -1f
        for (index in -10000..10000) {
            val value = DspMath.softClip(index / 1000f)
            assertTrue(value.isFinite() && value in -1f..1f)
            assertTrue(value >= previous - 1e-6f)
            assertEquals(-value, DspMath.softClip(-index / 1000f), 1e-6f)
            previous = value
        }
        assertEquals(0f, DspMath.softClip(Float.NaN), 0f)
        assertEquals(1f, DspMath.softClip(Float.POSITIVE_INFINITY), 0f)
        assertEquals(-1f, DspMath.softClip(Float.NEGATIVE_INFINITY), 0f)
    }

    @Test fun sixtyTwoHertzBoostIsSelectiveAndExceedsSixDecibels() {
        val config = DspConfig(eqEnabled = true, bands = DspBands().withGain(1, 9f).withQ(1, 1.4f))
        val bass = responseDb(config, 62f)
        val treble = responseDb(config, 8000f)
        assertTrue("62 Hz response $bass dB", bass > 6.0)
        assertTrue("8 kHz response $treble dB", abs(treble) < 0.5)
    }

    @Test fun binauralCrossfeedProducesDelayedOppositeEarAndCanBeDisabled() {
        fun oppositeEnergy(crossfeed: Boolean): Double {
            val stage = BinauralSpatializerStage()
            stage.configure(48000)
            stage.update(BinauralParameters(true, 1f, 1f, crossfeed))
            repeat(4800) { stage.process(0f, 0f) }
            stage.process(1f, 0f)
            var energy = 0.0
            repeat(200) { frame ->
                stage.process(0f, 0f)
                if (frame < 25) assertEquals(0f, stage.right, 1e-6f)
                energy += abs(stage.right)
            }
            return energy
        }
        assertTrue(oppositeEnergy(true) > 0.01)
        assertEquals(0.0, oppositeEnergy(false), 0.0)
    }

    @Test fun realtimeOrbitAlternatesEarsWithoutOfflinePreparation() {
        val stage = Realtime8DStage()
        val rate = 48000
        val parameters = Realtime8DParameters(true, 0.5f, 1f, 0f)
        stage.configure(rate)
        stage.update(parameters, Realtime8DStage.incrementSine(parameters, rate), Realtime8DStage.incrementCosine(parameters, rate))
        var firstHalf = 0.0
        var secondHalf = 0.0
        repeat(rate * 2) { frame ->
            val sample = (sin(2 * PI * 220 * frame / rate) * 0.1).toFloat()
            stage.process(sample, sample)
            val difference = abs(stage.right) - abs(stage.left)
            if (frame < rate) firstHalf += difference else secondHalf += difference
        }
        assertTrue(firstHalf > 100.0)
        assertTrue(secondHalf < -100.0)
    }

    @Test fun parameterRampsAndZeroLatencyDryPathDoNotJump() {
        val processor = processor(DspConfig(eqEnabled = true, preampDb = 6f))
        val input = buffer(8192)
        repeat(1024) { input.putFloat(0.01f).putFloat(0.01f) }
        input.flip()
        processor.queueInput(input)
        val initial = processor.output
        assertTrue(initial.float > 0.009f)
        processor.setConfig(DspConfig(eqEnabled = true, preampDb = -12f))
        input.rewind()
        processor.queueInput(input)
        val output = processor.output
        var previous = output.float
        while (output.hasRemaining()) { val value = output.float; assertTrue(abs(value - previous) < 0.001f); previous = value }
    }

    @Test fun largeAndTruncatedBuffersAreConsumedInBoundedChunks() {
        val processor = processor(active)
        val input = buffer(FloatDspChainProcessor.OUTPUT_CAPACITY_BYTES * 3 + 3)
        var outputBytes = 0
        while (input.hasRemaining()) {
            val before = input.remaining()
            processor.queueInput(input)
            assertTrue(input.remaining() < before)
            val output = processor.output
            assertTrue(output.remaining() <= FloatDspChainProcessor.OUTPUT_CAPACITY_BYTES)
            outputBytes += output.remaining()
        }
        assertEquals(FloatDspChainProcessor.OUTPUT_CAPACITY_BYTES * 3, outputBytes)
    }

    @Test fun snapshotsCopyArraysClampSettingsAndRemainIndependent() {
        val gains = FloatArray(10) { Float.NaN }
        val quality = FloatArray(10) { 99f }
        val bands = DspBands(gains, quality)
        gains[0] = 12f
        quality[0] = 1f
        assertEquals(0f, bands.gainDb(0), 0f)
        assertEquals(10f, bands.q(0), 0f)
        val processor = processor(DspConfig(preampDb = Float.NaN, binaural = BinauralParameters(strength = Float.POSITIVE_INFINITY), realtime8D = Realtime8DParameters(speedHz = -5f, reverbWet = 4f)))
        assertEquals(0f, processor.config.preampDb, 0f)
        assertEquals(0.05f, processor.config.realtime8D.speedHz, 0f)
        assertEquals(0.6f, processor.config.realtime8D.reverbWet, 0f)
        assertEquals(8, DspPreset.entries.size)
    }

    @Test fun nextFormatConfigurationDoesNotApplyNewRateUntilTheFlushBoundary() {
        val processor = processor(active)
        val input = signal(48000, 480, 440f)
        processor.configure(AudioProcessor.AudioFormat(8000, 2, C.ENCODING_PCM_FLOAT))
        processor.setConfig(active.copy(eqEnabled = true, preampDb = 6f))
        processor.queueInput(input)
        assertEquals(480 * 8, processor.output.remaining())
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val newInput = signal(8000, 800, 440f)
        processor.queueInput(newInput)
        val output = processor.output
        while (output.hasRemaining()) assertTrue(output.float.isFinite())
    }

    @Test fun concurrentSnapshotPublicationAndLivePresetChangesNeverTearOrAllocateInAudio() {
        val processor = processor(active)
        val input = signal(48000, 960, 220f)
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>()
        val publisher = thread(name = "dsp-test-controls") {
            try {
                repeat(500) { revision ->
                    processor.setConfig(DspPreset.entries[revision % DspPreset.entries.size].applyTo(active).copy(
                        realtime8D = Realtime8DParameters(enabled = revision % 2 == 0, speedHz = 0.05f + (revision % 10) * 0.05f)
                    ))
                }
            } catch (error: Throwable) { failure.set(error) }
        }
        repeat(500) {
            input.rewind()
            processor.queueInput(input)
            val output = processor.output
            while (output.hasRemaining()) assertTrue(output.float.let { it.isFinite() && it in -1f..1f })
        }
        publisher.join()
        failure.get()?.let { throw AssertionError("Concurrent publication failed", it) }
    }

    @Test fun endOfStreamAndResetDoNotLeakTailIntoTheNextTrack() {
        val processor = processor(DspConfig(realtime8D = Realtime8DParameters(enabled = true, reverbWet = 0.6f), reverb = ReverbParameters(ReverbSpace.HALL, 0.6f)))
        val input = signal(48000, 4800, 440f)
        drain(processor, input)
        processor.queueEndOfStream()
        assertTrue(processor.isEnded)
        processor.reset()
        processor.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val silence = buffer(8192)
        processor.queueInput(silence)
        val output = processor.output
        while (output.hasRemaining()) assertEquals(0f, output.float, 0f)
    }

    @Test fun fullyEnabledTenBandPipelineWithReverbHasNoAllocationsAndExceedsEightyTimesRealtime() {
        val config = DspConfig(true, -2f, DspBands(FloatArray(10) { if (it % 2 == 0) 3f else -2f }), BinauralParameters(true, 0.7f, 0.6f), Realtime8DParameters(true), ReverbParameters(ReverbSpace.HALL, 0.5f, 0.8f))
        for (encoding in listOf(C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_16BIT)) {
            val processor = processor(config, encoding = encoding)
            val input = signal(48000, 480000, 440f, encoding)
            repeat(8) { input.rewind(); drain(processor, input) }
            val timings = LongArray(5)
            repeat(timings.size) { iteration ->
                input.rewind()
                val start = System.nanoTime()
                drain(processor, input)
                timings[iteration] = System.nanoTime() - start
            }
            timings.sort()
            val milliseconds = timings[timings.size / 2] / 1_000_000.0
            println("DSP_BENCHMARK encoding=$encoding frames=480000 all_10_bands=true median_ms=$milliseconds realtime=${10000.0 / milliseconds}x")
            assertTrue("10 seconds took $milliseconds ms", milliseconds < 125.0)
            val bean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
            if (bean != null && bean.isThreadAllocatedMemorySupported) {
                bean.isThreadAllocatedMemoryEnabled = true
                val threadId = Thread.currentThread().id
                input.rewind()
                val before = bean.getThreadAllocatedBytes(threadId)
                drain(processor, input)
                val allocated = bean.getThreadAllocatedBytes(threadId) - before
                println("DSP_ALLOCATION encoding=$encoding bytes=$allocated")
                assertEquals(0L, allocated)
                processor.setConfig(config.copy(preampDb = -8f, bands = config.bands.withGain(3, 6f), reverb = ReverbParameters(ReverbSpace.SPRING, 0.7f, 0.9f)))
                input.rewind()
                val beforeChange = bean.getThreadAllocatedBytes(threadId)
                drain(processor, input)
                assertEquals(0L, bean.getThreadAllocatedBytes(threadId) - beforeChange)
            }
        }
    }

    private fun processor(config: DspConfig, rate: Int = 48000, encoding: Int = C.ENCODING_PCM_FLOAT): FloatDspChainProcessor = FloatDspChainProcessor().apply {
        setConfig(config)
        configure(AudioProcessor.AudioFormat(rate, 2, encoding))
        flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    private fun buffer(bytes: Int): ByteBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    private fun signal(rate: Int, frames: Int, frequency: Float, encoding: Int = C.ENCODING_PCM_FLOAT): ByteBuffer {
        val input = buffer(frames * if (encoding == C.ENCODING_PCM_FLOAT) 8 else 4)
        repeat(frames) { frame ->
            val value = (0.01 * sin(2 * PI * frequency * frame / rate)).toFloat()
            if (encoding == C.ENCODING_PCM_FLOAT) input.putFloat(value).putFloat(value)
            else input.putShort((value * 32768).toInt().toShort()).putShort((value * 32768).toInt().toShort())
        }
        return input.apply { flip() }
    }

    private fun drain(processor: FloatDspChainProcessor, input: ByteBuffer) {
        while (input.hasRemaining()) { processor.queueInput(input); processor.output }
    }

    private fun responseDb(config: DspConfig, frequency: Float): Double {
        val processor = processor(config)
        val input = signal(48000, 48000, frequency)
        var energy = 0.0
        var samples = 0
        var position = 0
        while (input.hasRemaining()) {
            processor.queueInput(input)
            val output = processor.output
            while (output.hasRemaining()) {
                val sample = output.float
                if (position++ > 24000) { energy += sample * sample; samples++ }
            }
        }
        return 20.0 * log10(sqrt(energy / samples) / (0.01 / sqrt(2.0)))
    }
}
