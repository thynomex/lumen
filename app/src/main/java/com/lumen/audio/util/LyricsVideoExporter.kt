// Adapted for Lumen from SpatialFlow v1.8.4 by Shubham Karande, copyright 2026, Apache-2.0.
// Modified for Lumen playback, lyric timing and sharing. See LICENSE and NOTICE.
package com.lumen.audio.util

import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.ui.player.LyricsExportTiming
import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.media.MediaCodecList
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Trace
import android.provider.MediaStore
import android.util.Log
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.FileProvider
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.OverlaySettings
import androidx.media3.common.VideoCompositorSettings
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.Clock
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.effect.Presentation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import coil.imageLoader
import coil.request.ImageRequest
import com.lumen.audio.data.lyrics.LyricLine
import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.innertube.InnerTubeXResolver
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.ui.player.withoutRomanizationForVideoExport
import com.lumen.audio.ui.player.canvas.CanvasPlayerResources
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.player.ExtractedPaletteColors
import com.lumen.audio.ui.player.LyricsShareAspectRatio
import com.lumen.audio.ui.player.LyricsShareImageOptions
import com.lumen.audio.ui.player.LyricsShareTheme
import com.lumen.audio.ui.player.LyricsVideoCard
import com.lumen.audio.ui.player.LyricsVideoQuality
import com.lumen.audio.ui.player.PlayerColorExtractor
import com.lumen.audio.ui.player.canvas.CanvasArtwork
import com.lumen.audio.ui.explore.resizeCDN
import com.lumen.audio.ui.player.share.export.DualKawaseBlurEffect
import com.lumen.audio.ui.player.share.export.LyricsOverlayEffect
import com.lumen.audio.ui.player.share.export.RenderedVideoFrame
import com.lumen.audio.ui.player.share.export.SeasonalForegroundEffect
import com.lumen.audio.ui.player.share.export.ShareFluidBackgroundEffect
import com.lumen.audio.ui.player.share.export.ShareVideoBackgroundEffect
import com.lumen.audio.ui.player.share.export.VideoFrameRenderer
import com.lumen.audio.ui.player.share.export.isLowRamOrThermallyThrottled
import com.lumen.audio.ui.player.share.theme.SeasonalShadersGlsl
import com.lumen.audio.ui.player.share.theme.ShareBackdropSource
import com.lumen.audio.ui.player.share.theme.ShareSeasonalTheme
import com.lumen.audio.ui.player.share.theme.ShareVideoBackgroundPolicy
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

class LyricsAudioExportException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class LyricsVideoClipWindow(
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(1L)
}

data class LyricsVideoVisualWord(
    val text: String,
    val startTimeMs: Long,
    val durationMs: Long,
    val isTimed: Boolean
)

private val WHITESPACE_REGEX = Regex("\\s+")

/**
 * Builds visual word tokens with exact whitespace gaps from [LyricLine.content]
 * (matching KaraokeLyricsView), falling back to even word timing for line-synced LRC.
 */
fun buildLyricsVideoVisualWords(line: LyricLine, lineEndMs: Long): List<LyricsVideoVisualWord> {
    val mainContent = line.content
    val validTimingWords = line.words.filter {
        !it.isBackground && it.absoluteStartTimeMs >= 0L && it.durationMs > 0L
    }
    if (line.isWordByWord && validTimingWords.isNotEmpty()) {
        val list = mutableListOf<LyricsVideoVisualWord>()
        var lastIdx = 0
        validTimingWords.forEach { word ->
            val wStart = word.charRange.first.coerceIn(0, mainContent.length)
            val wEnd = (word.charRange.last + 1).coerceIn(0, mainContent.length)
            if (wStart > lastIdx) {
                val gapText = mainContent.substring(lastIdx, wStart)
                if (gapText.isNotEmpty()) {
                    val cleanGap = if (gapText.all { it.isWhitespace() }) " " else gapText.replace(WHITESPACE_REGEX, " ")
                    list.add(LyricsVideoVisualWord(text = cleanGap, startTimeMs = 0L, durationMs = 0L, isTimed = false))
                }
            }
            val wordText = if (wEnd > wStart) mainContent.substring(wStart, wEnd) else word.text
            if (wordText.isNotEmpty()) {
                list.add(
                    LyricsVideoVisualWord(
                        text = wordText,
                        startTimeMs = word.absoluteStartTimeMs,
                        durationMs = word.durationMs,
                        isTimed = true
                    )
                )
            }
            lastIdx = wEnd
        }
        if (lastIdx < mainContent.length) {
            val trailingText = mainContent.substring(lastIdx).replace(WHITESPACE_REGEX, " ").trimEnd()
            if (trailingText.isNotEmpty()) {
                list.add(LyricsVideoVisualWord(text = trailingText, startTimeMs = 0L, durationMs = 0L, isTimed = false))
            }
        }
        if (list.isNotEmpty()) return list
    }

    val rawTokens = mainContent.split(" ")
    val nonSpaceTokens = rawTokens.filter { it.isNotEmpty() }
    if (nonSpaceTokens.isEmpty()) {
        return listOf(
            LyricsVideoVisualWord(
                text = mainContent,
                startTimeMs = line.startTimeMs,
                durationMs = (lineEndMs - line.startTimeMs).coerceAtLeast(500L),
                isTimed = true
            )
        )
    }
    val lineDuration = (lineEndMs - line.startTimeMs).coerceAtLeast(600L)
    val wordDur = (lineDuration / nonSpaceTokens.size).coerceAtLeast(150L)
    val list = mutableListOf<LyricsVideoVisualWord>()
    var currentStart = line.startTimeMs
    rawTokens.forEachIndexed { idx, token ->
        if (token.isNotEmpty()) {
            list.add(LyricsVideoVisualWord(text = token, startTimeMs = currentStart, durationMs = wordDur, isTimed = true))
            currentStart += wordDur
            if (idx < rawTokens.lastIndex) {
                list.add(LyricsVideoVisualWord(text = " ", startTimeMs = 0L, durationMs = 0L, isTimed = false))
            }
        }
    }
    return list
}

