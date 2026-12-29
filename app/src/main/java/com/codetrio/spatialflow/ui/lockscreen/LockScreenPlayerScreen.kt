package com.codetrio.spatialflow.ui.lockscreen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.service.cast.CastManager
import com.codetrio.spatialflow.ui.animation.AppMotion
import com.codetrio.spatialflow.ui.components.LiquidGlassConfig
import com.codetrio.spatialflow.ui.components.rememberLiquidGlassSettings
import com.codetrio.spatialflow.ui.components.rememberSpatialLiquidGlassModifier
import com.codetrio.spatialflow.ui.components.rememberThrottledBackdrop
import com.codetrio.spatialflow.ui.components.throttledLayerBackdrop
import com.codetrio.spatialflow.ui.player.AudioOutputType
import com.codetrio.spatialflow.ui.player.rememberAudioOutputDevice
import com.codetrio.spatialflow.viewmodel.LockScreenPlayerUiState
import com.codetrio.spatialflow.viewmodel.LockScreenPlayerViewModel
import com.codetrio.spatialflow.viewmodel.LockScreenTrack
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle
import com.shashwat.liquidass.Backdrop
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * Neutral smoked glass body with enough transparency to show the diffused light behind it. The
 * artwork tint is a separate wash drawn on top, so palette changes never rebuild the glass effect.
 */
private val PanelSmoke = Color(0xFF0A0A0F).copy(alpha = 0.62f)

/** Opaque-leaning body for devices without backdrop shaders (API < 31). */
private val PanelSmokeFallback = Color(0xFF0F0F14).copy(alpha = 0.78f)

@Immutable
private class LockScreenActions(
    val onPlayPause: () -> Unit,
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onSeek: (Long) -> Unit,
    val onShuffle: () -> Unit,
    val onFavorite: () -> Unit,
    val onOutput: () -> Unit,
    val onOpenApp: () -> Unit,
)

@Composable
fun LockScreenPlayerScreen(
    viewModel: LockScreenPlayerViewModel,
    exitRequested: Boolean,
    onExitFinished: () -> Unit,
    onOpenApp: () -> Unit,
    onOutputClick: () -> Unit,
    notice: LockScreenNotice?,
    onNoticeDismissed: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val palette by viewModel.ambientPalette.collectAsStateWithLifecycle()
    // Collected here but read only inside the seek bar, so progress never recomposes the screen.
    val positionState = viewModel.positionMs.collectAsStateWithLifecycle(initialValue = 0L)
    val reduceMotion = AppMotion.durationScale.scaleFactor == 0f
    val targetPalette = remember(palette) { lockScreenPaletteFrom(palette) }
    val animatedPalette = rememberAnimatedLockScreenPalette(targetPalette, animate = !reduceMotion)
    val backdrop = rememberThrottledBackdrop(LockScreenBaseBottom)
    var panelBounds by remember { mutableStateOf<Rect?>(null) }

    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 170f))
    }
    LaunchedEffect(exitRequested) {
        if (exitRequested) {
            entrance.animateTo(0f, tween(durationMillis = 200, easing = FastOutLinearInEasing))
            onExitFinished()
        }
    }

    val actions = remember(viewModel, onOpenApp, onOutputClick) {
        LockScreenActions(
            onPlayPause = viewModel::togglePlayPause,
            onPrevious = viewModel::skipPrevious,
            onNext = viewModel::skipNext,
            onSeek = viewModel::seekTo,
            onShuffle = viewModel::toggleShuffle,
            onFavorite = viewModel::toggleFavorite,
            onOutput = onOutputClick,
            onOpenApp = onOpenApp,
        )
    }

    CompositionLocalProvider(LocalLockScreenPalette provides animatedPalette) {
    Box(modifier = Modifier.fillMaxSize().background(LockScreenBaseBottom)) {
        LockScreenAmbientBackground(
            panelBounds = { panelBounds },
            haloAlpha = { entrance.value },
            modifier = Modifier.fillMaxSize().throttledLayerBackdrop(backdrop),
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            val metrics = remember(maxWidth, maxHeight) { lockScreenMetrics(maxWidth, maxHeight) }
            val arrangement = remember(metrics) {
                WeightedGapsArrangement(metrics.gapTopWeight, metrics.gapMiddleWeight, metrics.gapBottomWeight)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = arrangement,
            ) {
                LockScreenClock(
                    size = metrics.clockSize,
                    modifier = Modifier.graphicsLayer {
                        alpha = entrance.value
                        translationY = (1f - entrance.value) * -12.dp.toPx()
                    },
                )
                Box(
                    modifier = Modifier
                        .padding(top = metrics.minClockGap)
                        .onGloballyPositioned { panelBounds = it.boundsInRoot() }
                        .graphicsLayer {
                            val e = entrance.value
                            alpha = e
                            val scale = 0.94f + 0.06f * e
                            scaleX = scale
                            scaleY = scale
                            translationY = (1f - e) * 22.dp.toPx()
                        },
                ) {
                    LockScreenGlassPanel(
                        uiState = uiState,
                        positionState = positionState,
                        backdrop = backdrop,
                        metrics = metrics,
                        reduceMotion = reduceMotion,
                        actions = actions,
                    )
                    // System toasts are hidden over the keyguard, so short notices hang below the panel.
                    LockScreenNoticePill(
                        notice = notice,
                        onDismiss = onNoticeDismissed,
                        textSize = metrics.chipTextSize,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .hangBelow(14.dp),
                    )
                }
            }
        }
    }
    }
}

