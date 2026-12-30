package com.codetrio.spatialflow.player

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.log10
import kotlin.math.sqrt

object LoudnessAnalyzer {

    private const val TAG = "LoudnessAnalyzer"
    private const val TIMEOUT_US = 10_000L
    private const val MAX_WINDOWS = 12
    private const val PACKETS_PER_WINDOW = 20
    private const val MIN_INTERVAL_US = 500_000L
    private const val SEEK_BUDGET_MS = 1_500L
    private const val ANALYSIS_LIMIT_MS = 5_000L

    /**
     * Samples short runs of PCM from a local file on the caller's IO dispatcher.
     * The returned RMS-based estimate is approximate and does not implement BS.1770 gating.
     * @param path The absolute path to the local audio file.
     * @return Estimated LUFS, or null if analysis fails.
     */
    suspend fun analyzeLufsFast(path: String): Float? {
        val context = currentCoroutineContext()
        context.ensureActive()
        val startedMs = SystemClock.elapsedRealtime()
        var decoder: MediaCodec? = null
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(path)

            var audioTrackIndex = -1
            var format: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME)
                if (mime?.startsWith("audio/") == true) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }

            if (audioTrackIndex < 0 || format == null) return null

            extractor.selectTrack(audioTrackIndex)
            val mimeType = format.getString(MediaFormat.KEY_MIME) ?: return null
            val codec = MediaCodec.createDecoderByType(mimeType).also { decoder = it }

            codec.configure(format, null, null, 0)
            codec.start()

            var totalSquareSum = 0.0
            var sampleCount = 0L

            val info = MediaCodec.BufferInfo()
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).takeIf { it > 0L }
            } else null
            val intervalUs = maxOf(MIN_INTERVAL_US, (durationUs ?: 0L) / MAX_WINDOWS)
            var lastSampleUs = Long.MIN_VALUE
            for (window in 0 until MAX_WINDOWS) {
                context.ensureActive()
                if (window > 0 && SystemClock.elapsedRealtime() - startedMs >= SEEK_BUDGET_MS) break
                val targetUs = window * intervalUs
                if (durationUs != null && targetUs >= durationUs) break
                if (extractor.sampleTrackIndex < 0) break

                // Ogg may return the same page for several targets. Advance the schedule
                // independently and never decode that page over again.
                if (targetUs > 0L && extractor.sampleTime < targetUs) {
                    extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    if (extractor.sampleTrackIndex < 0) break
                }
                if (extractor.sampleTime <= lastSampleUs) continue
                // The previous window was drained to output EOS. Reset the decoder before a new run.
                if (lastSampleUs != Long.MIN_VALUE) codec.flush()

                var packets = 0
                var inputEnded = false
                while (true) {
                    context.ensureActive()
                    if (SystemClock.elapsedRealtime() - startedMs >= ANALYSIS_LIMIT_MS) return null
                    val inputId = if (inputEnded) -1 else codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inputId >= 0) {
                        val input = codec.getInputBuffer(inputId) ?: return null
                        val size = if (packets < PACKETS_PER_WINDOW) extractor.readSampleData(input, 0) else -1
                        if (size < 0) {
                            codec.queueInputBuffer(inputId, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            // A valid AAC priming packet can have a negative timestamp.
                            lastSampleUs = extractor.sampleTime
                            codec.queueInputBuffer(inputId, 0, size, lastSampleUs, 0)
                            packets++
                            extractor.advance()
                        }
                    }

                    val outputId = codec.dequeueOutputBuffer(info, if (inputEnded) TIMEOUT_US else 0L)
                    if (outputId < 0) continue
                    try {
                        val output = codec.getOutputBuffer(outputId)
                        if (output != null && info.size > 0) {
                            val samples = output.asShortBuffer()
                            while (samples.hasRemaining()) {
                                val sample = samples.get().toDouble() / Short.MAX_VALUE.toDouble()
                                totalSquareSum += sample * sample
                                sampleCount++
                            }
                        }
                    } finally {
                        codec.releaseOutputBuffer(outputId, false)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }

            context.ensureActive()
            if (sampleCount == 0L) return null

            val meanSquare = totalSquareSum / sampleCount
            val rms = sqrt(meanSquare)

            // Convert RMS to an estimated LUFS value.
            // A full scale sine wave (0 dBFS) has an RMS of -3 dB.
            // LUFS is roughly RMS_dBFS + offset (typically around -3 to 0 depending on the material).
            val rmsDb = 20 * log10(rms)

            // Rough approximation to BS.1770
            val estimatedLufs = rmsDb + 3.0

            // Silence has no measurable loudness. Never persist -Infinity in a queue.
            return estimatedLufs.toFloat().takeIf { it.isFinite() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to analyze LUFS", e)
            null
        } finally {
            try {
                decoder?.release()
            } finally {
                extractor.release()
            }
        }
    }
}