/**
 * Builds visual word tokens for background vocals ([LyricLine.backgroundContent] / [LyricLine.backgroundWords]),
 * matching [KaraokeLyricsView]'s bracketVisualWords logic.
 */
fun buildLyricsVideoBgVisualWords(line: LyricLine, bgStartMs: Long, bgEndMs: Long): List<LyricsVideoVisualWord> {
    val content = line.backgroundContent ?: return emptyList()
    val validBgWords = line.backgroundWords.filter { it.absoluteStartTimeMs >= 0L && it.durationMs > 0L }
    if (validBgWords.isNotEmpty()) {
        return validBgWords.mapIndexed { idx, w ->
            val suffix = if (idx < validBgWords.lastIndex) " " else ""
            LyricsVideoVisualWord(
                text = w.text + suffix,
                startTimeMs = w.absoluteStartTimeMs,
                durationMs = w.durationMs,
                isTimed = true
            )
        }
    }
    val rawTokens = content.split(" ")
    val nonSpaceTokens = rawTokens.filter { it.isNotEmpty() }
    if (nonSpaceTokens.isEmpty()) {
        return listOf(
            LyricsVideoVisualWord(
                text = content,
                startTimeMs = bgStartMs,
                durationMs = (bgEndMs - bgStartMs).coerceAtLeast(400L),
                isTimed = true
            )
        )
    }
    val totalDur = (bgEndMs - bgStartMs).coerceAtLeast(600L)
    val wordDur = (totalDur / nonSpaceTokens.size).coerceAtLeast(150L)
    val list = mutableListOf<LyricsVideoVisualWord>()
    var cur = bgStartMs
    rawTokens.forEachIndexed { idx, token ->
        if (token.isNotEmpty()) {
            list.add(LyricsVideoVisualWord(text = token, startTimeMs = cur, durationMs = wordDur, isTimed = true))
            cur += wordDur
            if (idx < rawTokens.lastIndex) {
                list.add(LyricsVideoVisualWord(text = " ", startTimeMs = 0L, durationMs = 0L, isTimed = false))
            }
        }
    }
    return list
}

fun computeLyricsVideoClipWindow(
    selectedLines: List<LyricLine>,
    allLyrics: List<LyricLine>,
    songDurationMs: Long
): LyricsVideoClipWindow {
    if (selectedLines.isEmpty()) return LyricsVideoClipWindow(0L, 5000L)
    val sorted = selectedLines.sortedBy { it.startTimeMs }
    val firstStart = sorted.first().startTimeMs
    val lastLine = sorted.last()

    val mainWordEnd = if (lastLine.isWordByWord && lastLine.words.isNotEmpty()) {
        lastLine.words.maxOf { it.absoluteStartTimeMs + it.durationMs }
    } else {
        0L
    }
    val bgWordEnd = lastLine.backgroundWords.maxOfOrNull { it.absoluteStartTimeMs + it.durationMs } ?: 0L
    val lastWordEnd = maxOf(mainWordEnd, bgWordEnd)
    val selectedEnd = sorted.maxOf {
        com.lumen.audio.ui.player.lyrics.getLineSweepEndTimeMs(it, it.startTimeMs)
    }

    val nextAllLine = allLyrics
        .filter { !it.isInterlude && it.startTimeMs > lastLine.startTimeMs }
        .minByOrNull { it.startTimeMs }

    val lineBaseEnd = maxOf(lastWordEnd, lastLine.startTimeMs + 3500L)
    val naturalEnd = if (nextAllLine != null) {
        minOf(nextAllLine.startTimeMs, lineBaseEnd + 4000L)
    } else {
        lineBaseEnd
    }

    val startMs = (firstStart - 400L).coerceAtLeast(0L)
    var endMs = maxOf(naturalEnd, selectedEnd) + 600L
    if (endMs <= startMs + 1500L) endMs = startMs + 3500L
    if (songDurationMs > 0L) {
        endMs = endMs.coerceAtMost(songDurationMs)
        if (startMs >= endMs) return LyricsVideoClipWindow((endMs - 1500L).coerceAtLeast(0L), endMs)
    }
    return LyricsVideoClipWindow(startMs = startMs, endMs = endMs)
}

/**
 * Lumen Media3 Transformer + [VideoFrameRenderer] MP4 exporter.
 * Renders [LyricsVideoCard] offscreen via [BroadcastFrameClock] and composites it
 * via [LyricsOverlayEffect] in OpenGL while Media3 Transformer clips, fades, and muxes
 * the song audio using Lumen’s playback HTTP client and the selected stream headers.
 */
@OptIn(UnstableApi::class)
object LyricsVideoExporter {

    private const val Tag = "LyricsVideoExporter"
    private const val ExportFps = LyricsExportTiming.FPS
    private const val WarmUpFrames = 3
    private const val ReferenceDpWidth = 360f
    private const val FadeInMs = 250L
    private const val FadeOutMs = 700L
    private const val AudioBitrateBps = 192_000
    private const val MaxConsecutiveFrameFailures = 5
    private const val EnableRenderAhead = false

    private class ExportCancelledFlag {
        @Volatile var cancelled = false
    }

    private data class ExportAttempt(
        val quality: LyricsVideoQuality,
        val useCanvas: Boolean,
        val refreshedAudio: Boolean
    )

    internal enum class AudioErrorAction {
        RETRY_WITH_FRESH_STREAM,
        FAIL_WITH_AUDIO_ERROR,
        NONE
    }

