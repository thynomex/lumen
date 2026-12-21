package com.lumen.audio.ui.canvas

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.compose.ui.Alignment
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.sin

private data class CanvasItem(val artwork: Any?, val canvasUrl: String?)

@Composable
fun CanvasBackdropOverlay(
    artworkModel: Any?,
    canvasUrl: String?,
    paletteColors: List<Color>,
    transitionStyle: CanvasTransitionStyle,
    isVisible: Boolean,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    if (!isVisible) return
    val foreground = rememberCanvasForeground()
    if (!foreground) return
    val item = remember(artworkModel, canvasUrl) { CanvasItem(artworkModel, CanvasNetworkPolicy.url(canvasUrl)?.toString()) }
    var current by remember { mutableStateOf(item) }
    var outgoing by remember { mutableStateOf<CanvasItem?>(null) }
    val progress = remember { Animatable(1f) }
    val clock = remember { mutableLongStateOf(0L) }
    val animate = CanvasTransition.shouldAnimate(isVisible, isPlaying, foreground)
    LaunchedEffect(item, animate) {
        if (item != current) {
            outgoing = current
            current = item
            progress.snapTo(0f)
        }
        if (animate && outgoing != null) progress.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
        else progress.snapTo(1f)
        outgoing = null
    }
    // Only the fallback for missing artwork and live Canvas layers needs a frame clock.
    val animateGlow = animate && (current.artwork == null || current.canvasUrl != null)
    LaunchedEffect(animateGlow) {
        if (animateGlow) {
            var previous = 0L
            while (isActive) withFrameNanos { frame ->
                if (previous != 0L) clock.longValue += (frame - previous).coerceIn(0L, 100_000_000L)
                previous = frame
            }
        }
    }
    val colors = remember(paletteColors) {
        if (paletteColors.isEmpty()) listOf(Color(0xFF172338), Color(0xFF34455E), Color(0xFF242C42)) else paletteColors.take(4).toList()
    }
    val albumTint = remember(colors) {
        Brush.verticalGradient(listOf(
            colors.last().copy(alpha = 0.30f),
            colors.first().copy(alpha = 0.20f),
            colors.first().copy(alpha = 0.15f)
        ))
    }
    val glow = remember(colors) { colors.map { color -> Brush.radialGradient(listOf(color.copy(alpha = 0.42f), Color.Transparent), center = Offset.Zero, radius = 1f) } }
    Box(modifier.clipToBounds()) {
        outgoing?.let { previous ->
            CanvasArtwork(previous.artwork, Modifier.fillMaxSize().canvasTransition(transitionStyle, { progress.value }, false))
        }
        Box(Modifier.fillMaxSize().canvasTransition(transitionStyle, { progress.value }, true)) {
            CanvasArtwork(current.artwork, Modifier.fillMaxSize())
        }
        Canvas(Modifier.fillMaxSize()) {
            if (current.artwork != null && current.canvasUrl == null) {
                drawRect(Color.Black.copy(alpha = 0.48f))
                drawRect(albumTint)
                return@Canvas
            }
            val seconds = clock.longValue / 1_000_000_000.0
            if (current.artwork == null && current.canvasUrl == null) drawRect(colors[0])
            for (index in colors.indices) {
                val phase = seconds * 0.12f + index * 2.1f
                val center = Offset(size.width * (0.5f + 0.28f * sin(phase).toFloat()), size.height * (0.5f + 0.3f * cos(phase * 0.83f).toFloat()))
                val radius = size.maxDimension * 0.8f
                drawContext.canvas.save()
                drawContext.canvas.translate(center.x, center.y)
                drawContext.canvas.scale(radius, radius)
                drawCircle(brush = glow[index], radius = 1f, center = Offset.Zero)
                drawContext.canvas.restore()
            }
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.Black.copy(alpha = 0.56f),
                    0.35f to Color.Black.copy(alpha = 0.34f),
                    0.72f to Color.Black.copy(alpha = 0.48f),
                    1.0f to Color.Black.copy(alpha = 0.68f)
                )
            )
        }
    }
}

