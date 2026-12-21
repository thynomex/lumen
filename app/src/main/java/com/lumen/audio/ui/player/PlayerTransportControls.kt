package com.lumen.audio.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lumen.audio.R
import com.lumen.audio.service.automix.AutoMixUiState
import com.lumen.audio.ui.components.glassSurface
import com.lumen.audio.ui.theme.GlassQuality
import kotlinx.coroutines.delay
import kotlin.math.abs

private enum class TransportAction { Previous, PlayPause, Next }
private enum class PlayState { Processing, Playing, Paused }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PlayerTransportControls(
    uiState: PlayerUiState,
    appearance: PlayerAppearanceState,
    twoPane: Boolean,
    currentPositionProvider: () -> Int,
    onSeekTo: (Int) -> Unit,
    dynamicAccentColor: Color,
    contentColor: Color,
    isDark: Boolean,
    codecBadgeLabel: String,
    codecBitrateDetail: String,
    onCodecBadgeClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit
) {
    val configuration = LocalConfiguration.current
    val width = configuration.smallestScreenWidthDp
    val small = width < 360
    val normal = width < 412
    val margin = when {
        small -> 12.dp
        normal -> 16.dp
        width < 600 -> 18.dp
        else -> 20.dp
    }
    val compact = (twoPane && width < 600) || configuration.screenHeightDp < 640
    val height = when {
        compact -> 56.dp
        small -> 64.dp
        normal -> 72.dp
        else -> 80.dp
    }
    val playSize = if (small) 36.dp else if (normal) 40.dp else 44.dp
    val skipSize = playSize - 8.dp
    val scale = ((configuration.screenWidthDp - 360f) / 120f).coerceIn(0f, 1f)
    val gap = (16.dp * (0.80f + scale * 0.55f)).coerceIn(12.dp, 20.dp)
    val state = when {
        uiState.isProcessing -> PlayState.Processing
        uiState.isPlaying -> PlayState.Playing
        else -> PlayState.Paused
    }
    val glass = appearance.useGlassPlayer
    val morph = appearance.expressiveShapeMorph
    val playTint = when {
        glass -> contentColor
        dynamicAccentColor.luminance() > 0.40f -> Color(0xFF141218)
        else -> Color.White
    }
    val skipBackground = if (glass || appearance.playerTheme == PlayerThemeStyle.MINIMAL) {
        Color.Transparent
    } else contentColor.copy(alpha = if (isDark) 0.08f else 0.06f)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Spacer(Modifier.height(if (twoPane || compact) 4.dp else gap))
        key(uiState.currentSong?.storageId) {
            PlaybackSeekBar(
                appearance.seekbarStyle, currentPositionProvider, uiState.duration, uiState.isPlaying,
                onSeekTo, dynamicAccentColor, contentColor, isDark, codecBadgeLabel,
                codecBitrateDetail, onCodecBadgeClick
            )
        }
        Spacer(Modifier.height(if (twoPane || compact) 6.dp else gap))
        ButtonGroup(
            modifier = Modifier.fillMaxWidth().padding(horizontal = margin),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            expandedRatio = 0.3f,
            overflowIndicator = {}
        ) {
            val group = this
            for (action in TransportAction.entries) {
                customItem(buttonGroupContent = {
                    val source = remember { MutableInteractionSource() }
                    val pressed by source.collectIsPressedAsState()
                    val play = action == TransportAction.PlayPause
                    val radius = animateDpAsState(
                        targetValue = when {
                            !morph -> 50.dp
                            pressed -> if (play) 14.dp else 16.dp
                            play && state == PlayState.Paused -> 18.dp
                            else -> 50.dp
                        },
                        animationSpec = spring(Spring.DampingRatioLowBouncy, Spring.StiffnessLow),
                        label = "TransportCorner"
                    )
                    // Read the spring from the outline so frames do not recompose the whole group.
                    val shape = remember(radius) {
                        RoundedCornerShape(object : CornerSize {
                            override fun toPx(shapeSize: Size, density: Density) = with(density) { radius.value.toPx() }
                        })
                    }
                    val buttonModifier = with(group) {
                        Modifier.then(if (morph) Modifier.animateWidth(source) else Modifier)
                            .weight(if (play) 1.15f else 1f).height(height)
                    }
                    val onClick = when (action) {
                        TransportAction.Previous -> onPreviousClick
                        TransportAction.PlayPause -> onPlayPauseClick
                        TransportAction.Next -> onNextClick
                    }
                    val icon: @Composable () -> Unit = {
                        when (action) {
                            TransportAction.Previous -> Icon(painterResource(R.drawable.ic_skip_previous), "Previous Song", Modifier.size(skipSize))
                            TransportAction.Next -> Icon(painterResource(R.drawable.ic_skip_next), "Next Song", Modifier.size(skipSize))
                            TransportAction.PlayPause -> PlayPauseIcon(state, playSize, playTint)
                        }
                    }
                    if (glass) {
                        // Paint a single tinted outline. Only the glyph animates inside it.
                        Box(
                            buttonModifier.glassSurface(
                                shape, quality = if (appearance.allInOneLiquidGlass) GlassQuality.LiquidGlass else GlassQuality.Balanced,
                                isDark = isDark,
                                tint = if (play) dynamicAccentColor.copy(alpha = 0.34f) else Color.Transparent
                            ).clickable(interactionSource = source, role = Role.Button, onClick = onClick),
                            contentAlignment = Alignment.Center
                        ) {
                            CompositionLocalProvider(LocalContentColor provides contentColor, content = icon)
                        }
                    } else {
                        Button(
                            onClick = onClick,
                            modifier = buttonModifier,
                            interactionSource = source,
                            shape = shape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (play) dynamicAccentColor else skipBackground,
                                contentColor = if (play) playTint else contentColor
                            ),
                            contentPadding = PaddingValues(0.dp)
                        ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { icon() } }
                    }
                }, menuContent = {})
            }
        }
        Spacer(Modifier.height(if (twoPane || compact) 4.dp else 8.dp))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlayPauseIcon(state: PlayState, size: Dp, tint: Color) {
    AnimatedContent(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
        targetState = state,
        transitionSpec = {
            (scaleIn(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow), initialScale = 0.65f) + fadeIn(tween(180))) togetherWith
                (scaleOut(spring(stiffness = Spring.StiffnessMediumLow), targetScale = 0.65f) + fadeOut(tween(120)))
        },
        label = "PlayPauseIcon"
    ) { target ->
        when (target) {
            PlayState.Processing -> {
                val density = LocalDensity.current
                val stroke = remember(density) { Stroke(with(density) { 4.5.dp.toPx() }, cap = StrokeCap.Round) }
                CircularWavyProgressIndicator(
                    modifier = Modifier.size(size).semantics { contentDescription = "Loading track" },
                    color = tint, trackColor = tint.copy(alpha = 0.30f), stroke = stroke, trackStroke = stroke
                )
            }
            PlayState.Playing -> Icon(painterResource(R.drawable.ic_pause), "Pause", Modifier.size(size), tint)
            PlayState.Paused -> Icon(painterResource(R.drawable.ic_play), "Play", Modifier.size(size), tint)
        }
    }
}