    /**
     * Explicit policy guaranteeing lyrics videos NEVER fall back to silent export.
     */
    internal object AudioExportPolicy {
        fun isAudioErrorCode(errorCode: Int?): Boolean =
            errorCode == ExportException.ERROR_CODE_DECODER_INIT_FAILED ||
                errorCode == ExportException.ERROR_CODE_DECODING_FAILED ||
                errorCode == ExportException.ERROR_CODE_AUDIO_PROCESSING_FAILED ||
                errorCode == ExportException.ERROR_CODE_IO_UNSPECIFIED ||
                errorCode == ExportException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                errorCode == ExportException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                errorCode == ExportException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                errorCode == ExportException.ERROR_CODE_IO_FILE_NOT_FOUND ||
                errorCode == ExportException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE

        fun decideAction(
            isAudioError: Boolean,
            hasOnlineVideoId: Boolean,
            alreadyRefreshedAudio: Boolean
        ): AudioErrorAction {
            if (!isAudioError) return AudioErrorAction.NONE
            return if (hasOnlineVideoId && !alreadyRefreshedAudio) {
                AudioErrorAction.RETRY_WITH_FRESH_STREAM
            } else {
                AudioErrorAction.FAIL_WITH_AUDIO_ERROR
            }
        }
    }

    /**
     * Hardware-aware H.264 encoder capability checks for 4K (2160p) and 1080p export presets.
     */
    object VideoEncoderCapabilities {
        private val cache = HashMap<Long, Boolean>()

