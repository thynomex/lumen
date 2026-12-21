package com.lumen.audio.ui.player

import com.lumen.audio.model.ArtistCredit
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.ThumbUpOffAlt
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lumen.audio.R
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.model.SongItem
import com.lumen.audio.service.dac.UsbDacManager
import com.lumen.audio.ui.components.glassSurface
import com.lumen.audio.ui.theme.GlassQuality
import com.lumen.audio.ui.theme.GlassTokens
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/**
 * Custom Compose extension to render a marquee with smooth horizontal alpha-faded edges.
 * Uses drawWithCache to avoid allocating Brush and List objects on every frame of the drawing phase.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.basicMarqueeWithFadedEdges(
    edgeWidth: Dp = 12.dp
): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val edgeWidthPx = edgeWidth.toPx()
        // Cache the brushes so they aren't recreated every frame
        val leftBrush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, Color.Black),
            startX = 0f,
            endX = edgeWidthPx
        )
        val rightBrush = Brush.horizontalGradient(
            colors = listOf(Color.Black, Color.Transparent),
            startX = size.width - edgeWidthPx,
            endX = size.width
        )
        
        onDrawWithContent {
            drawContent()
            drawRect(brush = leftBrush, blendMode = BlendMode.DstIn)
            drawRect(brush = rightBrush, blendMode = BlendMode.DstIn)
        }
    }
    .basicMarquee()
    .padding(horizontal = edgeWidth)

internal fun formatDuration(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val minutes = seconds / 60
    val hours = minutes / 60
    val prefix = if (hours > 0) "$hours:" else ""
    return "$prefix${minutes / 10 % 6}${minutes % 10}:${seconds / 10 % 6}${seconds % 10}"
}

/**
 * Renders the centered codec pill (e.g. Dolby Double-D vector + "• MP3") shared by
 * FullPlayer and FullScreenLyricsOverlay.
 * Tapping smoothly expands to reveal the bitrate (e.g. "320 kbps") briefly before
 * collapsing back to the compact badge. Never opens Track Info & Specs.
 */
@Composable
internal fun CodecBadgePill(
    codecBadgeLabel: String,
    contentColor: Color,
    isDark: Boolean,
    bitrateDetail: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val hasDolby = codecBadgeLabel.startsWith("Dolby • ", ignoreCase = true)
    val codec = if (hasDolby) codecBadgeLabel.substringAfter("• ") else codecBadgeLabel
    val lossless = when (codec.uppercase()) {
        "FLAC", "PCM", "ALAC", "WAV", "LOSSLESS", "HI-RES LOSSLESS" -> true
        else -> false
    }
    val label = when {
        hasDolby -> "• $codec"
        lossless && !codec.contains("HI-RES", true) -> "LOSSLESS"
        else -> codec
    }
    var showDetail by remember(codecBadgeLabel, bitrateDetail) { mutableStateOf(false) }
    LaunchedEffect(showDetail) {
        if (showDetail) {
            kotlinx.coroutines.delay(3000L)
            showDetail = false
        }
    }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val route by UsbDacManager.state.collectAsStateWithLifecycle()
    val usbDevice = if (route.usb) route.usbHardware ?: route.device else null
    var lastDevice by remember { mutableStateOf(usbDevice) }
    val pulse = remember { Animatable(1f) }
    val ripple = remember { Animatable(0f) }
    LaunchedEffect(usbDevice) {
        pulse.snapTo(1f)
        ripple.snapTo(0f)
        val connected = usbDevice != null && usbDevice != lastDevice
        lastDevice = usbDevice
        if (!connected) return@LaunchedEffect
        launch {
            pulse.animateTo(1.15f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
            pulse.animateTo(1f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow))
        }
        repeat(3) {
            ripple.snapTo(0f)
            ripple.animateTo(1f, tween(1600, easing = LinearEasing))
        }
        ripple.snapTo(0f)
    }
    val scale = animateFloatAsState(if (pressed) 1.05f else 1f,
        spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMedium), label = "FormatPress")
    val alpha = animateFloatAsState(if (pressed) 0.22f else 0.14f,
        spring(stiffness = Spring.StiffnessMediumLow), label = "FormatBackground")
    val tint = contentColor.copy(alpha = if (isDark) 0.74f else 0.78f)
    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale.value * pulse.value
                scaleY = scaleX
            }
            .clip(RoundedCornerShape(7.5.dp))
            .drawBehind {
                drawRect(contentColor.copy(alpha = alpha.value))
                val progress = ripple.value
                if (progress > 0f) {
                    val origin = Offset(minOf(16.dp.toPx(), size.width * 0.25f), center.y)
                    val radius = progress * (size.width - origin.x + 32.dp.toPx())
                    val opacity = 0.75f * (1f - progress)
                    drawCircle(contentColor.copy(alpha = opacity * 0.12f), radius, origin)
                    drawCircle(contentColor.copy(alpha = opacity * 0.16f), radius, origin, style = Stroke(20.dp.toPx()))
                    drawCircle(contentColor.copy(alpha = opacity * 0.28f), radius, origin, style = Stroke(14.dp.toPx()))
                    drawCircle(contentColor.copy(alpha = opacity * 0.45f), radius, origin, style = Stroke(8.dp.toPx()))
                    drawCircle(contentColor.copy(alpha = opacity), radius, origin, style = Stroke(3.dp.toPx()))
                }
            }
            .animateContentSize(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow))
            .clickable(interactionSource = source, indication = null) { showDetail = !showDetail }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        when {
            hasDolby -> Icon(painterResource(R.drawable.ic_dolby), "Dolby", Modifier.size(18.dp), tint)
            lossless -> Icon(painterResource(R.drawable.ic_lossless), null, Modifier.size(18.dp), tint)
            else -> Icon(when (codec.uppercase()) {
                "OPUS" -> Icons.Rounded.HighQuality
                "MP3" -> Icons.Rounded.AudioFile
                else -> Icons.Rounded.MusicNote
            }, null, Modifier.size(18.dp), tint)
        }
        Text(
            text = if (showDetail && bitrateDetail.isNotBlank()) "$label • $bitrateDetail" else label,
            modifier = if (lossless) Modifier.formatShimmer(contentColor) else Modifier,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 12.5.sp, letterSpacing = 0.25.sp,
            fontWeight = FontWeight.Bold, color = if (lossless) contentColor else tint, maxLines = 1
        )
    }
}

