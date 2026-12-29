package com.codetrio.spatialflow.ui.lockscreen

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import android.graphics.drawable.BitmapDrawable
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.viewmodel.LockScreenArtwork
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sin

// ---------------------------------------------------------------------------------------------
// Artwork
// ---------------------------------------------------------------------------------------------

@Immutable
private data class ArtFrame(val key: String?, val bitmap: ImageBitmap?)

/**
 * Square artwork that keeps the previous cover for a short grace period while the next one loads,
 * then falls back to a placeholder, so a slow load never leaves an old cover next to a new title.
 */
@Composable
fun LockScreenArtworkView(
    artwork: LockScreenArtwork?,
    size: Dp,
    corner: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
    val shape = remember(corner) { RoundedRectangle(corner, style = RoundedCornerStyle.Continuous) }
    var frame by remember { mutableStateOf(ArtFrame(null, null)) }

    LaunchedEffect(artwork?.key, sizePx) {
        val key = artwork?.key
        val model = artwork?.model
        if (model == null) {
            frame = ArtFrame(key, null)
            return@LaunchedEffect
        }
        val grace = launch {
            delay(ARTWORK_GRACE_MS)
            if (frame.key != key) frame = ArtFrame(key, null)
        }
        val result = context.imageLoader.execute(
            ImageRequest.Builder(context).data(model).size(sizePx).build()
        )
        grace.cancel()
        val bitmap = (result as? SuccessResult)?.drawable?.let { drawable ->
            ((drawable as? BitmapDrawable)?.bitmap ?: drawable.toBitmap(sizePx, sizePx)).asImageBitmap()
        }
        frame = ArtFrame(key, bitmap)
    }

    Box(
        modifier = modifier
            .size(size)
            .shadow(elevation = 14.dp, shape = shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .clickable(onClick = onClick, role = Role.Button, onClickLabel = stringResource(R.string.lock_screen_player_open_app))
    ) {
        Crossfade(targetState = frame, animationSpec = tween(durationMillis = 380), label = "lockArtwork") { shown ->
            val bitmap = shown.bitmap
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                ArtworkPlaceholder()
            }
        }
        // Hairline keeps dark covers separated from the smoked glass.
        Box(Modifier.fillMaxSize().border(0.75.dp, Color.White.copy(alpha = 0.08f), shape))
    }
}

@Composable
private fun ArtworkPlaceholder() {
    val palette = LocalLockScreenPalette.current.value
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(palette[LockScreenTone.PlaceholderTop], palette[LockScreenTone.PlaceholderBottom]))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = palette[LockScreenTone.AccentLight].copy(alpha = 0.55f),
            modifier = Modifier.fillMaxSize(0.34f),
        )
    }
}

private const val ARTWORK_GRACE_MS = 220L

// ---------------------------------------------------------------------------------------------
// Playback indicator
// ---------------------------------------------------------------------------------------------

private val WaveRestHeights = floatArrayOf(0.42f, 0.72f, 1f, 0.72f, 0.42f)
private val WaveFastRates = floatArrayOf(5.1f, 6.7f, 4.3f, 7.4f, 5.8f)
private val WaveSlowRates = floatArrayOf(2.3f, 3.1f, 2.7f, 1.9f, 3.5f)
private val WavePhases = floatArrayOf(0.0f, 1.7f, 3.1f, 4.4f, 2.2f)

/**
 * Five rounded bars. While playing they move on a ~30 fps clock that runs only when the screen is
 * resumed; on pause they ease back to their resting shape and the clock stops.
 */