/** Distributes free height by weight before the clock, between clock and panel, and after it. */
private class WeightedGapsArrangement(
    private val top: Float,
    private val middle: Float,
    private val bottom: Float,
) : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val free = (totalSize - sizes.sum()).coerceAtLeast(0).toFloat()
        val total = (top + middle + bottom).coerceAtLeast(0.001f)
        val before = floatArrayOf(top, middle)
        var y = 0f
        sizes.forEachIndexed { index, itemSize ->
            y += free * (before.getOrElse(index) { 0f } / total)
            outPositions[index] = y.roundToInt()
            y += itemSize
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Clock
// ---------------------------------------------------------------------------------------------

/**
 * The occluded keyguard hides the system clock, so the player shows the time itself. It follows the
 * system 12/24-hour setting and updates on the minute tick only while the screen is started.
 */
@Composable
private fun LockScreenClock(size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleStartEffect(context) {
        now = System.currentTimeMillis()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                now = System.currentTimeMillis()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onStopOrDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    val is24Hour = DateFormat.is24HourFormat(context)
    val time = remember(now, is24Hour) {
        LocalTime.now().format(DateTimeFormatter.ofPattern(if (is24Hour) "H:mm" else "h:mm"))
    }
    val fontSize = with(LocalDensity.current) { size.toSp() }
    val palette = LocalLockScreenPalette.current.value
    Text(
        // Four-per-em spaces open up the colon like the reference without changing what TalkBack reads.
        text = time.replace(":", "\u2005:\u2005"),
        style = TextStyle(
            fontSize = fontSize,
            lineHeight = fontSize * 1.08f,
            fontWeight = FontWeight.Normal,
            letterSpacing = (-0.01).em,
            brush = Brush.verticalGradient(listOf(palette[LockScreenTone.ClockTop], palette[LockScreenTone.ClockBottom])),
        ),
        maxLines = 1,
        modifier = modifier.semantics { contentDescription = time },
    )
}

// ---------------------------------------------------------------------------------------------
// Glass panel
// ---------------------------------------------------------------------------------------------

@Composable
private fun LockScreenGlassPanel(
    uiState: LockScreenPlayerUiState,
    positionState: State<Long>,
    backdrop: Backdrop,
    metrics: LockScreenMetrics,
    reduceMotion: Boolean,
    actions: LockScreenActions,
    modifier: Modifier = Modifier,
) {
    val shape = remember(metrics.cornerRadius) {
        RoundedRectangle(metrics.cornerRadius, style = RoundedCornerStyle.Continuous)
    }
    val baseSettings = rememberLiquidGlassSettings()
    // Keep the user's optics and performance limits; only guarantee enough blur for a smoked face.
    val settings = remember(baseSettings) {
        baseSettings.copy(blurRadiusDp = maxOf(baseSettings.blurRadiusDp, 12f))
    }
    val config = remember(shape) {
        LiquidGlassConfig(
            glassBodyColor = PanelSmoke,
            tintColor = Color.White.copy(alpha = 0.04f),
            contentColor = Color.White,
            shape = shape,
            borderBrush = null,
        )
    }
    val optics = rememberSpatialLiquidGlassModifier(
        backdrop = backdrop,
        hazeState = null,
        shape = shape,
        config = config,
        settings = settings,
        isDark = true,
        surfaceColorOverride = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) null else PanelSmokeFallback,
        // The global glass defaults boost saturation; a smoked panel keeps the light behind it muted.
        saturationMultiplier = 0.55f,
    )
    val rimWidth = with(LocalDensity.current) { 1.1.dp.toPx() }
    val paletteState = LocalLockScreenPalette.current

    Column(
        modifier = modifier
            .width(metrics.panelWidth)
            .then(optics)
            .drawWithContent {
                val palette = paletteState.value
                drawRect(palette[LockScreenTone.PanelWash].copy(alpha = 0.30f))
                // Soft reflection from the upper left and tinted light rising from below.
                drawRect(
                    Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.06f),
                        0.42f to Color.Transparent,
                        start = Offset.Zero,
                        end = Offset(size.width * 0.5f, size.height),
                    )
                )
                drawRect(
                    Brush.radialGradient(
                        0f to palette[LockScreenTone.PanelLight].copy(alpha = 0.09f),
                        1f to Color.Transparent,
                        center = Offset(size.width * 0.5f, size.height * 1.05f),
                        radius = size.width * 0.62f,
                    )
                )
                drawContent()
                // Thin directional rim, brightest along the top edge.
                inset(rimWidth / 2f) {
                    drawOutline(
                        outline = shape.createOutline(size, layoutDirection, this),
                        brush = Brush.linearGradient(
                            0f to Color.White.copy(alpha = 0.36f),
                            0.4f to Color.White.copy(alpha = 0.15f),
                            1f to palette[LockScreenTone.RimTint].copy(alpha = 0.24f),
                            start = Offset.Zero,
                            end = Offset(size.width * 0.35f, size.height),
                        ),
                        style = Stroke(width = rimWidth),
                    )
                }
            }
    ) {
        PanelTopSection(uiState, metrics, reduceMotion, actions)
        Spacer(Modifier.height(metrics.rowGap))
        PanelTransportRow(uiState, positionState, metrics, reduceMotion, actions)
        Spacer(Modifier.height(metrics.padBottom))
    }
}