        @Synchronized
        fun canEncode(w: Int, h: Int, fps: Int, requireHardware: Boolean = false): Boolean {
            val key = (w.toLong() shl 40) or (h.toLong() shl 16) or (fps.toLong() shl 1) or (if (requireHardware) 1L else 0L)
            return cache.getOrPut(key) {
                runCatching {
                    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                        if (!info.isEncoder) return@any false
                        if (requireHardware) {
                            val isSw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                info.isSoftwareOnly
                            } else {
                                info.name.startsWith("OMX.google.", ignoreCase = true) ||
                                    info.name.startsWith("c2.android.", ignoreCase = true)
                            }
                            if (isSw) return@any false
                        }
                        info.supportedTypes.any { it.equals(MimeTypes.VIDEO_H264, ignoreCase = true) } &&
                            runCatching {
                                val video = info.getCapabilitiesForType(MimeTypes.VIDEO_H264).videoCapabilities
                                    ?: return@runCatching false
                                video.areSizeAndRateSupported(h, w, fps.toDouble()) ||
                                    video.areSizeAndRateSupported(w, h, fps.toDouble())
                            }.getOrDefault(false)
                    }
                }.getOrDefault(false)
            }
        }

        fun dimensionsFor(quality: LyricsVideoQuality, ratio: LyricsShareAspectRatio): Pair<Int, Int> {
            return when (quality) {
                LyricsVideoQuality.UHD_4K -> {
                    val w = when (ratio) {
                        LyricsShareAspectRatio.SQUARE_1_1 -> 2160
                        LyricsShareAspectRatio.PORTRAIT_4_5 -> 2048
                        LyricsShareAspectRatio.STORY_9_16 -> 2160
                    }
                    val h = (w / ratio.ratioAspect).roundToInt().let { (it / 16) * 16 }
                    w to h
                }
                LyricsVideoQuality.FHD_1080P -> ratio.width to ratio.height
            }
        }

        fun is4kSupported(ratio: LyricsShareAspectRatio): Boolean {
            val (w, h) = dimensionsFor(LyricsVideoQuality.UHD_4K, ratio)
            return canEncode(w, h, ExportFps, requireHardware = true)
        }

        fun bitrateFor(quality: LyricsVideoQuality, durationMs: Long): Int {
            val base = when (quality) {
                LyricsVideoQuality.UHD_4K -> 48_000_000
                LyricsVideoQuality.FHD_1080P -> 16_000_000
            }
            val factor = when {
                durationMs <= 60_000L -> 1f
                durationMs >= 120_000L -> 0.65f
                else -> 1f - 0.35f * ((durationMs - 60_000L).toFloat() / 60_000f)
            }
            return (base * factor).roundToInt()
        }
    }

    suspend fun exportLyricsVideo(
        context: Context,
        offscreenHost: ViewGroup,
        colorScheme: ColorScheme,
        typography: Typography,
        song: SongItem?,
        canvasArtwork: CanvasArtwork? = null,
        selectedLines: List<LyricLine>,
        allLyrics: List<LyricLine>,
        options: LyricsShareImageOptions,
        forcedBackdrop: ShareBackdropSource? = null,
        onProgress: (Float, String) -> Unit
    ): Uri {
        val sortedLines = selectedLines.filter { !it.isInterlude && it.content.isNotBlank() }
            .withoutRomanizationForVideoExport().sortedBy { it.startTimeMs }
        val exportLyrics = allLyrics.withoutRomanizationForVideoExport()
        require(sortedLines.isNotEmpty()) { "No lyrics selected" }

        val progressLock = Any()
        var highWaterProgress = 0f
        val monotonicProgress: (Float, String) -> Unit = { raw, stage ->
            val next = synchronized(progressLock) {
                val clamped = raw.coerceIn(0f, 1f)
                if (clamped >= highWaterProgress) {
                    highWaterProgress = clamped
                    clamped
                } else {
                    highWaterProgress
                }
            }
            onProgress(next, stage)
        }

        monotonicProgress(0.02f, "Preparing video...")
        withContext(Dispatchers.IO) { sweepStaleExports(context) }

        val clipWindow = computeLyricsVideoClipWindow(sortedLines, exportLyrics, song?.duration ?: 0L)
        val effectiveQuality = resolveEffectiveQuality(context, options.videoQuality, clipWindow.durationMs)
        val fps = ExportFps

        val songMediaId = song?.videoId ?: song?.id?.toString() ?: "song_audio"
        val (rawCanvasUrl, rawFallbackCanvasUrl) = if (options.theme == LyricsShareTheme.FLUID) {
            ShareVideoBackgroundPolicy.resolveCanvasUrls(canvasArtwork)
        } else {
            null to null
        }
        val backdropChoice = ShareVideoBackgroundPolicy.resolveShareBackdropSource(
            isFluidTheme = options.theme == LyricsShareTheme.FLUID,
            hasCanvas = !rawCanvasUrl.isNullOrBlank(),
            forcedSource = forcedBackdrop,
        )

        // Preload cover palette, saturated blurred Fluid cover & optional Canvas video before frame 0
        val preloaded = withContext(Dispatchers.IO) {
            val coverAssets = preloadFluidAssets(context, song)
            val canvasUri = if (backdropChoice == ShareBackdropSource.CANVAS) {
                resolveReachableCanvasUri(context, rawCanvasUrl, rawFallbackCanvasUrl)
            } else null
            coverAssets to canvasUri
        }
        val initialPalette = preloaded.first.first
        val initialFluidCover = preloaded.first.second
        val cachedCanvasUri = preloaded.second
        Log.i(
            Tag,
            "Resolved backdrop choice=$backdropChoice canvas=${!cachedCanvasUri.isNullOrBlank()} " +
                "blur=${"%.2f".format(options.videoBlur)} brightness=${"%.2f".format(options.videoBrightness)}"
        )

        var resolvedAudioUri = resolveConcreteAudioUri(
            context = context,

            song = song,
            forceRefresh = false
        ) ?: throw LyricsAudioExportException(
            "Could not load audio for this song. Check your connection and try again."
        )

        var attempt = ExportAttempt(
            quality = effectiveQuality,
            useCanvas = !cachedCanvasUri.isNullOrBlank(),
            refreshedAudio = false
        )
        var lastError: Throwable? = null

        while (true) {
            val (width, height) = VideoEncoderCapabilities.dimensionsFor(attempt.quality, LyricsShareAspectRatio.STORY_9_16)
            val bitrate = VideoEncoderCapabilities.bitrateFor(attempt.quality, clipWindow.durationMs)
            val totalFrames = LyricsExportTiming.frameCount(clipWindow.durationMs)
            try {
                return runExportPass(
                    context = context,
                    offscreenHost = offscreenHost,
                    colorScheme = colorScheme,
                    typography = typography,
                    song = song,
                    canvasArtwork = if (attempt.useCanvas) canvasArtwork else null,
                    canvasUrl = if (attempt.useCanvas) cachedCanvasUri else null,
                    sortedLines = sortedLines,
                    allLyrics = exportLyrics,
                    options = options,
                    clipWindow = clipWindow,
                    width = width,
                    height = height,
                    fps = fps,
                    bitrate = bitrate,
                    totalFrames = totalFrames,
                    songUri = resolvedAudioUri,
                    songMediaId = songMediaId,
                    initialPalette = initialPalette,
                    initialFluidCover = initialFluidCover,
                    onProgress = monotonicProgress
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                lastError = t
                logExportFailure(attempt, t)
                val exportCode = (t as? ExportException)?.errorCode
                // The compositor can report Canvas HTTP and decoder failures as generic I/O.
                // Drop that source first so an inaccessible backdrop never blocks the audio.
                val isAudioErr = !attempt.useCanvas && AudioExportPolicy.isAudioErrorCode(exportCode)
                val audioAction = AudioExportPolicy.decideAction(
                    isAudioError = isAudioErr,
                    hasOnlineVideoId = !song?.videoId.isNullOrBlank(),
                    alreadyRefreshedAudio = attempt.refreshedAudio
                )
                if (audioAction == AudioErrorAction.RETRY_WITH_FRESH_STREAM) {
                    synchronized(progressLock) { highWaterProgress = 0.04f }
                    onProgress(0.04f, "Refreshing audio stream...")
                    val refreshed = resolveConcreteAudioUri(
                        context = context,

                        song = song,
                        forceRefresh = true
                    )
                    if (refreshed == null) {
                        throw LyricsAudioExportException(
                            "Audio stream could not be loaded for export. Please retry.",
                            t
                        )
                    }
                    resolvedAudioUri = refreshed
                    attempt = attempt.copy(refreshedAudio = true)
                    continue
                }
                if (audioAction == AudioErrorAction.FAIL_WITH_AUDIO_ERROR) {
                    throw LyricsAudioExportException(
                        "Failed to process audio for export (${describeExportError(t)}). Please retry.",
                        t
                    )
                }
                val next = nextFallbackAttempt(attempt, t) ?: throw lastError
                val msg = when {
                    next.quality != attempt.quality -> "Switching to 1080p..."
                    else -> "Switching to Fluid background..."
                }
                Log.w(Tag, "Export attempt $attempt failed (${t.message}), falling back to $next", t)
                synchronized(progressLock) { highWaterProgress = 0.04f }
                onProgress(0.04f, msg)
                attempt = next
            }
        }
    }

    private fun logExportFailure(attempt: ExportAttempt, t: Throwable) {
        if (t is ExportException) {
            Log.e(
                Tag,
                "Export failed attempt=$attempt code=${t.errorCode} (${t.errorCodeName}) msg=${t.message} cause=${t.cause?.javaClass?.simpleName}:${t.cause?.message}",
                t
            )
        } else {
            Log.e(Tag, "Export failed attempt=$attempt type=${t.javaClass.simpleName} msg=${t.message}", t)
        }
    }

    private fun describeExportError(t: Throwable): String =
        if (t is ExportException) t.errorCodeName else (t.message ?: t.javaClass.simpleName)

    private fun nextFallbackAttempt(current: ExportAttempt, error: Throwable): ExportAttempt? {
        val code = (error as? ExportException)?.errorCode
        val isOom = error is OutOfMemoryError || error.cause is OutOfMemoryError
        val isEncoderOrFormat = isOom ||
            code == ExportException.ERROR_CODE_ENCODER_INIT_FAILED ||
            code == ExportException.ERROR_CODE_ENCODING_FAILED ||
            code == ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED

        return when {
            isEncoderOrFormat && current.quality == LyricsVideoQuality.UHD_4K ->
                current.copy(quality = LyricsVideoQuality.FHD_1080P)
            current.useCanvas ->
                current.copy(useCanvas = false)
            current.quality == LyricsVideoQuality.UHD_4K ->
                current.copy(quality = LyricsVideoQuality.FHD_1080P)
            else -> null
        }
    }

    private fun resolveEffectiveQuality(
        context: Context,
        requested: LyricsVideoQuality,
        durationMs: Long
    ): LyricsVideoQuality {
        if (requested != LyricsVideoQuality.UHD_4K) return requested
        if (!VideoEncoderCapabilities.is4kSupported(LyricsShareAspectRatio.STORY_9_16)) return LyricsVideoQuality.FHD_1080P
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am?.isLowRamDevice == true) return LyricsVideoQuality.FHD_1080P
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null && pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
                return LyricsVideoQuality.FHD_1080P
            }
        }
        val estimatedBytes = (VideoEncoderCapabilities.bitrateFor(LyricsVideoQuality.UHD_4K, durationMs) / 8L) * (durationMs / 1000L).coerceAtLeast(1L)
        if (exportDir(context).usableSpace < estimatedBytes * 2L) return LyricsVideoQuality.FHD_1080P
        return requested
    }

    private suspend fun runExportPass(
        context: Context,
        offscreenHost: ViewGroup,
        colorScheme: ColorScheme,
        typography: Typography,
        song: SongItem?,
        canvasArtwork: CanvasArtwork?,
        canvasUrl: String?,
        sortedLines: List<LyricLine>,
        allLyrics: List<LyricLine>,
        options: LyricsShareImageOptions,
        clipWindow: LyricsVideoClipWindow,
        width: Int,
        height: Int,
        fps: Int,
        bitrate: Int,
        totalFrames: Long,
        songUri: Uri,
        songMediaId: String,
        initialPalette: ExtractedPaletteColors,
        initialFluidCover: Bitmap?,
        onProgress: (Float, String) -> Unit
    ): Uri {
        val flag = ExportCancelledFlag()
        val playhead = mutableLongStateOf(clipWindow.startMs)
        val hasCanvasVideo = !canvasUrl.isNullOrBlank()
        val hasVideoBackdrop = hasCanvasVideo
        val useGlFluid = !hasVideoBackdrop && options.theme == LyricsShareTheme.FLUID
        val videoBrightness = options.videoBrightness.coerceIn(
            ShareVideoBackgroundPolicy.MIN_VIDEO_BRIGHTNESS,
            ShareVideoBackgroundPolicy.MAX_VIDEO_BRIGHTNESS,
        )
        val videoBlur = options.videoBlur.coerceIn(0f, 1f)
        val useLowResEffects = isLowRamOrThermallyThrottled(context)
        val seasonalTheme = ShareSeasonalTheme.fromId(options.seasonalThemeId)
        val fluidUniforms = seasonalTheme.resolveFluidUniforms(initialPalette)

        val frames = withContext(Dispatchers.Main) {
            VideoFrameRenderer(offscreenHost, width, height) {
                MaterialTheme(colorScheme = colorScheme, typography = typography) {
                    CompositionLocalProvider(
                        LocalDensity provides Density(width / ReferenceDpWidth, fontScale = 1f),
                        LocalContentColor provides Color.White
                    ) {
                        LyricsVideoCard(
                            currentSong = song,
                            selectedLines = sortedLines,
                            allLyrics = allLyrics,
                            options = options,
                            canvasArtwork = canvasArtwork,
                            transparentBackground = hasVideoBackdrop || useGlFluid,
                            positionMsProvider = { playhead.longValue },
                            initialPaletteColors = initialPalette,
                            initialFluidCover = initialFluidCover,
                            renderBackgroundInGl = true,
                            isPreviewActive = false,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        val outFile = newTempExportFile(context)
        val exportStartNs = System.nanoTime()
        var feederRef: ComposeFrameFeeder? = null
        try {
            withContext(Dispatchers.Main) {
                frames.warmUp(WarmUpFrames)
            }
            val exporter = ComposeFrameFeeder(
                frames = frames,
                playhead = playhead,
                startMs = clipWindow.startMs,
                flag = flag,
                totalFrames = totalFrames,
                onProgress = onProgress
            ).also { feederRef = it }

            val overlayEffects = buildList {
                add(LyricsOverlayEffect(exporter::frameAt))
                if (seasonalTheme.hasForegroundEffects) {
                    add(
                        SeasonalForegroundEffect(
                            lightsEnabled = seasonalTheme.stringLightsEnabled,
                            snowStrength = seasonalTheme.snowFrontStrength,
                            seed = seasonalTheme.seed,
                        )
                    )
                }
            }
            val carrierEffects = buildList {
                add(Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_STRETCH_TO_FIT))
                if (useGlFluid) {
                    add(
                        ShareFluidBackgroundEffect(
                            uniforms = fluidUniforms,
                            blurredCover = initialFluidCover,
                            useLowResEffects = useLowResEffects,
                        )
                    )
                }
                if (!hasVideoBackdrop) {
                    addAll(overlayEffects)
                }
            }
            val carrierItem = EditedMediaItem.Builder(
                MediaItem.Builder()
                    .setUri(Uri.fromFile(carrierImage(context)))
                    .setImageDurationMs(clipWindow.durationMs)
                    .build()
            )
                .setFrameRate(fps)
                .setEffects(Effects(emptyList(), carrierEffects))
                .build()

            fun buildCanvasBackdropEffects(): List<androidx.media3.effect.GlEffect> = buildList {
                // Full-res center-crop first; DualKawaseBlurEffect is bypassed at 0% blur
                add(Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
                if (videoBlur > 0.01f) {
                    add(DualKawaseBlurEffect(blurStrength = videoBlur))
                }
                add(
                    ShareVideoBackgroundEffect(
                        dimFactor = videoBrightness,
                        tintColor = seasonalTheme.videoTintColor ?: Color.Transparent,
                        tintStrength = seasonalTheme.videoTintStrength,
                        snowBackStrength = seasonalTheme.snowBackStrength,
                        seed = seasonalTheme.seed,
                    )
                )
            }

            val sequences = buildList {
                add(EditedMediaItemSequence.Builder(listOf(carrierItem)).build())
                if (hasCanvasVideo) {
                    val canvasMediaBuilder = MediaItem.Builder().setUri(canvasUrl!!)
                    if (ShareVideoBackgroundPolicy.isHlsCanvasUrl(canvasUrl)) {
                        canvasMediaBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                    }
                    val canvasItem = EditedMediaItem.Builder(canvasMediaBuilder.build())
                        .setRemoveAudio(true)
                        .setEffects(Effects(emptyList(), buildCanvasBackdropEffects()))
                        .build()
                    add(EditedMediaItemSequence.Builder(listOf(canvasItem)).setIsLooping(true).build())
                }
                val clippedSong = MediaItem.Builder()
                    .setMediaId(songMediaId)
                    .setUri(songUri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clipWindow.startMs)
                            .setEndPositionMs(clipWindow.endMs)
                            .setRelativeToDefaultPosition(false)
                            .build()
                    )
                    .build()
                val audioItem = EditedMediaItem.Builder(clippedSong)
                    .setRemoveVideo(true)
                    .setEffects(Effects(listOf(CosineAudioFadeProcessor(clipWindow.durationMs)), emptyList()))
                    .build()
                add(EditedMediaItemSequence.Builder(listOf(audioItem)).build())
            }

            val composition = Composition.Builder(sequences)
                .apply {
                    if (hasVideoBackdrop) {
                        setVideoCompositorSettings(BackdropCompositorSettings(Size(width, height)))
                        setEffects(Effects(emptyList(), overlayEffects))
                    }
                }
                .build()

            val audioHttp = OkHttpDataSource.Factory(SharedHttpClients.streaming)
                .setDefaultRequestProperties(InnerTubeXResolver.headersFor(songUri.toString()).orEmpty())
            val mediaSources = CompositeMediaSourceFactory(
                songId = songMediaId,
                song = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, audioHttp)),
                local = DefaultMediaSourceFactory(CanvasPlayerResources.getDataSourceFactory(context))
            )

            withContext(Dispatchers.Main.immediate) {
                runTransformer(context, composition, outFile, mediaSources, bitrate, flag, onProgress)
            }
            check(!flag.cancelled) { "Could not render lyric frames" }
            val result = withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                saveMp4ToGalleryOrShare(context, outFile, "Lumen_Lyrics_${System.currentTimeMillis()}")
            }
            onProgress(1f, "Done!")
            return result
        } finally {
            val exportMs = (System.nanoTime() - exportStartNs) / 1_000_000L
            val rtFactor = exportMs.toFloat() / clipWindow.durationMs.coerceAtLeast(1L)
            val rt = Runtime.getRuntime()
            val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
            val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus ?: -1
            } else -1
            Log.i(
                Tag,
                "Export ${width}x$height @ $fps fps canvas=$hasCanvasVideo audio=true " +
                    "time=${exportMs}ms (${"%.2f".format(rtFactor)}x) heap=${usedMb}MB thermal=$thermal " +
                    "feeder=[${feederRef?.summary() ?: "none"}] ${frames.summary()}"
            )
            flag.cancelled = true
            try {
                withContext(NonCancellable + Dispatchers.Main) { frames.release() }
            } finally {
                outFile.delete()
            }
        }
    }

    private class ComposeFrameFeeder(
        private val frames: VideoFrameRenderer,
        private val playhead: MutableLongState,
        private val startMs: Long,
        private val flag: ExportCancelledFlag,
        private val totalFrames: Long,
        private val onProgress: (Float, String) -> Unit
    ) {
        private val main = Handler(Looper.getMainLooper())
        private var lastPtsUs = -1L
        private var drawn = 0L
        private var consecutiveFailures = 0
        private var lastReportedProgress = -1f
        private val frameSamplesUs = ArrayList<Long>(512)

        fun frameAt(presentationTimeUs: Long): RenderedVideoFrame? {
            if (flag.cancelled) return null
            val t0 = System.nanoTime()
            Trace.beginSection("Lumen.LyricsVideoExporter.frameAt")
            try {
                val done = CountDownLatch(1)
                var result: RenderedVideoFrame? = null
                main.post {
                    if (flag.cancelled) {
                        done.countDown()
                        return@post
                    }
                    frames.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        result = try {
                            draw(presentationTimeUs).also { consecutiveFailures = 0 }
                        } catch (t: Throwable) {
                            consecutiveFailures++
                            Log.e(Tag, "Frame draw failed ($consecutiveFailures/$MaxConsecutiveFrameFailures) at $presentationTimeUs us", t)
                            if (consecutiveFailures >= MaxConsecutiveFrameFailures) {
                                flag.cancelled = true
                                null
                            } else {
                                frames.lastFrame
                            }
                        }
                        done.countDown()
                    }
                }
                while (!done.await(250, TimeUnit.MILLISECONDS)) {
                    if (flag.cancelled) return null
                }
                return result
            } finally {
                Trace.endSection()
                frameSamplesUs.add((System.nanoTime() - t0) / 1000L)
            }
        }

        private suspend fun draw(presentationTimeUs: Long): RenderedVideoFrame {
            val stepMs = if (lastPtsUs < 0L) 0.0 else (presentationTimeUs - lastPtsUs) / 1000.0
            lastPtsUs = presentationTimeUs
            playhead.longValue = LyricsExportTiming.positionMs(startMs, presentationTimeUs)
            frames.advance(stepMs)
            val frame = frames.capture()
            drawn++
            val p = min(0.92f, (drawn.toFloat() / totalFrames.coerceAtLeast(1L)) * 0.92f)
            if (drawn == 1L || p - lastReportedProgress >= 0.005f) {
                lastReportedProgress = p
                onProgress(p, "Rendering video...")
            }
            return frame
        }

        fun summary(): String {
            if (frameSamplesUs.isEmpty()) return "n=0"
            val sorted = frameSamplesUs.sorted()
            val avg = sorted.sum() / sorted.size
            val p95 = sorted[((sorted.size - 1) * 95 / 100).coerceIn(0, sorted.lastIndex)]
            return "n=${sorted.size} avg=${avg}us p95=${p95}us renderAhead=$EnableRenderAhead"
        }
    }

    private suspend fun runTransformer(
        context: Context,
        composition: Composition,
        out: File,
        sources: MediaSource.Factory,
        bitrate: Int,
        flag: ExportCancelledFlag,
        onProgress: (Float, String) -> Unit
    ) = suspendCancellableCoroutine { continuation ->
        val mainHandler = Handler(Looper.getMainLooper())
        lateinit var transformer: Transformer
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                if (continuation.isActive) continuation.resume(Unit)
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                out.delete()
                if (continuation.isActive) continuation.resumeWithException(exportException)
            }
        }
        val encoders = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(bitrate)
                    .setiFrameIntervalSeconds(1f)
                    .build()
            )
            .setRequestedAudioEncoderSettings(
                AudioEncoderSettings.Builder()
                    .setBitrate(AudioBitrateBps)
                    .build()
            )
            .setEnableFallback(true)
            .build()
        val loaders = DefaultAssetLoaderFactory(
            context,
            DefaultDecoderFactory.Builder(context).build(),
            Clock.DEFAULT,
            sources,
            DataSourceBitmapLoader(context)
        )
        transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoders)
            .setAssetLoaderFactory(loaders)
            .addListener(listener)
            .build()

        val progressHolder = ProgressHolder()
        val progressPoll = object : Runnable {
            override fun run() {
                if (flag.cancelled || !continuation.isActive) return
                val state = transformer.getProgress(progressHolder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE && progressHolder.progress >= 92) {
                    val blended = (0.92f + ((progressHolder.progress - 92).coerceIn(0, 8) / 8f) * 0.07f).coerceAtMost(0.99f)
                    onProgress(blended, "Finalizing MP4...")
                }
                mainHandler.postDelayed(this, 250L)
            }
        }

        mainHandler.post {
            if (flag.cancelled || !continuation.isActive) return@post
            try {
                transformer.start(composition, out.path)
                mainHandler.postDelayed(progressPoll, 250L)
            } catch (error: Exception) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }
        continuation.invokeOnCancellation {
            flag.cancelled = true
            val stop = Runnable {
                mainHandler.removeCallbacks(progressPoll)
                transformer.cancel()
                out.delete()
            }
            if (Looper.myLooper() == Looper.getMainLooper()) stop.run() else mainHandler.post(stop)
        }
    }

    private class CompositeMediaSourceFactory(
        private val songId: String,
        private val song: MediaSource.Factory,
        private val local: MediaSource.Factory
    ) : MediaSource.Factory {
        override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory = apply {
            song.setDrmSessionManagerProvider(drmSessionManagerProvider)
            local.setDrmSessionManagerProvider(drmSessionManagerProvider)
        }

        override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory = apply {
            song.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
            local.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        }

        override fun getSupportedTypes(): IntArray =
            (song.supportedTypes.toSet() + local.supportedTypes.toSet()).toIntArray()

        override fun createMediaSource(mediaItem: MediaItem): MediaSource = when {
            mediaItem.mediaId == songId -> song.createMediaSource(mediaItem)
            else -> local.createMediaSource(mediaItem)
        }
    }

    private class CosineAudioFadeProcessor(private val lengthMs: Long) : BaseAudioProcessor() {
        private var sampleRate = 0
        private var channels = 0
        private var encoding = C.ENCODING_INVALID
        private var frame = 0L

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
                throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
            }
            sampleRate = inputAudioFormat.sampleRate
            channels = inputAudioFormat.channelCount
            encoding = inputAudioFormat.encoding
            return inputAudioFormat
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val input = inputBuffer.order(ByteOrder.nativeOrder())
            val sampleBytes = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
            val frameBytes = sampleBytes * channels.coerceAtLeast(1)
            val frames = input.remaining() / frameBytes
            val output = replaceOutputBuffer(frames * frameBytes)
            val fadeIn = (sampleRate * FadeInMs / 1000L).coerceAtLeast(1L)
            val fadeOut = (sampleRate * FadeOutMs / 1000L).coerceAtLeast(1L)
            val total = sampleRate * lengthMs / 1000L
            repeat(frames) {
                val linear = minOf(1f, frame.toFloat() / fadeIn, (total - frame).toFloat() / fadeOut).coerceIn(0f, 1f)
                val gain = if (linear >= 1f) 1f else 0.5f * (1f - cos(PI.toFloat() * linear))
                repeat(channels) {
                    if (encoding == C.ENCODING_PCM_FLOAT) {
                        output.putFloat(input.float * gain)
                    } else {
                        output.putShort((input.short * gain).toInt().toShort())
                    }
                }
                frame++
            }
            input.position(input.limit())
            output.flip()
        }

        override fun onFlush() {
            frame = 0L
        }
    }

    private class BackdropCompositorSettings(private val size: Size) : VideoCompositorSettings {
        private val hidden = StaticOverlaySettings.Builder().setAlphaScale(0f).build()
        private val shown = StaticOverlaySettings.Builder().build()

        override fun getOutputSize(inputSizes: List<Size>): Size = size

        override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings =
            if (inputId == 0) hidden else shown
    }

    private suspend fun resolveConcreteAudioUri(
        context: Context,
        song: SongItem?,
        forceRefresh: Boolean
    ): Uri? = withContext(Dispatchers.IO) {
        if (song == null) return@withContext null
        currentCoroutineContext().ensureActive()
        if (!forceRefresh) {
            SongDownloader.getDownloadedUri(context, song)?.let { return@withContext it }
            val path = song.path?.takeIf { it.isNotBlank() }
            if (path != null) {
                val uri = Uri.parse(path)
                if (uri.scheme in setOf("content", "file", "android.resource")) return@withContext uri
                if (path.startsWith('/') && File(path).isFile) return@withContext Uri.fromFile(File(path))
            }
        }
        val id = song.videoId?.takeIf { it.isNotBlank() }
        if (id == null) return@withContext song.contentUri.takeIf {
            it.scheme in setOf("content", "file", "android.resource")
        }
        if (PlaybackQolPreferences(context).offlineOnlyMode) return@withContext null
        if (forceRefresh) YouTubeMusic.invalidateStream(id)
        YouTubeMusic.getStreamUrl(id).getOrNull()?.takeIf { it.isNotBlank() }?.let(Uri::parse)
    }

    private suspend fun preloadFluidAssets(
        context: Context,
        song: SongItem?
    ): Pair<ExtractedPaletteColors, Bitmap?> {
        val model = song?.getArtworkModel(140) ?: return ExtractedPaletteColors.Default to null
        return runCatching {
            val req = ImageRequest.Builder(context)
                .data(model)
                .size(140)
                .allowHardware(false)
                .build()
            val drawable = context.imageLoader.execute(req).drawable
            val bmp = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                ?: return@runCatching ExtractedPaletteColors.Default to null
            val palette = PlayerColorExtractor.extractFromBitmap(song.videoId, bmp)
            val blurred = SeasonalShadersGlsl.prepareBlurredFluidCover(bmp)
            palette to blurred
        }.getOrElse { ExtractedPaletteColors.Default to null }
    }

    private fun exportDir(context: Context): File = File(context.cacheDir, "videos").apply { mkdirs() }

    private fun carrierImage(context: Context): File {
        val file = File(exportDir(context), "carrier.png")
        if (!file.exists()) {
            val black = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(AndroidColor.BLACK) }
            file.outputStream().use { black.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return file
    }

    private fun newTempExportFile(context: Context): File =
        File(exportDir(context), "export_${System.currentTimeMillis()}.mp4")

    private fun sweepStaleExports(context: Context) {
        val dir = exportDir(context)
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith("export_") && f.name.endsWith(".mp4")) {
                f.delete()
            }
        }
    }

    private suspend fun resolveReachableCanvasUri(
        context: Context,
        primaryUrl: String?,
        fallbackUrl: String?,
    ): String? {
        return ShareVideoBackgroundPolicy.firstUsableCanvas(
            primaryUrl, fallbackUrl, PlaybackQolPreferences(context).offlineOnlyMode
        ) { url -> ensureCachedCanvasUri(context, url) }
    }

    private suspend fun ensureCachedCanvasUri(context: Context, rawUrl: String): String? {
        if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) return rawUrl
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(rawUrl.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }
        val cached = File(exportDir(context), "canvas_$hash.mp4")
        if (cached.exists() && cached.length() > 1024L) {
            return Uri.fromFile(cached).toString()
        }
        val tmp = File.createTempFile("canvas-", ".tmp", exportDir(context))
        var connection: HttpURLConnection? = null
        return try {
            val conn = URL(rawUrl).openConnection() as? HttpURLConnection ?: return null
            connection = conn
            conn.connectTimeout = 8_000
            conn.readTimeout = 15_000
            if (!ShareVideoBackgroundPolicy.canReadCanvasResponse(conn.responseCode)) return null
            val job = currentCoroutineContext()
            conn.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        job.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (tmp.length() > 1024L && tmp.renameTo(cached)) Uri.fromFile(cached).toString() else null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: java.io.IOException) {
            null
        } finally {
            connection?.disconnect()
            tmp.delete()
        }
    }

    private fun saveMp4ToGalleryOrShare(context: Context, sourceMp4: File, fileName: String): Uri {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "$fileName.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Lumen")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Failed to create MediaStore video record")
            try {
                val out = resolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Failed to open MediaStore output stream")
                out.use { stream ->
                    FileInputStream(sourceMp4).use { input ->
                        input.copyTo(stream, 64 * 1024)
                    }
                }
                val clearPending = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                check(resolver.update(uri, clearPending, null, null) == 1) { "Could not publish lyric video" }
                return uri
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            val dir = exportDir(context)
            dir.listFiles()?.forEach { f ->
                if (f.name.startsWith("Lumen_Lyrics_") && f.name.endsWith(".mp4")) f.delete()
            }
            val dest = File(dir, "$fileName.mp4")
            sourceMp4.copyTo(dest, overwrite = true)
            return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
        }
    }
}