@Composable
fun LockScreenWaveform(
    isPlaying: Boolean,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val animate = isPlaying && !reduceMotion
    val paletteState = LocalLockScreenPalette.current
    val motion = remember { Animatable(0f) }
    var timeSec by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(animate) {
        if (animate) {
            launch { motion.animateTo(1f, tween(durationMillis = 450)) }
            while (true) {
                withFrameNanos { timeSec = (it / 1_000_000L % 3_600_000L) / 1000f }
                delay(WAVE_FRAME_MS)
            }
        } else {
            motion.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow))
        }
    }

    Canvas(modifier = modifier.graphicsLayer()) {
        val bars = WaveRestHeights.size
        val barWidth = size.width / (bars * 2 - 1)
        val palette = paletteState.value
        val brush = Brush.verticalGradient(listOf(palette[LockScreenTone.WaveTop], palette[LockScreenTone.WaveBottom]))
        val m = motion.value
        val t = timeSec
        for (i in 0 until bars) {
            val live = 0.32f + 0.68f * (0.5f + 0.27f * sin(t * WaveFastRates[i] + WavePhases[i]) +
                0.23f * sin(t * WaveSlowRates[i] + WavePhases[i] * 0.5f))
            val fraction = WaveRestHeights[i] * (1f - m) + live.coerceIn(0.2f, 1f) * m
            val h = (size.height * fraction).coerceAtLeast(barWidth)
            drawRoundRect(
                brush = brush,
                topLeft = Offset(i * barWidth * 2f, (size.height - h) / 2f),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}

private const val WAVE_FRAME_MS = 26L

// ---------------------------------------------------------------------------------------------
// Audio output chip
// ---------------------------------------------------------------------------------------------

/** Translucent capsule with a reflective edge. Drawn locally to avoid a second backdrop pass. */
@Composable
fun LockScreenOutputChip(
    label: String,
    icon: ImageVector,
    height: Dp,
    textSize: TextUnit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(if (pressed) 0.95f else 1f, PressSpring, label = "chipPress")
    val description = stringResource(R.string.lock_screen_player_output_description, label)
    val palette = LocalLockScreenPalette.current.value
    val contentColor = palette[LockScreenTone.Icon]

    Row(
        modifier = modifier
            .height(height)
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .clip(Capsule())
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = if (pressed) 0.16f else 0.10f), Color.White.copy(alpha = 0.035f))
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.46f),
                    0.45f to Color.White.copy(alpha = 0.14f),
                    1f to palette[LockScreenTone.RimTint].copy(alpha = 0.30f),
                ),
                shape = Capsule(),
            )
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(start = height * 0.42f, end = height * 0.46f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(height * 0.44f),
        )
        Spacer(Modifier.width(height * 0.24f))
        Text(
            text = label,
            style = TextStyle(fontSize = textSize, fontWeight = FontWeight.Medium, color = contentColor),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal val PressSpring = spring<Float>(dampingRatio = 0.62f, stiffness = 520f)

// ---------------------------------------------------------------------------------------------
// Primary play / pause button
// ---------------------------------------------------------------------------------------------

/**
 * Smoked-glass rounded square with a tinted rim, a soft outer glow and a glowing glyph that morphs
 * between pause bars and a play triangle. While buffering, a short light runs along the rim.
 */
@Composable
fun LockScreenPlayButton(
    showPause: Boolean,
    isBuffering: Boolean,
    enabled: Boolean,
    reduceMotion: Boolean,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(if (pressed) 0.93f else 1f, PressSpring, label = "playPress")
    val pressLight by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "playPressLight")
    val morph by animateFloatAsState(
        targetValue = if (showPause) 0f else 1f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 620f),
        label = "playGlyph",
    )
    val bufferingAlpha by animateFloatAsState(if (isBuffering) 1f else 0f, tween(260), label = "playBuffering")
    val runner = remember { Animatable(0f) }
    LaunchedEffect(isBuffering, reduceMotion) {
        if (isBuffering && !reduceMotion) {
            while (true) {
                runner.snapTo(0f)
                runner.animateTo(1f, tween(durationMillis = 1400, easing = { it }))
            }
        }
    }
    val label = stringResource(if (showPause) R.string.lock_screen_player_pause else R.string.lock_screen_player_play)
    val glyphPath = remember { Path() }
    val paletteState = LocalLockScreenPalette.current
    val haloPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (enabled) 1f else 0.45f
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            )
            .semantics { contentDescription = label }
            .drawWithCache {
                val side = this.size.minDimension
                val corner = side * PLAY_CORNER_FRACTION
                val outline = Path().apply {
                    addOutline(
                        RoundedRectangle(corner.toDp(), style = RoundedCornerStyle.Continuous)
                            .createOutline(this@drawWithCache.size, layoutDirection, this@drawWithCache)
                    )
                }
                val rimWidth = 1.2.dp.toPx()
                val measure = PathMeasure().apply { setPath(outline, true) }
                val runnerPath = Path()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    haloPaint.maskFilter = BlurMaskFilter(side * 0.14f, BlurMaskFilter.Blur.NORMAL)
                }
                onDrawBehind {
                    val palette = paletteState.value
                    drawPlayButtonBody(outline, corner, rimWidth, palette, pressLight, haloPaint)
                    if (bufferingAlpha > 0.01f) {
                        drawRimRunner(measure, runnerPath, runner.value, rimWidth * 1.8f, palette[LockScreenTone.AccentLight], bufferingAlpha)
                    }
                    drawPlayPauseGlyph(glyphPath, side * 0.28f, morph, palette)
                }
            }
    )
}