@Composable
private fun PlaybackSeekBar(
    style: SeekbarStyle,
    currentPositionProvider: () -> Int,
    duration: Int,
    playing: Boolean,
    onSeekTo: (Int) -> Unit,
    accent: Color,
    content: Color,
    dark: Boolean,
    codec: String,
    bitrate: String,
    onCodecBadgeClick: () -> Unit
) {
    var scrub by remember { mutableStateOf<Float?>(null) }
    var pending by remember { mutableStateOf<Float?>(null) }
    var remaining by remember { mutableStateOf(true) }
    val currentPosition = rememberUpdatedState(currentPositionProvider)
    val livePosition = { currentPosition.value().coerceAtLeast(0) }
    var position by remember(duration) { mutableIntStateOf(livePosition()) }
    LaunchedEffect(duration, playing) {
        position = livePosition()
        while (playing) {
            delay(1000)
            position = livePosition()
        }
    }
    val progress = (position / duration.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    // Hold the release position until the service acknowledges the seek, including while paused.
    val acknowledged = pending?.let { abs(it - progress) <= 0.02f } == true
    LaunchedEffect(pending, acknowledged) {
        if (pending == null) return@LaunchedEffect
        if (!acknowledged) delay(1000)
        pending = null
    }
    val preview = scrub ?: pending
    val shown = preview?.let { (it * duration).toInt() } ?: position
    val apple = style == SeekbarStyle.APPLE
    val inactiveAlpha = when (style) {
        SeekbarStyle.APPLE -> 0.20f
        SeekbarStyle.CLASSIC, SeekbarStyle.EXPRESSIVE -> if (dark) 0.16f else 0.12f
        else -> if (dark) 0.08f else 0.06f
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        WavyMusicSlider(
            seekbarStyle = style,
            showMixWindow = true,
            value = preview ?: progress,
            onValueChange = { scrub = it },
            onValueChangeFinished = {
                scrub?.let { fraction ->
                    pending = fraction
                    scrub = null
                    onSeekTo((fraction * duration).toInt())
                }
            },
            enabled = duration > 0,
            semanticsLabel = "Playback progress",
            activeTrackColor = if (!apple) accent else if (dark) Color.White.copy(alpha = 0.88f) else accent.copy(alpha = 0.90f),
            inactiveTrackColor = (if (apple && dark) Color.White else content).copy(alpha = inactiveAlpha),
            thumbColor = if (apple && dark) Color.White.copy(alpha = 0.95f) else content,
            isPlaying = playing,
            trackHeight = 4.dp, thumbRadius = 6.dp, waveAmplitudeWhenPlaying = 6.dp, waveLength = 48.dp,
            positionProvider = {
                preview ?: livePosition().toFloat() / duration.coerceAtLeast(1)
            }
        )
        val mixing by AutoMixUiState.mixing.collectAsStateWithLifecycle()
        val timeStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
        val end = if (remaining && duration > 0) "-" + formatDuration((duration - shown).toLong()) else formatDuration(duration.toLong())
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // Position changes arrive faster than the display needs. Keep the
            // formatted labels in a one-second keyed leaf so millisecond updates
            // stay in the seekbar drawing path.
            key(shown / 1000) {
                PlaybackTimeLabel(formatDuration(shown.toLong()), timeStyle, content)
            }
            Box(Modifier.weight(1f).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = mixing,
                    transitionSpec = { fadeIn(tween(400, easing = LinearEasing)) togetherWith fadeOut(tween(400, easing = LinearEasing)) },
                    label = "MixingVsFormatPill"
                ) { active ->
                    if (active) {
                        Text("Mixing", color = content, style = MaterialTheme.typography.labelSmall,
                            fontSize = 13.5.sp, letterSpacing = 0.35.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.formatShimmer(content, mixing = true))
                    } else if (codec.isNotBlank()) {
                        CodecBadgePill(codec, content, dark, bitrate, onCodecBadgeClick)
                    }
                }
            }
            key(if (remaining) duration - shown else shown / 1000) {
                PlaybackTimeLabel(end, timeStyle, content, Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClickLabel = if (remaining) "Show duration" else "Show remaining time"
                ) { remaining = !remaining })
            }
        }
    }
}

@Composable
private fun PlaybackTimeLabel(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    modifier: Modifier = Modifier
) {
    Text(text, style = style, color = color, modifier = modifier)
}
