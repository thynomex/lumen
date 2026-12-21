package com.lumen.audio.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.pageLeft
import androidx.compose.ui.semantics.pageRight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.canvas.CanvasTransitionStyle
import com.lumen.audio.ui.canvas.CanvasTransitionStyle.*

internal object ArtworkMotion {
    private val retreat = CubicBezierEasing(0.4f, 0f, 0.34f, 1f)
    private val settle = CubicBezierEasing(0.32f, 0f, 0.2f, 1f)
    private val deal = CubicBezierEasing(0.24f, 0.64f, 0.22f, 1f)

    fun timing(style: CanvasTransitionStyle) = when (style) {
        CROSSFADE -> tween<Float>(620, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
        PUSH -> tween<Float>(620, easing = CubicBezierEasing(0.40f, 0.02f, 0.20f, 1f))
        FLIP -> tween<Float>(820, easing = CubicBezierEasing(0.28f, 1.30f, 0.50f, 1f))
        SHUFFLE -> tween<Float>(980, easing = LinearEasing)
        SLIDE -> error("Slide follows the pager offset")
    }

    // Fractions of the 980 ms Shuffle timeline. The deck stays tilted as the cover lands.
    fun deckDepth(t: Float): Float = when {
        t < 0.44f -> retreat.transform(t / 0.44f)
        t <= 0.68f -> 1f
        else -> 1f - settle.transform((t - 0.68f) / 0.32f)
    }

    fun dealDistance(t: Float): Float = when {
        t <= 0.16f -> 1f
        t >= 0.64f -> 0f
        else -> 1f - deal.transform((t - 0.16f) / 0.48f)
    }

    fun swipeTarget(index: Int, count: Int, distanceDp: Float): Int? {
        if (index !in 0 until count) return null
        return when {
            distanceDp < -48f && index + 1 < count -> index + 1
            distanceDp > 48f && index > 0 -> index - 1
            else -> null
        }
    }
}

private fun Modifier.artworkSwipes(index: Int, count: Int, onSelect: (Int) -> Unit): Modifier =
    pointerInput(index, count, onSelect) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = { ArtworkMotion.swipeTarget(index, count, distance / density)?.let(onSelect) },
            onHorizontalDrag = { change, delta -> change.consume(); distance += delta }
        )
    }.semantics {
        if (index > 0) pageLeft { onSelect(index - 1); true }
        if (index < count - 1) pageRight { onSelect(index + 1); true }
    }

@Composable
internal fun TimedArtwork(
    song: SongItem,
    identity: String,
    style: CanvasTransitionStyle,
    index: Int,
    count: Int,
    allowSwipe: Boolean,
    onSelect: (Int) -> Unit,
    content: @Composable (SongItem, Boolean) -> Unit
) {
    val progress = remember { Animatable(1f) }
    var front by remember { mutableStateOf(0) }
    var previous by remember { mutableStateOf<SongItem?>(null, referentialEqualityPolicy()) }
    var displayed by remember { mutableStateOf(song, referentialEqualityPolicy()) }
    var displayedKey by remember { mutableStateOf(identity) }
    val changing = displayedKey != identity
    val moving = previous != null
    // A new selection cancels the old animation. Start from its destination, even on rapid skips.
    LaunchedEffect(identity) {
        if (!changing) return@LaunchedEffect
        progress.snapTo(0f)
        previous = displayed
        displayed = song
        displayedKey = identity
        front = 1 - front
        progress.animateTo(1f, ArtworkMotion.timing(style))
        previous = null
    }
    // Metadata can refresh in place without restarting a running animation.
    if (!changing && displayed !== song) SideEffect { displayed = song }

    val clip = if (style == CROSSFADE || style == PUSH) Modifier.clip(ArtworkShape) else Modifier
    val gestures = if (allowSwipe && index in 0 until count) Modifier.artworkSwipes(index, count, onSelect) else Modifier
    Box(Modifier.fillMaxSize().then(clip).then(gestures).graphicsLayer {
        cameraDistance = 16f * density
        val t = progress.value
        if (style == SHUFFLE && moving) {
            val depth = ArtworkMotion.deckDepth(t)
            scaleX = 1f - (1f - 900f / 1090f) * depth
            scaleY = scaleX
            rotationY = -15f * depth
        } else if (style == FLIP) {
            rotationY = 180f * (if (front == 1) t else 1f - t)
        }
    }) {
        for (face in 0..1) key(face) {
            val incoming = face == front
            val item = if (incoming) (if (changing) displayed else song) else previous
            if (item != null) {
                Box(Modifier.fillMaxSize().zIndex(if (incoming) 1f else 0f).graphicsLayer {
                    val t = progress.value
                    shape = ArtworkShape
                    shadowElevation = if (incoming && (!moving || style == SHUFFLE)) 10.dp.toPx() else 0f
                    if (style == FLIP) {
                        rotationY = face * 180f
                        alpha = if (incoming == (t >= 0.5f)) 1f else 0f
                    } else if (moving) when (style) {
                        CROSSFADE -> {
                            scaleX = if (incoming) 1f + 0.06f * (1f - t) else 1f - 0.03f * t
                            scaleY = scaleX
                            alpha = if (incoming) t else 1f
                        }
                        PUSH -> translationX = size.width * (if (incoming) 1.04f * (1f - t) else -0.34f * t)
                        SHUFFLE -> if (incoming) {
                            val distance = ArtworkMotion.dealDistance(t)
                            translationX = -1.24f * size.width * distance
                            translationY = -0.76f * size.height * distance
                            rotationZ = -10f * distance
                        }
                        else -> Unit
                    }
                }) {
                    content(item, incoming && !moving && !changing)
                    if (style == PUSH && moving && incoming) {
                        Box(Modifier.width(24.dp).fillMaxHeight().graphicsLayer {
                            alpha = 0.62f * ((1f - progress.value) / 0.1f).coerceIn(0f, 1f)
                        }.background(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent))))
                    }
                }
            }
        }
    }
}