private const val PLAY_CORNER_FRACTION = 0.28f

private fun DrawScope.drawPlayButtonBody(
    outline: Path,
    corner: Float,
    rimWidth: Float,
    palette: LockScreenPalette,
    pressLight: Float,
    haloPaint: android.graphics.Paint,
) {
    val side = size.minDimension
    val halo = palette[LockScreenTone.Halo]
    // Outer glow that hugs the shape, slightly heavier toward the lower right.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        haloPaint.color = halo.copy(alpha = 0.34f).toArgb()
        val shift = side * 0.03f
        drawIntoCanvas {
            it.nativeCanvas.drawRoundRect(shift, shift, size.width + shift, size.height + shift, corner, corner, haloPaint)
        }
    } else {
        drawCircle(
            brush = Brush.radialGradient(
                0f to halo.copy(alpha = 0.30f),
                0.7f to halo.copy(alpha = 0.12f),
                1f to Color.Transparent,
                center = center,
                radius = side * 0.85f,
            ),
            radius = side * 0.85f,
        )
    }
    // Smoked body: a gray-tinted top deepening into the accent at the bottom.
    drawPath(
        outline,
        Brush.verticalGradient(listOf(palette[LockScreenTone.ButtonFillTop], palette[LockScreenTone.ButtonFillBottom])),
        alpha = 0.94f,
    )
    drawPath(
        outline,
        Brush.radialGradient(
            0f to Color.White.copy(alpha = 0.07f + 0.06f * pressLight),
            1f to Color.Transparent,
            center = Offset(size.width * 0.22f, size.height * 0.16f),
            radius = side * 0.9f,
        ),
    )
    // Light pooled around the glyph.
    drawPath(
        outline,
        Brush.radialGradient(
            0f to palette[LockScreenTone.ButtonGlyphGlow],
            0.45f to palette[LockScreenTone.ButtonGlyphGlow].copy(alpha = 0.55f),
            1f to Color.Transparent,
            center = Offset(center.x + side * 0.02f, center.y),
            radius = side * 0.36f,
        ),
    )
    // Rim: pale on the lit upper left, saturated toward the lower right.
    drawPath(
        outline,
        Brush.linearGradient(
            0f to palette[LockScreenTone.ButtonRimLight].copy(alpha = 0.95f),
            0.5f to palette[LockScreenTone.ButtonRimLight].copy(alpha = 0.6f),
            1f to palette[LockScreenTone.ButtonRimDeep],
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        ),
        style = Stroke(width = rimWidth),
    )
}

/** A short light that runs along the rim while the stream buffers. */
private fun DrawScope.drawRimRunner(measure: PathMeasure, dst: Path, phase: Float, width: Float, color: Color, alpha: Float) {
    val length = measure.length
    if (length <= 0f) return
    val start = phase * length
    val end = start + length * 0.2f
    dst.reset()
    measure.getSegment(start, minOf(end, length), dst, true)
    if (end > length) measure.getSegment(0f, end - length, dst, true)
    drawPath(dst, color, alpha = 0.9f * alpha, style = Stroke(width = width, cap = StrokeCap.Round))
}

/**
 * Pause bars (morph = 0) to play triangle (morph = 1). Each bar maps to one half of the triangle;
 * the fill plus a round-joined stroke rounds the outer corners without notching the seam.
 */
private fun DrawScope.drawPlayPauseGlyph(path: Path, extent: Float, morph: Float, palette: LockScreenPalette) {
    val h = extent * 0.5f
    val cx = center.x
    val cy = center.y
    fun lx(a: Float, b: Float) = a + (b - a) * morph
    val left = -0.74f * h
    val right = 1.06f * h
    val mid = (left + right) / 2f
    val half = 1.04f * h
    // Left bar -> left half of the triangle.
    val barTop = -1.02f * h
    val barBottom = 1.02f * h
    // Inset by half the rounding stroke so the drawn bars match the mockup's width and gap.
    val barInner = 0.36f * h
    val barOuter = 0.89f * h
    val l = floatArrayOf(
        lx(-barOuter, left), lx(barTop, -half),
        lx(-barInner, mid), lx(barTop, -half / 2f),
        lx(-barInner, mid), lx(barBottom, half / 2f),
        lx(-barOuter, left), lx(barBottom, half),
    )
    // Right bar -> right half of the triangle (its right edge collapses to the tip).
    val rr = floatArrayOf(
        lx(barInner, mid), lx(barTop, -half / 2f),
        lx(barOuter, right), lx(barTop, 0f),
        lx(barOuter, right), lx(barBottom, 0f),
        lx(barInner, mid), lx(barBottom, half / 2f),
    )
    path.reset()
    for (quad in arrayOf(l, rr)) {
        path.moveTo(cx + quad[0], cy + quad[1])
        path.lineTo(cx + quad[2], cy + quad[3])
        path.lineTo(cx + quad[4], cy + quad[5])
        path.lineTo(cx + quad[6], cy + quad[7])
        path.close()
    }
    val glyph = palette[LockScreenTone.ButtonGlyph]
    val brush = Brush.verticalGradient(
        listOf(glyph, lerp(glyph, palette[LockScreenTone.AccentLight], 0.3f)),
        startY = cy - half,
        endY = cy + half,
    )
    drawPath(path, brush)
    drawPath(path, brush, style = Stroke(width = h * 0.16f, join = StrokeJoin.Round))
}