@Composable
private fun PanelTopSection(
    uiState: LockScreenPlayerUiState,
    metrics: LockScreenMetrics,
    reduceMotion: Boolean,
    actions: LockScreenActions,
) {
    Row(
        modifier = Modifier.padding(start = metrics.padStart, top = metrics.padTop, end = metrics.padEnd),
        verticalAlignment = Alignment.Top,
    ) {
        LockScreenArtworkView(
            artwork = uiState.track?.artwork,
            size = metrics.artSize,
            corner = metrics.artCorner,
            onClick = actions.onOpenApp,
        )
        Spacer(Modifier.width(metrics.artGap))
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = metrics.artSize),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(metrics.chipHeight)
            ) {
                LockScreenWaveform(
                    isPlaying = uiState.isPlaying,
                    reduceMotion = reduceMotion,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(metrics.waveWidth, metrics.waveHeight),
                )
                val output = rememberOutputLabel()
                LockScreenOutputChip(
                    label = output.label,
                    icon = output.icon,
                    height = metrics.chipHeight,
                    textSize = metrics.chipTextSize,
                    onClick = actions.onOutput,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .widthIn(max = (maxWidth - metrics.waveWidth - 12.dp).coerceAtLeast(metrics.chipHeight)),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = metrics.playBottomGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackText(
                    track = uiState.track,
                    metrics = metrics,
                    onClick = actions.onOpenApp,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(metrics.textToPlayGap))
                LockScreenPlayButton(
                    showPause = uiState.showPause,
                    isBuffering = uiState.isBuffering,
                    enabled = uiState.canPlayPause,
                    reduceMotion = reduceMotion,
                    size = metrics.playSize,
                    onClick = actions.onPlayPause,
                )
            }
        }
    }
}