/** Apply a moving alpha mask to the glyphs without remeasuring text on animation frames. */
@Composable
internal fun Modifier.formatShimmer(color: Color, mixing: Boolean = false): Modifier {
    val start = if (mixing) -0.4f else -0.6f
    val end = if (mixing) 1.4f else 1.6f
    val phase = rememberInfiniteTransition(label = "FormatSweep").animateFloat(
        initialValue = start, targetValue = end,
        animationSpec = infiniteRepeatable(keyframes {
            durationMillis = if (mixing) 2000 else 7500
            start at 0 using (if (mixing) FastOutSlowInEasing else LinearEasing)
            end at (if (mixing) 1350 else 4500)
            end at durationMillis
        }), label = "FormatSweepPosition"
    )
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val span = (if (mixing) 85.dp else 220.dp).toPx()
            val band = (if (mixing) 55.dp else 100.dp).toPx()
            val base = color.copy(alpha = if (mixing) 0.70f else 0.74f)
            val colors = listOf(base, color.copy(alpha = 0.85f), color, color.copy(alpha = 0.85f), base)
            // The gradient is invariant across frames. Translate the canvas for
            // the moving band instead of allocating a new Brush per frame.
            val shimmerBrush = Brush.linearGradient(
                colors,
                Offset.Zero,
                Offset(band, if (mixing) 0f else 20.dp.toPx())
            )
            onDrawWithContent {
                drawContent()
                val x = phase.value * span
                drawContext.canvas.save()
                drawContext.canvas.translate(x, 0f)
                drawRect(shimmerBrush, size = Size(band, size.height), blendMode = BlendMode.DstIn)
                drawContext.canvas.restore()
            }
        }
}