// ---------------------------------------------------------------------------------------------
// Transport buttons
// ---------------------------------------------------------------------------------------------

@Composable
fun LockScreenIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    iconSize: Dp,
    touchSize: Dp,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    stateDescription: String? = null,
    iconScale: () -> Float = { 1f },
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(if (pressed) 0.86f else 1f, PressSpring, label = "iconPress")
    val pressGlow by animateFloatAsState(if (pressed) 1f else 0f, tween(140), label = "iconGlow")

    Box(
        modifier = modifier
            .size(touchSize)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                this.contentDescription = contentDescription
                if (stateDescription != null) this.stateDescription = stateDescription
            }
            .drawBehind {
                if (pressGlow > 0.01f) {
                    drawCircle(Color.White.copy(alpha = 0.08f * pressGlow), radius = size.minDimension * 0.42f)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else tint.copy(alpha = tint.alpha * 0.4f),
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer {
                    val s = pressScale * iconScale()
                    scaleX = s
                    scaleY = s
                },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Seek bar
// ---------------------------------------------------------------------------------------------

/**
 * Thin seek track with a gradient fill, a luminous thumb and timestamps below each end.
 * Progress is read only in the draw phase; the elapsed label recomposes at most once per second.
 */
@Composable
fun LockScreenSeekSection(
    positionState: State<Long>,
    durationMs: Long,
    enabled: Boolean,
    metrics: LockScreenMetrics,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seekState = remember { LockScreenSeekState() }
    var version by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    val duration by rememberUpdatedState(durationMs)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val thumbScale by animateFloatAsState(if (dragging) 1.35f else 1f, PressSpring, label = "thumbScale")

    fun fraction(): Float {
        @Suppress("UNUSED_EXPRESSION") version
        return seekState.displayFraction(positionState.value, duration, android.os.SystemClock.elapsedRealtime())
    }

    val elapsedText by remember {
        derivedStateOf { formatLockScreenTime((fraction() * duration).toLong()) }
    }
    val durationText = if (durationMs > 0L) formatLockScreenTime(durationMs) else "--:--"
    val seekLabel = stringResource(R.string.lock_screen_player_seek)
    val positionLabel = stringResource(R.string.lock_screen_player_position, elapsedText, durationText)

    val thickness = metrics.seekThickness
    val thumbRadius = metrics.thumbRadius
    val paletteState = LocalLockScreenPalette.current
    val timeStyle = TextStyle(
        fontSize = metrics.timeSize,
        color = paletteState.value[LockScreenTone.Time],
        fontFeatureSettings = "tnum",
    )

    Layout(
        modifier = modifier,
        content = {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(metrics.touchSize)
                    .graphicsLayer()
                    .semantics {
                        contentDescription = seekLabel
                        stateDescription = positionLabel
                        progressBarRangeInfo = ProgressBarRangeInfo(fraction(), 0f..1f)
                        if (enabled) {
                            setProgress { target ->
                                if (duration <= 0L) return@setProgress false
                                latestOnSeek((target.coerceIn(0f, 1f) * duration).toLong())
                                true
                            }
                        }
                    }
                    .pointerInput(enabled) {
                        if (!enabled) return@pointerInput
                        detectTapGestures { offset ->
                            seekState.startDrag(offset.x / size.width)
                            seekState.endDrag(duration, android.os.SystemClock.elapsedRealtime())?.let(latestOnSeek)
                            version++
                        }
                    }
                    .pointerInput(enabled) {
                        if (!enabled) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                seekState.startDrag(offset.x / size.width)
                                dragging = true
                                version++
                            },
                            onDragEnd = {
                                seekState.endDrag(duration, android.os.SystemClock.elapsedRealtime())?.let(latestOnSeek)
                                dragging = false
                                version++
                            },
                            onDragCancel = {
                                seekState.cancelDrag()
                                dragging = false
                                version++
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                seekState.drag(change.position.x / size.width)
                                version++
                            },
                        )
                    }
            ) {
                drawSeekTrack(
                    palette = paletteState.value,
                    fraction = fraction(),
                    thicknessPx = thickness.toPx(),
                    thumbRadiusPx = thumbRadius.toPx() * thumbScale,
                    enabled = enabled,
                )
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(text = elapsedText, style = timeStyle, maxLines = 1)
                Spacer(Modifier.weight(1f))
                Text(text = durationText, style = timeStyle, maxLines = 1)
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val track = measurables[0].measure(constraints.copy(minHeight = 0))
        val labels = measurables[1].measure(constraints.copy(minHeight = 0, maxHeight = constraints.maxHeight))
        val labelTop = (track.height / 2f + metrics.timeOffset.toPx() - labels.height / 2f).roundToInt()
            .coerceAtLeast(track.height / 2 + thumbRadius.roundToPx())
        val height = maxOf(track.height, labelTop + labels.height)
        layout(width, height) {
            track.placeRelative(0, 0)
            labels.placeRelative(0, labelTop)
        }
    }
}

private fun DrawScope.drawSeekTrack(
    palette: LockScreenPalette,
    fraction: Float,
    thicknessPx: Float,
    thumbRadiusPx: Float,
    enabled: Boolean,
) {
    val y = size.height / 2f
    val x = (size.width * fraction).coerceIn(0f, size.width)
    val alpha = if (enabled) 1f else 0.45f
    drawLine(
        color = palette[LockScreenTone.SeekInactive].copy(alpha = alpha),
        start = Offset(0f, y),
        end = Offset(size.width, y),
        strokeWidth = thicknessPx,
        cap = StrokeCap.Round,
    )
    if (x > 0.5f) {
        drawLine(
            color = palette[LockScreenTone.SeekActive].copy(alpha = alpha),
            start = Offset(0f, y),
            end = Offset(x, y),
            strokeWidth = thicknessPx,
            cap = StrokeCap.Round,
        )
    }
    if (!enabled) return
    val thumb = Offset(x, y)
    // A faint contact shadow keeps the flat thumb readable over the fill.
    drawCircle(Color.Black.copy(alpha = 0.22f), radius = thumbRadiusPx + 1.dp.toPx(), center = thumb)
    drawCircle(palette[LockScreenTone.SeekThumb], radius = thumbRadiusPx, center = thumb)
}

// ---------------------------------------------------------------------------------------------
// Notices
// ---------------------------------------------------------------------------------------------

/** A short message for the user. Identity equality lets the same text show again. */
class LockScreenNotice(@StringRes val text: Int)

/** Glass capsule that shows [notice] for a few seconds and is announced by TalkBack. */
@Composable
fun LockScreenNoticePill(
    notice: LockScreenNotice?,
    onDismiss: () -> Unit,
    textSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var lastText by remember { mutableIntStateOf(0) }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        lastText = notice.text
        delay(NOTICE_DURATION_MS)
        currentOnDismiss()
    }
    val palette = LocalLockScreenPalette.current.value
    AnimatedVisibility(
        visible = notice != null,
        enter = fadeIn(tween(220)) + slideInVertically(spring(dampingRatio = 0.85f, stiffness = 420f)) { -it / 3 },
        exit = fadeOut(tween(180)),
        modifier = modifier,
    ) {
        if (lastText != 0) {
            Text(
                text = stringResource(lastText),
                style = TextStyle(fontSize = textSize, fontWeight = FontWeight.Medium, color = palette[LockScreenTone.Icon]),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .clip(Capsule())
                    .background(Color.White.copy(alpha = 0.09f))
                    .border(0.75.dp, Color.White.copy(alpha = 0.18f), Capsule())
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            )
        }
    }
}

private const val NOTICE_DURATION_MS = 2600L

/** Takes no space and places the content centered just below the parent's bottom edge. */
internal fun Modifier.hangBelow(gap: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(0, 0) { placeable.place(-placeable.width / 2, gap.roundToPx()) }
}

/** Shuffle and favorite change state with a short spring pop. */
@Composable
fun rememberTogglePop(state: Boolean, reduceMotion: Boolean): () -> Float {
    val pop = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (state != previous) {
            previous = state
            if (!reduceMotion) {
                pop.snapTo(0.78f)
                pop.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 520f))
            }
        }
    }
    return { pop.value }
}