@Composable
private fun TrackText(
    track: LockScreenTrack?,
    metrics: LockScreenMetrics,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLockScreenPalette.current.value
    val titleStyle = TextStyle(
        fontSize = metrics.titleSize,
        lineHeight = metrics.titleSize * 1.18f,
        fontWeight = FontWeight.SemiBold,
        color = palette[LockScreenTone.Title],
    )
    val artistStyle = TextStyle(
        fontSize = metrics.artistSize,
        lineHeight = metrics.artistSize * 1.2f,
        fontWeight = FontWeight.Normal,
        color = palette[LockScreenTone.Artist],
    )
    val fallbackTitle = stringResource(R.string.lock_screen_player_nothing_playing)
    val untitled = stringResource(R.string.app_name)
    AnimatedContent(
        targetState = track,
        contentKey = { it?.key },
        transitionSpec = {
            (fadeIn(tween(durationMillis = 280, delayMillis = 60)) +
                slideInVertically(spring(dampingRatio = 0.9f, stiffness = 380f)) { it / 5 }) togetherWith
                fadeOut(tween(durationMillis = 140)) using SizeTransform(clip = false)
        },
        label = "lockTrackText",
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClickLabel = stringResource(R.string.lock_screen_player_open_app),
            onClick = onClick,
        ),
    ) { shown ->
        Column {
            Text(
                text = when {
                    shown == null -> fallbackTitle
                    shown.title.isBlank() -> untitled
                    else -> shown.title
                },
                style = titleStyle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (shown != null && shown.artist.isNotBlank()) {
                Spacer(Modifier.height(metrics.titleArtistGap))
                Text(
                    text = shown.artist,
                    style = artistStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Previous | seek bar | next | shuffle | favorite, aligned to the reference's icon centers. */
@Composable
private fun PanelTransportRow(
    uiState: LockScreenPlayerUiState,
    positionState: State<Long>,
    metrics: LockScreenMetrics,
    reduceMotion: Boolean,
    actions: LockScreenActions,
) {
    val palette = LocalLockScreenPalette.current.value
    val iconTint = palette[LockScreenTone.Icon]
    val shuffleOn by animateFloatAsState(
        targetValue = if (uiState.shuffleEnabled) 1f else 0f,
        animationSpec = tween(220),
        label = "shuffleTint",
    )
    val shuffleTint = lerp(iconTint.copy(alpha = 0.5f), palette[LockScreenTone.AccentLight], shuffleOn)
    val shufflePop = rememberTogglePop(uiState.shuffleEnabled, reduceMotion)
    val favoritePop = rememberTogglePop(uiState.isFavorite, reduceMotion)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = metrics.rowPadStart, end = metrics.rowPadEnd),
        verticalAlignment = Alignment.Top,
    ) {
        LockScreenIconButton(
            icon = Icons.Outlined.SkipPrevious,
            contentDescription = stringResource(R.string.lock_screen_player_previous),
            tint = iconTint,
            iconSize = metrics.iconSize,
            touchSize = metrics.touchSize,
            enabled = uiState.canSkipPrevious,
            onClick = actions.onPrevious,
        )
        Spacer(Modifier.width(metrics.prevToSeekGap))
        LockScreenSeekSection(
            positionState = positionState,
            durationMs = uiState.durationMs,
            enabled = uiState.canSeek,
            metrics = metrics,
            onSeek = actions.onSeek,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(metrics.seekToNextGap))
        LockScreenIconButton(
            icon = Icons.Outlined.SkipNext,
            contentDescription = stringResource(R.string.lock_screen_player_next),
            tint = iconTint,
            iconSize = metrics.iconSize,
            touchSize = metrics.touchSize,
            enabled = uiState.canSkipNext,
            onClick = actions.onNext,
        )
        Spacer(Modifier.width(metrics.iconGap))
        LockScreenIconButton(
            icon = Icons.Rounded.Shuffle,
            contentDescription = stringResource(R.string.lock_screen_player_shuffle),
            stateDescription = stringResource(
                if (uiState.shuffleEnabled) R.string.lock_screen_player_shuffle_on else R.string.lock_screen_player_shuffle_off
            ),
            tint = shuffleTint,
            iconSize = metrics.iconSize * 0.92f,
            touchSize = metrics.touchSize,
            enabled = uiState.canShuffle,
            onClick = actions.onShuffle,
            iconScale = shufflePop,
        )
        Spacer(Modifier.width(metrics.iconGap))
        LockScreenIconButton(
            icon = if (uiState.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            contentDescription = stringResource(
                if (uiState.isFavorite) R.string.lock_screen_player_favorite_remove else R.string.lock_screen_player_favorite_add
            ),
            tint = iconTint,
            iconSize = metrics.iconSize * 1.02f,
            touchSize = metrics.touchSize,
            enabled = uiState.canFavorite,
            onClick = actions.onFavorite,
            iconScale = favoritePop,
        )
    }
}

@Immutable
private data class OutputLabel(val label: String, val icon: ImageVector)

/** Current route from Lumen's audio output tracking, or the active Cast device. */
@Composable
private fun rememberOutputLabel(): OutputLabel {
    val output = rememberAudioOutputDevice()
    val castState by CastManager.liveState.collectAsStateWithLifecycle()
    val thisPhone = stringResource(R.string.lock_screen_player_output_this_phone)
    return when {
        castState.isConnected -> OutputLabel(castState.connectedDeviceName ?: "Cast", Icons.Rounded.CastConnected)
        output == null || output.type == AudioOutputType.SPEAKER -> OutputLabel(thisPhone, Icons.Outlined.PhoneAndroid)
        output.type == AudioOutputType.BLUETOOTH -> OutputLabel(output.deviceName, Icons.Rounded.Bluetooth)
        output.type == AudioOutputType.HEADPHONES -> OutputLabel(output.deviceName, Icons.Outlined.Headphones)
        else -> OutputLabel(output.deviceName, Icons.Rounded.Usb)
    }
}