internal fun deriveArtworkSurfaceColor(
    sourceColor: Color,
    isDark: Boolean,
    darkLightness: Float,
    lightLightness: Float,
    darkSaturationRange: ClosedFloatingPointRange<Float>,
    lightSaturationRange: ClosedFloatingPointRange<Float>,
    monochromeSaturationThreshold: Float = 0.06f
): Color {
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.colorToHSL(sourceColor.toArgb(), hsl)
    val isMonochrome = hsl[1] < monochromeSaturationThreshold
    hsl[2] = if (isDark) darkLightness else lightLightness
    hsl[1] = if (isMonochrome) {
        0f
    } else if (isDark) {
        hsl[1].coerceIn(darkSaturationRange.start, darkSaturationRange.endInclusive)
    } else {
        hsl[1].coerceIn(lightSaturationRange.start, lightSaturationRange.endInclusive)
    }
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SplitLikeDislikeChip(
    isLiked: Boolean,
    isDisliked: Boolean,
    likesCount: String,
    onLikeClick: () -> Unit,
    onDislikeClick: () -> Unit,
    contentColor: Color,
    accentColor: Color,
    isDark: Boolean,
    glassQuality: GlassQuality = GlassQuality.Off
) {
    val displayLikesText = remember(likesCount) {
        likesCount.ifBlank { "Like" }
    }

    // Glass draws and clips the outer capsule once. Each toggle fills its entire segment,
    // including while pressed, so no inner corner or gutter can expose a second outline.
    val glass = glassQuality != GlassQuality.Off
    val segmentShapes = if (glass) ToggleButtonDefaults.shapes(
        shape = RectangleShape, pressedShape = RectangleShape, checkedShape = RectangleShape
    ) else null
    val selectedFill = accentColor.copy(alpha = if (isDark) 0.25f else 0.18f)
    val selectedTint = remember(glassQuality, isDark, selectedFill, contentColor, accentColor) {
        if (glass) {
            val surface = GlassTokens.Chrome.surfaceColor(glassQuality, isDark)
            val background = selectedFill.compositeOver(surface.compositeOver(if (isDark) Color.White else Color.Black))
            val contrast = androidx.core.graphics.ColorUtils.calculateContrast(accentColor.toArgb(), background.toArgb())
            if (contrast >= 4.5) accentColor else contentColor
        } else accentColor
    }
    val colors = ToggleButtonDefaults.toggleButtonColors(
        containerColor = if (glass) Color.Transparent else contentColor.copy(alpha = if (isDark) 0.08f else 0.06f),
        contentColor = contentColor.copy(alpha = 0.8f),
        checkedContainerColor = selectedFill,
        checkedContentColor = selectedTint
    )

    Row(
        modifier = Modifier.height(36.dp).then(
            if (glass) Modifier.glassSurface(CircleShape, quality = glassQuality, isDark = isDark) else Modifier
        ),
        horizontalArrangement = Arrangement.spacedBy(if (glass) 0.dp else ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val likeInteraction = remember { MutableInteractionSource() }
        val likePressed by likeInteraction.collectIsPressedAsState()

        // Like Button (Connected Leading)
        ToggleButton(
            checked = isLiked || (!glass && likePressed),
            onCheckedChange = { onLikeClick() },
            interactionSource = likeInteraction,
            shapes = segmentShapes ?: ButtonGroupDefaults.connectedLeadingButtonShapes(),
            colors = colors,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
            modifier = Modifier.fillMaxHeight()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (isLiked) Icons.Rounded.ThumbUp else Icons.Rounded.ThumbUpOffAlt,
                    contentDescription = "Like",
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = displayLikesText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            }
        }

        val dislikeInteraction = remember { MutableInteractionSource() }
        val dislikePressed by dislikeInteraction.collectIsPressedAsState()

        // Dislike Button (Connected Trailing)
        ToggleButton(
            checked = isDisliked || (!glass && dislikePressed),
            onCheckedChange = { onDislikeClick() },
            interactionSource = dislikeInteraction,
            shapes = segmentShapes ?: ButtonGroupDefaults.connectedTrailingButtonShapes(),
            colors = colors,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.fillMaxHeight()
        ) {
            Icon(
                imageVector = if (isDisliked) Icons.Rounded.ThumbDown else Icons.Rounded.ThumbDownOffAlt,
                contentDescription = "Dislike",
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
internal fun PillChip(
    icon: Any,
    label: String,
    onClick: () -> Unit,
    contentColor: Color,
    accentColor: Color,
    isDark: Boolean,
    isSelected: Boolean = false,
    progress: Float? = null,
    modifier: Modifier = Modifier
) {
    val backgroundColor = if (isSelected) {
        accentColor.copy(alpha = if (isDark) 0.25f else 0.18f)
    } else {
        contentColor.copy(alpha = if (isDark) 0.08f else 0.06f)
    }
    
    val tintColor = if (isSelected) accentColor else contentColor.copy(alpha = 0.8f)
    val progressColor = accentColor.copy(alpha = if (isDark) 0.35f else 0.25f)
    
    val animatedFill = animateFloatAsState(
        targetValue = progress ?: 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 150f),
        label = "DownloadChipProgress"
    )
    
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(backgroundColor)
            .drawBehind {
                if (progress != null && progress > 0f) {
                    drawRect(
                        color = progressColor,
                        size = size.copy(width = size.width * animatedFill.value.coerceIn(0f, 1f))
                    )
                }
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (icon) {
                is ImageVector -> {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = tintColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                is Painter -> {
                    Icon(
                        painter = icon,
                        contentDescription = label,
                        tint = tintColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = tintColor
            )
        }
    }
}

@Composable
internal fun WavySliderWithLabels(
    currentPositionProvider: () -> Int,
    duration: Int,
    isPlaying: Boolean,
    onSeekTo: (Int) -> Unit,
    dynamicAccentColor: Color,
    contentColor: Color,
    contentSecondary: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    var isScrubbing by remember { mutableStateOf(false) }
    var sliderScrubPos by remember { mutableFloatStateOf(0f) }

    val currentPosition = currentPositionProvider()
    val safeDur = if (duration > 0) duration.toFloat() else 1f
    val displayPos = if (isScrubbing) (sliderScrubPos * safeDur).toInt() else currentPosition
    val progressRatio = (currentPosition.toFloat() / safeDur).coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
    ) {
        WavyMusicSlider(
            showMixWindow = true,
            value = if (isScrubbing) sliderScrubPos else progressRatio,
            onValueChange = {
                isScrubbing = true
                sliderScrubPos = it
            },
            onValueChangeFinished = {
                isScrubbing = false
                onSeekTo((sliderScrubPos * safeDur).toInt())
            },
            activeTrackColor = dynamicAccentColor,
            inactiveTrackColor = contentColor.copy(alpha = if (isDark) 0.08f else 0.06f),
            thumbColor = contentColor,
            isPlaying = isPlaying,
            trackHeight = 4.dp,
            thumbRadius = 6.dp,
            waveAmplitudeWhenPlaying = 6.dp,
            waveLength = 48.dp,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatDuration(displayPos.toLong()),
                style = MaterialTheme.typography.labelSmall,
                color = contentSecondary
            )
            Text(
                text = formatDuration(duration.toLong()),
                style = MaterialTheme.typography.labelSmall,
                color = contentSecondary
            )
        }
    }
}

/**
 * Footer showing song metadata at the bottom of lyrics.
 * Displays song name, artist, album, and lyrics provider — only when values are present.
 * Styled to look "always inactive" with small text and low opacity.
 */
@Composable
internal fun LyricsMetadataFooter(
    currentSong: SongItem?,
    selectedProvider: String?,
    providerResults: Map<String, LyricsResult>,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    if (currentSong == null) return

    // Resolve album from the active provider's matched result
    val activeResult = selectedProvider?.let { providerResults[it] }
    val albumName = activeResult?.matchedAlbum

    val mutedColor = contentColor.copy(alpha = 0.35f)
    val metaStyle = MaterialTheme.typography.labelSmall.copy(
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.3.sp,
        color = mutedColor
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Song title
        if (currentSong.title.isNotBlank()) {
            Text(text = currentSong.title, style = metaStyle, maxLines = 1)
        }
        // Artist
        ArtistCredit.known(currentSong.artist)?.let { artist ->
            Text(text = artist, style = metaStyle, maxLines = 1)
        }
        // Album (from lyrics provider match)
        if (!albumName.isNullOrBlank()) {
            Text(text = albumName, style = metaStyle, maxLines = 1)
        }
        // Lyrics provider
        if (!selectedProvider.isNullOrBlank()) {
            Text(
                text = "Lyrics by $selectedProvider",
                style = metaStyle,
                maxLines = 1
            )
        }
    }
}