private fun Modifier.canvasTransition(style: CanvasTransitionStyle, progress: () -> Float, incoming: Boolean): Modifier = graphicsLayer {
    val value = progress()
    alpha = CanvasTransition.alpha(style, value, incoming)
    translationX = size.width * CanvasTransition.translation(style, value, incoming)
    rotationY = if (style == CanvasTransitionStyle.FLIP) CanvasTransition.rotation(style, value, incoming) else 0f
    rotationZ = if (style == CanvasTransitionStyle.SHUFFLE) CanvasTransition.rotation(style, value, incoming) else 0f
    scaleX = CanvasTransition.scale(style, value)
    scaleY = scaleX
    cameraDistance = 16f * density
    transformOrigin = TransformOrigin.Center
    clip = true
}

@Composable
private fun CanvasArtwork(model: Any?, modifier: Modifier) {
    val context = LocalContext.current
    val decodeSize = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 64 else 8
    val request = remember(context, model, decodeSize) {
        ImageRequest.Builder(context)
            .data(model)
            .crossfade(false)
            .size(decodeSize, decodeSize)
            .precision(coil.size.Precision.EXACT)
            .build()
    }
    val saturation = remember {
        androidx.compose.ui.graphics.ColorFilter.colorMatrix(
            androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(2f) }
        )
    }
    // Blur a small layer at roughly the same radius as the reference's 64 px bitmap.
    Box(modifier, contentAlignment = Alignment.Center) {
        AsyncImage(
            model = request, contentDescription = null,
            colorFilter = saturation, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(1f / 6f)
                .graphicsLayer { scaleX = 6f; scaleY = 6f }
                .blur(24.dp)
        )
    }
}

@Composable
internal fun rememberCanvasForeground(): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val power = remember(context) { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && power.isInteractive) }
    DisposableEffect(lifecycle, context) {
        fun refresh() { foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && power.isInteractive }
        val observer = LifecycleEventObserver { _, _ -> refresh() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { refresh() }
        }
        lifecycle.addObserver(observer)
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { lifecycle.removeObserver(observer); context.unregisterReceiver(receiver) }
    }
    return foreground
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun CanvasVideo(session: PlayerCanvas, captureBackdrop: Boolean, modifier: Modifier) {
    val url = session.url
    val context = LocalContext.current
    var failed by remember(session) { mutableStateOf(false) }
    var factory by remember(session) { mutableStateOf<androidx.media3.datasource.DataSource.Factory?>(null) }
    LaunchedEffect(session, context) {
        factory = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CanvasMediaCache.source(context, url, session.cacheOnly) }
    }
    val dataSource = factory ?: return
    if (failed) return
    val player = remember(context, session) {
        ExoPlayer.Builder(context)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(500, 3000, 100, 250).setTargetBufferBytes(4 * 1024 * 1024).build())
            .build().apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            }
    }
    var firstFrame by remember(player) { mutableStateOf(false) }
    DisposableEffect(player, url) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { firstFrame = true }
            override fun onPlayerError(error: PlaybackException) { failed = true }
        }
        player.addListener(listener)
        val source = DefaultMediaSourceFactory(dataSource)
            .createMediaSource(MediaItem.fromUri(url))
        player.setMediaSource(source)
        player.prepare()
        player.play()
        onDispose { player.removeListener(listener); player.clearVideoSurface(); player.release() }
    }
    androidx.compose.runtime.key(player) {
        // Keep the canvas on the GPU. BackdropOverlay uses the artwork/palette
        // fallback and does not consume video frames for CPU-side processing.
        AndroidView(factory = { view ->
            android.view.TextureView(view).also { texture ->
                texture.isOpaque = false
                player.setVideoTextureView(texture)
            }
        }, modifier = modifier.graphicsLayer { alpha = if (firstFrame) 1f else 0f })
    }
}
