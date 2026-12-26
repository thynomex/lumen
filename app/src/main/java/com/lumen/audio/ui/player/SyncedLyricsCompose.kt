package com.lumen.audio.ui.player

import com.lumen.audio.ui.player.lyrics.LyricsMotionSpec
import com.lumen.audio.ui.player.lyrics.LyricsMotionTimeline
import com.lumen.audio.ui.player.lyrics.getLineSweepEndTimeMs
import com.lumen.audio.ui.player.lyrics.resolveSingerAlignments
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import android.os.Build
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb
import com.lumen.audio.data.lyrics.LyricsOffsetStore
import com.lumen.audio.data.lyrics.LyricsRomanizer
import com.lumen.audio.data.lyrics.lyricsPositionMs
import com.lumen.audio.data.lyrics.lyricsSeekMs
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import com.lumen.audio.data.lyrics.rememberLyricsQolState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import com.lumen.audio.data.lyrics.SpicyLyricsPhysics
import com.lumen.audio.data.lyrics.SpicyVisualStyle
import com.lumen.audio.data.lyrics.KaraokeSweep
import com.lumen.audio.data.lyrics.LyricLine
import com.lumen.audio.data.lyrics.LyricWord
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.theme.GoogleSansFlexNonRounded
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

// ════════════════════════════════════════════════════════════════════════════════
// ─ Data Classes & Constants
// ════════════════════════════════════════════════════════════════════════════════

private data class LyricDisplayItem(
    val line: LyricLine,
    val originalIndex: Int,
    val isActive: Boolean = false,
    val isPast: Boolean = false
)

// ════════════════════════════════════════════════════════════════════════════════
// ─ Main Synced Lyrics Composable
// ════════════════════════════════════════════════════════════════════════════════

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SyncedLyricsCompose(
    onSeekTo: (Int) -> Unit,
    lyrics: List<LyricLine>,
    currentPositionProvider: () -> Int,
    isPlaying: Boolean,
    contentColor: Color,
    dynamicAccentColor: Color,
    currentSong: SongItem? = null,
    selectedProvider: String? = null,
    providerResults: Map<String, LyricsResult> = emptyMap(),
    modifier: Modifier = Modifier,
    trackKey: String? = null,
    showSyncControls: Boolean = true,
    onInteraction: () -> Unit = {},
    romanizationEnabled: Boolean = false,
    onToggleRomanization: (() -> Unit)? = null,
    onToggleRomanizationDisplay: (() -> Unit)? = null,
    selectionMode: Boolean = false,
    selectedLineIndices: Set<Int> = emptySet(),
    onLineSelected: (Int) -> Unit = {},
    onLineLongPress: ((Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val qol = rememberLyricsQolState(context)
    val offsets = remember(context) { LyricsOffsetStore.getInstance(context) }
    val resolvedKey = trackKey.orEmpty()
    val offsetState = remember(resolvedKey, offsets) { offsets.observe(resolvedKey) }.collectAsState()
    val rawPosition = rememberUpdatedState(currentPositionProvider)
    val adjustedPosition = remember(resolvedKey) {
        { lyricsPositionMs(rawPosition.value(), offsetState.value) }
    }
    val adjustedPositionState = rememberUpdatedState(adjustedPosition)
    val interpolatedPositionMs = remember(resolvedKey) {
        mutableFloatStateOf(adjustedPosition().toFloat())
    }
    LaunchedEffect(resolvedKey, isPlaying) {
        var lastMeasuredPosition = adjustedPositionState.value().toFloat()
        var predictedPosition = lastMeasuredPosition
        if (!isPlaying) {
            snapshotFlow { adjustedPositionState.value() }.collect { position ->
                lastMeasuredPosition = position.toFloat()
                predictedPosition = lastMeasuredPosition
                interpolatedPositionMs.floatValue = predictedPosition
            }
        } else {
            var lastFrameNanos = 0L
            var lastCorrectionNanos = 0L
            while (isActive) {
                withFrameNanos { frameTimeNanos ->
                    val measuredPosition = adjustedPositionState.value().toFloat()
                    if (lastFrameNanos == 0L) {
                        lastFrameNanos = frameTimeNanos
                        lastCorrectionNanos = frameTimeNanos
                        lastMeasuredPosition = measuredPosition
                        predictedPosition = measuredPosition
                    } else {
                        val frameDeltaMs = (frameTimeNanos - lastFrameNanos) / 1_000_000f
                        lastFrameNanos = frameTimeNanos
                        predictedPosition += frameDeltaMs

                        if (measuredPosition != lastMeasuredPosition) {
                            val errorMs = measuredPosition - predictedPosition
                            if (abs(errorMs) > 500f) {
                                predictedPosition = measuredPosition
                            } else {
                                val correctionElapsedMs =
                                    (frameTimeNanos - lastCorrectionNanos) / 1_000_000f
                                val alpha = 1f - exp(-correctionElapsedMs / 300f)
                                predictedPosition += errorMs * alpha
                            }
                            lastMeasuredPosition = measuredPosition
                            lastCorrectionNanos = frameTimeNanos
                        }
                        interpolatedPositionMs.floatValue = predictedPosition
                    }
                }
            }
        }
    }
    val positionProvider = remember(interpolatedPositionMs) {
        { interpolatedPositionMs.floatValue.toInt() }
    }
    // The explicit screen override is used by callers that expose the feature,
    // while the persisted QOL preference controls the normal lyrics screen.
    // Most importantly, do not invoke Kuromoji when both switches are off.
    val showRomanization = romanizationEnabled || qol.romanizationEnabled
    val romanizationDisplay = qol.romanizationDisplay
    // Pre-compute romanization once per script config (Spicy Lyrics RomanizedRowsShown approach)
    // so toggling Romanize opens/closes rows smoothly in place without re-running transliteration.
    // A provider or song change can shrink the list before the romanizer finishes.
    // Reset the state together with the timing and alignment arrays on that change.
    val romanizedLines by androidx.compose.runtime.key(lyrics, showRomanization, qol) {
        androidx.compose.runtime.produceState(lyrics) {
            if (showRomanization) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    LyricsRomanizer.romanizeLines(lyrics, qol.copy(romanizationEnabled = true))
                }
            }
        }
    }
    val singerAlignments = remember(lyrics) { resolveSingerAlignments(lyrics) }
    val motionTimeline = remember(lyrics) { LyricsMotionTimeline(lyrics) }
    val listState = rememberLazyListState()
    val dragging by listState.interactionSource.collectIsDraggedAsState()

    val currentView = LocalView.current
    DisposableEffect(currentView) {
        currentView.keepScreenOn = true
        onDispose {
            currentView.keepScreenOn = false
        }
    }

    // ── Keep Spicy Lyrics 3-dot musical interludes visible in both line and karaoke modes ──
    val displayItems = remember(romanizedLines) {
        romanizedLines.mapIndexed { index, line ->
            LyricDisplayItem(
                line = line,
                originalIndex = index
            )
        }
    }

    val activeIndex by remember(motionTimeline) {
        derivedStateOf { motionTimeline.activeIndexAt(positionProvider().toLong()) }
    }
    val scrollDurationMs = if (qol.visualStyle == SpicyVisualStyle.BLOOM) {
        bloomScrollDurationMs(activeIndex, lyrics, motionTimeline)
    } else {
        LyricsMotionSpec.SCROLL_DURATION_MS.toInt()
    }

    // A new transition starts at the measured scroll position. User drags take priority.
    LaunchedEffect(activeIndex, selectionMode, dragging, motionTimeline, scrollDurationMs) {
        if (!dragging && !selectionMode && activeIndex in displayItems.indices) {
            performSmoothedScroll(listState, activeIndex, scrollDurationMs)
        }
    }

    // Fade each visible row in its own draw layer, avoiding a viewport-sized mask FBO.
    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = 40.dp,
                bottom = 140.dp
            ),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            itemsIndexed(
                items = displayItems,
                key = { _, item -> "${item.line.startTimeMs}_${item.originalIndex}" }
            ) { displayIndex, item ->
                val line = item.line
                val inSweep by remember(motionTimeline, displayIndex) {
                    derivedStateOf { motionTimeline.isSweeping(displayIndex, positionProvider().toLong()) }
                }
                val isActive = displayIndex == activeIndex || (!line.isInterlude && inSweep)
                val isPast = displayIndex < activeIndex
                val isVisible by remember(listState, displayIndex) {
                    derivedStateOf { listState.layoutInfo.visibleItemsInfo.any { it.index == displayIndex } }
                }

                val distanceFromActive = if (activeIndex >= 0 && !isActive) {
                    kotlin.math.abs(displayIndex - activeIndex)
                } else 0
                val lineBlurDp = if (qol.lyricsBlurEnabled && isVisible && !selectionMode && !isActive && Build.VERSION.SDK_INT >= 31) {
                    SpicyLyricsPhysics.distanceBlurDp(distanceFromActive)
                } else 0f

                Box(
                    modifier = Modifier
                        .animateItem()
                        .fillMaxWidth()
                        .then(if (selectionMode && item.originalIndex in selectedLineIndices) Modifier.background(dynamicAccentColor.copy(alpha = 0.2f), RoundedCornerShape(12.dp)) else Modifier)
                        .then(if (lineBlurDp > 0f && Build.VERSION.SDK_INT >= 31) Modifier.blur(lineBlurDp.dp) else Modifier)
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                            val info = listState.layoutInfo
                            val visible = info.visibleItemsInfo.firstOrNull { it.index == displayIndex }
                            if (visible != null) {
                                val height = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
                                val visibleTop = maxOf(visible.offset, info.viewportStartOffset)
                                val visibleBottom = minOf(visible.offset + visible.size, info.viewportEndOffset)
                                val center = (visibleTop + visibleBottom) / 2f - info.viewportStartOffset
                                val edge = (height * 0.20f).coerceAtLeast(1f)
                                alpha = minOf(center / edge, (height - center) / edge).coerceIn(0f, 1f)
                            }
                        }
                ) {
                    if (line.isInterlude) {
                        AnimatedVisibility(
                            visible = isActive,
                            enter = expandVertically(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ) + fadeIn(animationSpec = tween(320, easing = SpicyRomanizedEase)),
                            exit = shrinkVertically(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            ) + fadeOut(animationSpec = tween(220))
                        ) {
                            InterludeItem(
                                isActive = true,
                                currentPositionProvider = positionProvider,
                                line = line,
                                nextLineStartMs = if (item.originalIndex + 1 < lyrics.size) {
                                    lyrics[item.originalIndex + 1].startTimeMs
                                } else {
                                    line.startTimeMs + 5000
                                },
                                visualStyle = qol.visualStyle,
                                accentColor = dynamicAccentColor,
                                contentColor = contentColor
                            )
                        }
                    } else {
                        LyricLineItem(
                            line = line,
                            isActive = isActive,
                            isPast = isPast,
                            currentPositionProvider = positionProvider,
                            lineStartMs = line.startTimeMs,
                            lineEndMs = motionTimeline.sweepEndAt(displayIndex),
                            contentColor = contentColor,
                            accentColor = dynamicAccentColor,
                            singerAlignment = singerAlignments[displayIndex],
                            showRomanization = showRomanization,
                            romanizationDisplay = romanizationDisplay,
                            visualStyle = qol.visualStyle,
                            reading = dragging || selectionMode,
                            fadePreviousLines = qol.fadePreviousLines,
                            onLongClick = onLineLongPress?.let { select ->
                                { onInteraction(); select(item.originalIndex) }
                            },
                            onClick = {
                                onInteraction()
                                if (selectionMode) onLineSelected(item.originalIndex) else onSeekTo(
                                    lyricsSeekMs(line.startTimeMs, offsetState.value)
                                )
                            }
                        )
                    }
                }
            }

            // ── Metadata footer at the end of lyrics ──
            item(key = "lyrics_metadata_footer") {
                LyricsMetadataFooter(
                    currentSong = currentSong,
                    selectedProvider = selectedProvider,
                    providerResults = providerResults,
                    contentColor = contentColor
                )
            }
        }
        AnimatedVisibility(
            visible = showSyncControls && !selectionMode,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            LyricsBottomControls(
                store = offsets,
                trackKey = resolvedKey,
                contentColor = contentColor,
                dynamicAccentColor = dynamicAccentColor,
                showRomanization = showRomanization,
                romanizationDisplay = romanizationDisplay,
                onToggleRomanization = onToggleRomanization,
                onToggleRomanizationDisplay = onToggleRomanizationDisplay,
                onInteraction = onInteraction
            )
        }
    }
}

// ════════════════════════════════════════════════════════════════════════════════
// ─ Lyric Line Item Composable - APPLE MUSIC STYLE HIGHLIGHTING
// ════════════════════════════════════════════════════════════════════════════════

@Composable
private fun LyricLineItem(
    line: LyricLine,
    isActive: Boolean,
    isPast: Boolean,
    currentPositionProvider: () -> Int,
    lineStartMs: Long,
    lineEndMs: Long,
    contentColor: Color,
    accentColor: Color,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    singerAlignment: TextAlign = TextAlign.Start,
    showRomanization: Boolean = false,
    romanizationDisplay: com.lumen.audio.data.lyrics.RomanizationDisplayMode = com.lumen.audio.data.lyrics.RomanizationDisplayMode.UNDER_LINE,
    visualStyle: SpicyVisualStyle = SpicyVisualStyle.BLOOM,
    reading: Boolean = false,
    fadePreviousLines: Boolean = false
) {
    val replaceMode = showRomanization &&
        romanizationDisplay == com.lumen.audio.data.lyrics.RomanizationDisplayMode.REPLACE &&
        !line.romanizedContent.isNullOrBlank()
    val displayLineText = if (replaceMode) line.romanizedContent.orEmpty() else line.content
    val displayLineWords = if (replaceMode && line.romanizedWords.isNotEmpty()) line.romanizedWords else line.words
    val isKaraoke = line.isWordByWord && displayLineWords.isNotEmpty()
    val position = rememberUpdatedState(currentPositionProvider)
    val backingVisible by remember(line) { derivedStateOf {
        val now = position.value().toLong()
        line.backgroundVocals.any { LyricsMotionSpec.visibleBackingAt(now, it.startTimeMs, it.endTimeMs) }
    } }

    // Exact Spicy Lyrics IdleLyricsScale = 0.95 -> Active = 1.0
    val scaleState = animateFloatAsState(
        targetValue = if (visualStyle == SpicyVisualStyle.CLASSIC) 1.0f else SpicyLyricsPhysics.lineTargetScale(isActive),
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "SpicyLineScale"
    )

    // Exact Spicy Lyrics Mixed.css line opacities: Active 1.0, Sung 0.497 (or 0 if Fade Previous), NotSung 0.45
    val alphaState = animateFloatAsState(
        targetValue = SpicyLyricsPhysics.lineTargetAlpha(isActive || backingVisible || reading, isPast, line.isBackground, fadePreviousLines),
        animationSpec = if (line.isBackground) tween(350, easing = BackgroundSpringEasing) else tween(
            durationMillis = 240,
            easing = SpicyRomanizedEase
        ),
        label = "LyricAlpha"
    )

    val bracketMatch = remember(displayLineText) {
        Regex("""^(.*?)\s*([({\[].+?[)}\]])\s*$""").find(displayLineText)
    }

    val hasValidMainContent = remember(bracketMatch) {
        bracketMatch != null && bracketMatch.groupValues[1].isNotBlank()
    }

    val mainContent = remember(displayLineText, bracketMatch, hasValidMainContent) {
        if (hasValidMainContent) {
            bracketMatch!!.groupValues[1].trimEnd() + " "
        } else {
            displayLineText + " "
        }
    }

    val bracketContent = remember(displayLineText, bracketMatch, hasValidMainContent) {
        if (hasValidMainContent) {
            bracketMatch!!.groupValues[2] + " "
        } else {
            null
        }
    }

    val bracketStartIndex = remember(displayLineText, bracketMatch, hasValidMainContent) {
        if (hasValidMainContent) bracketMatch!!.groups[2]?.range?.first ?: -1 else -1
    }
    val bracketWords = remember(displayLineWords, bracketStartIndex, bracketContent) {
        if (bracketContent == null) emptyList() else displayLineWords.mapNotNull { word ->
            val first = maxOf(bracketStartIndex, word.charRange.first)
            val last = minOf(displayLineText.lastIndex, word.charRange.last)
            if (last < first) return@mapNotNull null
            val count = (word.charRange.last - word.charRange.first + 1).coerceAtLeast(1)
            val start = word.absoluteStartTimeMs + word.durationMs * (first - word.charRange.first) / count
            word.copy(text = displayLineText.substring(first..last), absoluteStartTimeMs = start,
                durationMs = word.durationMs * (last - first + 1) / count, charRange = (first - bracketStartIndex)..(last - bracketStartIndex))
        }
    }
    val bracketStart = bracketWords.firstOrNull()?.absoluteStartTimeMs ?: lineStartMs
    val bracketEnd = bracketWords.lastOrNull()?.let { it.absoluteStartTimeMs + it.durationMs } ?: lineEndMs
    val bracketVisible by remember(bracketStart, bracketEnd) { derivedStateOf {
        LyricsMotionSpec.visibleBackingAt(position.value().toLong(), bracketStart, bracketEnd)
    } }

    // Spicy Lyrics Bloom active unsung dim tone = 0.40 (0.30 bg); lit = pure crisp white (1.0)
    val dimAlpha = when {
        line.isBackground -> 0.30f
        visualStyle == SpicyVisualStyle.BLOOM && isActive -> 0.40f
        else -> 0.35f
    }
    val litAlpha = if (line.isBackground) 0.65f else 1.0f
    val dimColor = contentColor.copy(alpha = dimAlpha)
    val litColor = contentColor.copy(alpha = litAlpha)

    val commonModifier = Modifier
        .fillMaxWidth()
        .combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onLongClick = onLongClick,
            onLongClickLabel = "Share lyric",
            onClick = onClick
        )
        .padding(start = if (line.isBackground) 42.dp else 26.dp, end = 24.dp, top = 15.dp, bottom = 15.dp)
        .graphicsLayer {
            this.alpha = alphaState.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
            val s = scaleState.value
            scaleX = s
            scaleY = s
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(singerAlignment.singerPivotX, 0.5f)

            val driftProgress = if (isActive && !isKaraoke) {
                val pos = currentPositionProvider()
                val duration = (lineEndMs - lineStartMs).coerceAtLeast(1)
                ((pos - lineStartMs).toFloat() / duration).coerceIn(0f, 1f)
            } else 0f

            val driftDp = if (isActive && !isKaraoke) {
                -2.5f * easeOutCubic(driftProgress)
            } else 0f

            translationY = driftDp * density
        }

    val mainFontSize = if (line.isBackground) 22.sp else 36.sp
    val activeLineShadow = remember(isActive, isKaraoke, visualStyle, contentColor) {
        if (isActive && !isKaraoke && visualStyle != SpicyVisualStyle.CLASSIC) {
            androidx.compose.ui.graphics.Shadow(
                color = contentColor.copy(alpha = if (visualStyle == SpicyVisualStyle.BLOOM) 0.32f else 0.24f),
                blurRadius = if (visualStyle == SpicyVisualStyle.BLOOM) 22f else 14f
            )
        } else null
    }
    val mainTextStyle = MaterialTheme.typography.headlineMedium.copy(
        fontFamily = GoogleSansFlexNonRounded,
        fontSize = mainFontSize,
        fontWeight = FontWeight.Bold,
        letterSpacing = if (line.isBackground) (-0.2).sp else (-0.45).sp,
        lineHeight = if (line.isBackground) 30.sp else 45.sp,
        textAlign = singerAlignment,
        shadow = activeLineShadow,
        platformStyle = PlatformTextStyle(includeFontPadding = true)
    )

    val bracketTextStyle = MaterialTheme.typography.bodyLarge.copy(
        fontFamily = GoogleSansFlexNonRounded,
        fontSize = 20.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 28.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = true)
    )

    val mainTextLayoutResult = remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    val bracketTextLayoutResult = remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }

    val mainSweepPaint = remember(litColor) { SweepPaint(litColor) }
    val bracketSweepPaint = remember(litColor) { SweepPaint(litColor) }
    val showUnderLineRow = showRomanization &&
        romanizationDisplay == com.lumen.audio.data.lyrics.RomanizationDisplayMode.UNDER_LINE &&
        !line.romanizedContent.isNullOrBlank()
    val beforeBackground = line.backgroundVocals.isNotEmpty() || bracketContent != null

    Column(modifier = commonModifier, horizontalAlignment = singerAlignment.singerHorizontalAlignment) {
        Text(
            text = mainContent,
            style = mainTextStyle,
            color = if (isKaraoke) dimColor else if (isActive) litColor else dimColor,
            onTextLayout = { mainTextLayoutResult.value = it },
            maxLines = Int.MAX_VALUE,
            modifier = if (isKaraoke && isActive) Modifier.karaokeHighlight(
                layoutProvider = { mainTextLayoutResult.value },
                words = displayLineWords,
                positionProvider = { currentPositionProvider().toFloat() },
                sweepPaint = mainSweepPaint,
                wordOffset = 0,
                litColor = litColor,
                glowColor = if (visualStyle == SpicyVisualStyle.CLASSIC) accentColor.copy(alpha = 0.5f) else contentColor,
                visualStyle = visualStyle,
                fontSizeSp = mainFontSize.value,
                allowBloomFlame = visualStyle == SpicyVisualStyle.BLOOM && !line.isBackground
            ) else Modifier
        )
        if (!line.romanizedContent.isNullOrBlank()) {
            SpicyRomanizedRow(
                text = line.romanizedContent,
                romanizedWords = line.romanizedWords,
                visible = showUnderLineRow,
                isActive = isActive,
                isPast = isPast,
                isBackground = line.isBackground,
                beforeBackground = beforeBackground,
                singerAlignment = singerAlignment,
                parentFontSizeSp = mainFontSize.value,
                contentColor = contentColor,
                currentPositionProvider = currentPositionProvider
            )
        }
        for (backing in line.backgroundVocals) {
            BackgroundVocal(backing, currentPositionProvider, contentColor, accentColor, singerAlignment, showRomanization, romanizationDisplay, visualStyle, fadePreviousLines, reading, onClick)
        }
        if (bracketContent != null) {
            AnimatedVisibility(visible = reading || bracketVisible, enter = backingEnter(), exit = backingExit()) {
            Text(
                text = bracketContent,
                style = bracketTextStyle,
                color = if (isKaraoke) dimColor else if (isActive) litColor else dimColor,
                onTextLayout = { bracketTextLayoutResult.value = it },
                maxLines = Int.MAX_VALUE,
                modifier = Modifier.padding(top = 4.dp).then(
                    if (bracketWords.isNotEmpty()) Modifier.karaokeHighlight(
                        layoutProvider = { bracketTextLayoutResult.value },
                        words = bracketWords,
                        positionProvider = { currentPositionProvider().toFloat() },
                        sweepPaint = bracketSweepPaint,
                        wordOffset = 0,
                        litColor = litColor,
                        glowColor = if (visualStyle == SpicyVisualStyle.CLASSIC) accentColor.copy(alpha = 0.4f) else contentColor,
                        visualStyle = visualStyle,
                        fontSizeSp = 20f,
                        allowBloomFlame = visualStyle == SpicyVisualStyle.BLOOM && !line.isBackground
                    ) else Modifier
                )
            )
            }
        }
    }
}

private val SpicyRomanizedEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * 1:1 port of Spikerko/spicy-lyrics RomanizedRow.ts + Mixed.css:
 * - 0.6em bold typography tucked tightly beneath its line (0.06em top, 0.18em bottom, 0dp BeforeBackground).
 * - 0.65 brightness multiplier; dims at rest (0.50 * 0.65) and brightens when active/sung (0.85 * 0.65).
 * - Timed syllable rows sweep left-to-right per syllable on Spicy Lyrics' -20%..100% gradient with no shadow.
 * - Slides out from under its line on toggle ON (500ms + 100ms delay) and collapses in place on toggle OFF.
 */
@Composable
private fun SpicyRomanizedRow(
    text: String,
    romanizedWords: List<LyricWord>,
    visible: Boolean,
    isActive: Boolean,
    isPast: Boolean,
    isBackground: Boolean,
    beforeBackground: Boolean,
    singerAlignment: TextAlign,
    parentFontSizeSp: Float,
    contentColor: Color,
    currentPositionProvider: () -> Int
) {
    val rowFontSizeSp = parentFontSizeSp * 0.6f
    val topMarginDp = (parentFontSizeSp * 0.06f).dp
    val bottomMarginDp = if (beforeBackground) 0.dp else (parentFontSizeSp * 0.18f).dp
    val isTimed = romanizedWords.isNotEmpty()

    // Mixed.css exact alpha levels: lead 0.85 / 0.50, bg-line 0.60 / 0.30, all * 0.65 row opacity.
    val litAlpha = (if (isBackground) 0.60f else 0.85f) * 0.65f
    val dimAlpha = (if (isBackground) 0.30f else 0.50f) * 0.65f
    val litColor = contentColor.copy(alpha = litAlpha)
    val dimColor = contentColor.copy(alpha = dimAlpha)

    val rowProgress = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (visible) {
            tween(durationMillis = 500, delayMillis = 100, easing = SpicyRomanizedEase)
        } else {
            tween(durationMillis = 300, delayMillis = 0, easing = SpicyRomanizedEase)
        },
        label = "SpicyRomanizedTransform"
    )
    val rowOpacity = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (visible) {
            tween(durationMillis = 350, delayMillis = 100, easing = SpicyRomanizedEase)
        } else {
            tween(durationMillis = 120, delayMillis = 0, easing = FastOutSlowInEasing)
        },
        label = "SpicyRomanizedOpacity"
    )

    val layoutResult = remember(text) { androidx.compose.runtime.mutableStateOf<TextLayoutResult?>(null) }
    val sweepPaint = remember(litColor) { SweepPaint(litColor) }

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(
            expandFrom = Alignment.Top,
            animationSpec = tween(durationMillis = 500, delayMillis = 100, easing = SpicyRomanizedEase)
        ),
        exit = shrinkVertically(
            shrinkTowards = Alignment.Top,
            animationSpec = tween(durationMillis = 300, delayMillis = 0, easing = SpicyRomanizedEase)
        )
    ) {
        val romanizedTextStyle = MaterialTheme.typography.titleMedium.copy(
            fontFamily = GoogleSansFlexNonRounded,
            fontSize = rowFontSizeSp.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = (rowFontSizeSp * 1.32f).sp,
            textAlign = singerAlignment,
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )
        Text(
            text = "$text ",
            style = romanizedTextStyle,
            color = when {
                isTimed && isActive -> dimColor
                isActive || isPast -> litColor
                else -> dimColor
            },
            onTextLayout = { layoutResult.value = it },
            maxLines = Int.MAX_VALUE,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topMarginDp, bottom = bottomMarginDp)
                .graphicsLayer {
                    val p = rowProgress.value.coerceIn(0f, 1f)
                    alpha = rowOpacity.value.coerceIn(0f, 1f)
                    val s = 0.8f + 0.2f * p
                    scaleX = s
                    scaleY = s
                    translationY = -(1f - p) * (rowFontSizeSp * 0.6f).sp.toPx()
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(singerAlignment.singerPivotX, 0f)
                }
                .then(
                    if (isTimed && isActive) Modifier.karaokeHighlight(
                        layoutProvider = { layoutResult.value },
                        words = romanizedWords,
                        positionProvider = { currentPositionProvider().toFloat() },
                        sweepPaint = sweepPaint,
                        wordOffset = 0,
                        litColor = litColor,
                        glowColor = Color.Transparent
                    ) else Modifier
                )
        )
    }
}

/** Cache glyph, wrapping and bidi geometry; playback state is read only while drawing. */
private fun Modifier.karaokeHighlight(
    layoutProvider: () -> TextLayoutResult?,
    words: List<LyricWord>,
    positionProvider: () -> Float,
    sweepPaint: SweepPaint,
    wordOffset: Int,
    litColor: Color,
    glowColor: Color,
    visualStyle: SpicyVisualStyle = SpicyVisualStyle.CLASSIC,
    fontSizeSp: Float = 36f,
    allowBloomFlame: Boolean = false
): Modifier = drawWithCache {
    val layout = layoutProvider()
    val fontSizePx = fontSizeSp.sp.toPx()
    val fixedFeather = if (visualStyle == SpicyVisualStyle.BLOOM && glowColor != Color.Transparent) {
        (SpicyLyricsPhysics.BLOOM_FADE_EM * fontSizePx).coerceIn(12f, 96f)
    } else 0f
    val sweep = layout?.let {
        KaraokeSweep(
            words = words,
            textLength = it.layoutInput.text.length,
            wordOffset = wordOffset,
            fixedFeatherPx = fixedFeather,
            layoutText = it.layoutInput.text.text,
            fontSizePx = fontSizePx,
            allowBloomFlame = allowBloomFlame
        ) { index ->
            val box = it.getBoundingBox(index)
            val line = it.getLineForOffset(index)
            KaraokeSweep.Glyph(box.left, box.right, it.getLineTop(line), it.getLineBottom(line),
                line, it.getBidiRunDirection(index) == ResolvedTextDirection.Rtl)
        }
    }
    val staticGlow = androidx.compose.ui.graphics.Shadow(glowColor, blurRadius = 18f)
    onDrawWithContent {
        drawContent()
        if (layout != null && sweep != null) {
            sweep.update(positionProvider())
            try {
                drawKaraokeSweep(layout, sweep, litColor, glowColor, staticGlow, sweepPaint, visualStyle, fontSizePx)
            } catch (_: Exception) {
                sweepPaint.disableShader()
                drawKaraokeSweep(layout, sweep, litColor, glowColor, staticGlow, sweepPaint, visualStyle, fontSizePx)
            }
        }
    }
}

private fun ContentDrawScope.drawKaraokeSweep(
    layout: TextLayoutResult,
    sweep: KaraokeSweep,
    color: Color,
    glowBaseColor: Color,
    staticGlow: androidx.compose.ui.graphics.Shadow,
    sweepPaint: SweepPaint,
    visualStyle: SpicyVisualStyle,
    fontSizePx: Float
) {
    val allowMotion = glowBaseColor != Color.Transparent && visualStyle != SpicyVisualStyle.CLASSIC
    if (!allowMotion) {
        // Fast batched path for Classic mode and RomanizedRow.Timed (zero shadow).
        var completedLeft = 0f
        var completedRight = 0f
        var completedTop = 0f
        var completedBottom = 0f
        var completedLine = -1
        for (spanIndex in sweep.spans.indices) {
            val span = sweep.spans[spanIndex]
            val progress = sweep.progress[span.word]
            val front = span.front(progress)
            if (progress >= 1f || front >= span.width + span.feather) {
                if (completedLine == span.visualLine && span.left <= completedRight + 1f) {
                    completedRight = maxOf(completedRight, span.right)
                } else {
                    if (completedLine >= 0) drawLitClip(layout, color, staticGlow,
                        completedLeft, completedTop, completedRight, completedBottom)
                    completedLeft = span.left
                    completedRight = span.right
                    completedTop = span.top
                    completedBottom = span.bottom
                    completedLine = span.visualLine
                }
            } else {
                if (completedLine >= 0) drawLitClip(layout, color, staticGlow,
                    completedLeft, completedTop, completedRight, completedBottom)
                completedLine = -1
                if (progress <= 0f || front <= 0f) continue
                val start = if (span.rtl) span.right - front else span.left + front - span.feather
                val brush = sweepPaint.update(start, span.feather, span.rtl)
                clipRect(span.left, span.top, span.right, span.bottom) {
                    drawText(layout, brush = brush, shadow = staticGlow)
                }
            }
        }
        if (completedLine >= 0) drawLitClip(layout, color, staticGlow,
            completedLeft, completedTop, completedRight, completedBottom)
        return
    }

    // Spicy Lyrics Bloom & Spring per-word draw-phase lift, held-word bloom emphasis, and luminous white glow.
    val padY = fontSizePx * 0.25f
    if (visualStyle == SpicyVisualStyle.BLOOM) {
        for (letter in sweep.flameLetters) {
            val span = sweep.spans[letter.spanIndex]
            val progress = sweep.progress[letter.wordIndex]
            val front = span.front(progress)
            val edgeX = span.left + front
            if (edgeX <= letter.left) continue

            val frameIndex = letter.frameIndex
            val wordScale = sweep.flameScale[frameIndex]
            val offsetX = sweep.flameOffsetXEm[frameIndex] * fontSizePx
            val offsetY = sweep.flameOffsetYEm[frameIndex] * fontSizePx
            val glowAlpha = sweep.flameGlowAlpha[frameIndex]
            val shadow = if (glowAlpha > 0.01f) {
                androidx.compose.ui.graphics.Shadow(
                    glowBaseColor.copy(alpha = glowAlpha),
                    blurRadius = (fontSizePx * 0.17f + 1f).coerceIn(6f, 26f)
                )
            } else null
            val brush = if (edgeX < letter.right + span.feather) {
                sweepPaint.update(edgeX - span.feather, span.feather, rtl = false)
            } else null
            drawBloomFlameGlyph(
                layout = layout,
                left = letter.left,
                top = letter.top,
                right = letter.right,
                bottom = letter.bottom,
                scaleFactor = wordScale,
                offsetX = offsetX,
                offsetY = offsetY,
                shadow = shadow,
                brush = brush,
                color = color
            )
        }
    }

    for (spanIndex in sweep.spans.indices) {
        val span = sweep.spans[spanIndex]
        val wIdx = span.word
        if (visualStyle == SpicyVisualStyle.BLOOM && sweep.isFlameWord(wIdx)) continue
        val progress = sweep.progress[wIdx]
        val linear = sweep.linearProgress[wIdx]
        val elapsed = sweep.elapsedMs[wIdx]
        val dur = sweep.durationMs[wIdx]
        val front = span.front(progress)
        if (progress <= 0f || front <= 0f) continue

        val liftPx: Float
        val wordScale: Float
        val glowAlpha: Float
        val glowRadius: Float
        if (visualStyle == SpicyVisualStyle.BLOOM) {
            liftPx = SpicyLyricsPhysics.bloomLiftEm(elapsed) * fontSizePx
            wordScale = SpicyLyricsPhysics.bloomWordScale(linear, dur)
            glowAlpha = SpicyLyricsPhysics.bloomGlowAlpha(linear, dur)
            glowRadius = (fontSizePx * 0.17f + 1f).coerceIn(6f, 26f)
        } else {
            liftPx = SpicyLyricsPhysics.springWordYOffsetEm(linear) * fontSizePx
            wordScale = SpicyLyricsPhysics.springWordScale(linear)
            glowAlpha = SpicyLyricsPhysics.springWordGlowAlpha(linear)
            glowRadius = (4f + 10f * (glowAlpha / 0.42f)).coerceIn(4f, 16f)
        }
        val wordShadow = if (glowAlpha > 0.01f) {
            androidx.compose.ui.graphics.Shadow(glowBaseColor.copy(alpha = glowAlpha), blurRadius = glowRadius)
        } else null

        val pivotX = (span.left + span.right) * 0.5f
        val pivotY = span.top + (span.bottom - span.top) * 0.80f // Mixed.css transform-origin: 50% 80%
        withTransform({
            if (liftPx != 0f) translate(left = 0f, top = liftPx)
            if (wordScale != 1f) scale(wordScale, wordScale, pivot = Offset(pivotX, pivotY))
        }) {
            if (progress >= 1f || front >= span.width + span.feather) {
                clipRect(span.left - 2f, span.top - padY, span.right + 2f, span.bottom + padY) {
                    drawText(layout, color = color, shadow = wordShadow)
                }
            } else {
                val start = if (span.rtl) span.right - front else span.left + front - span.feather
                val brush = sweepPaint.update(start, span.feather, span.rtl)
                clipRect(span.left - 2f, span.top - padY, span.right + 2f, span.bottom + padY) {
                    drawText(layout, brush = brush, shadow = wordShadow)
                }
            }
        }
    }
}

private fun ContentDrawScope.drawBloomFlameGlyph(
    layout: TextLayoutResult,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    scaleFactor: Float,
    offsetX: Float,
    offsetY: Float,
    shadow: androidx.compose.ui.graphics.Shadow?,
    brush: Brush?,
    color: Color
) {
    val pivotX = (left + right) * 0.5f
    val pivotY = top + (bottom - top) * 0.8f
    val transformedLeft = pivotX + (left - pivotX) * scaleFactor + offsetX
    val transformedRight = pivotX + (right - pivotX) * scaleFactor + offsetX
    val transformedTop = pivotY + (top - pivotY) * scaleFactor + offsetY
    val transformedBottom = pivotY + (bottom - pivotY) * scaleFactor + offsetY
    val shadowPadding = if (shadow == null) 1f else shadow.blurRadius * 2f

    // Establish the clip before the local letter transform so neighboring glyphs
    // remain in the original text layout while this glyph grows and lifts.
    clipRect(
        transformedLeft - shadowPadding,
        transformedTop - shadowPadding,
        transformedRight + shadowPadding,
        transformedBottom + shadowPadding
    ) {
        withTransform({
            translate(left = offsetX, top = offsetY)
            scale(scaleFactor, scaleFactor, pivot = Offset(pivotX, pivotY))
        }) {
            if (brush == null) drawText(layout, color = color, shadow = shadow)
            else drawText(layout, brush = brush, shadow = shadow)
        }
    }
}

private fun ContentDrawScope.drawLitClip(
    layout: TextLayoutResult,
    color: Color,
    glow: androidx.compose.ui.graphics.Shadow,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float
) {
    clipRect(left, top, right, bottom) { drawText(layout, color = color, shadow = glow) }
}

// ════════════════════════════════════════════════════════════════════════════════
// ─ Spicy Lyrics 3-Dot Glowing Musical Interlude (`DotAnimations`)
// ════════════════════════════════════════════════════════════════════════════════

@Composable
private fun InterludeItem(
    isActive: Boolean,
    currentPositionProvider: () -> Int,
    line: LyricLine,
    nextLineStartMs: Long,
    visualStyle: SpicyVisualStyle,
    accentColor: Color,
    contentColor: Color
) {
    val duration = (nextLineStartMs - line.startTimeMs).coerceAtLeast(1L)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 28.dp, end = 24.dp, top = 22.dp, bottom = 22.dp)
            .height(34.dp)
    ) {
        val elapsedMs = if (isActive) currentPositionProvider() - line.startTimeMs else 0L
        val progress = (elapsedMs.toFloat() / duration).coerceIn(0f, 1f)
        val isBloom = visualStyle == SpicyVisualStyle.BLOOM
        val groupScale = if (isBloom) {
            SpicyLyricsPhysics.bloomInterludeGroupScale(elapsedMs.toFloat(), duration.toFloat())
        } else 1f
        val groupOpacity = if (isBloom) {
            SpicyLyricsPhysics.bloomInterludeGroupOpacity(elapsedMs.toFloat(), duration.toFloat())
        } else 1f
        val baseRadius = 7.dp.toPx()
        val spacing = 22.dp.toPx()
        val cy = size.height * 0.55f
        val emPx = 36.dp.toPx()
        val groupCenterX = baseRadius + spacing

        for (i in 0..2) {
            val scale = if (isBloom) groupScale else SpicyLyricsPhysics.interludeDotScale(i, progress)
            val yOffset = if (isBloom) 0f else
                SpicyLyricsPhysics.interludeDotYOffsetFraction(i, progress) * emPx
            val alpha = (
                if (isBloom) {
                    SpicyLyricsPhysics.bloomInterludeDotOpacity(i, elapsedMs.toFloat(), duration.toFloat())
                } else {
                    SpicyLyricsPhysics.interludeDotOpacity(i, progress)
                }
            ) * groupOpacity
            val radius = baseRadius * scale
            val baseCenterX = baseRadius + i * spacing
            val cx = if (isBloom) {
                groupCenterX + (baseCenterX - groupCenterX) * groupScale
            } else baseCenterX
            val center = Offset(cx, cy + yOffset)

            // Soft Spicy Lyrics luminous white glow behind active dot
            if (alpha > 0.45f) {
                val glowAlpha = ((alpha - 0.35f) / 0.65f) * 0.45f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(contentColor.copy(alpha = glowAlpha), Color.Transparent),
                        center = center,
                        radius = radius * 2.8f
                    ),
                    radius = radius * 2.8f,
                    center = center
                )
            }
            drawCircle(
                color = contentColor.copy(alpha = alpha),
                radius = radius,
                center = center
            )
        }
    }
}

// ════════════════════════════════════════════════════════════════════════════════
// ─ Error State Composable
// ════════════════════════════════════════════════════════════════════════════════

@Composable
internal fun LyricsErrorState(
    message: String,
    onRetry: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val textColor = if (isDark) {
        Color.White.copy(alpha = 0.85f)
    } else {
        Color(0xFF1C1B1F).copy(alpha = 0.85f)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            color = textColor,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Button(onClick = onRetry) {
            Text("Retry")
        }
    }
}

// ════════════════════════════════════════════════════════════════════════════════
// ─ Helper Functions
// ════════════════════════════════════════════════════════════════════════════════

private val TextAlign.singerPivotX: Float
    get() = when (this) {
        TextAlign.Center -> 0.5f
        TextAlign.End -> 1f
        else -> 0f
    }

private val TextAlign.singerHorizontalAlignment: Alignment.Horizontal
    get() = when (this) {
        TextAlign.Center -> Alignment.CenterHorizontally
        TextAlign.End -> Alignment.End
        else -> Alignment.Start
    }

private fun backingEnter() =
    fadeIn(tween(LyricsMotionSpec.BG_ENTER_MS.toInt(), easing = LyricsMotionSpec.TransitionEasing)) +
        expandVertically(spring(dampingRatio = 0.75f, stiffness = 400f), expandFrom = Alignment.Top)

private fun backingExit() =
    fadeOut(tween(LyricsMotionSpec.BG_EXIT_MS.toInt(), easing = LyricsMotionSpec.TransitionEasing)) +
        shrinkVertically(spring(dampingRatio = 1f, stiffness = 1500f), shrinkTowards = Alignment.Top)

private suspend fun performSmoothedScroll(
    listState: androidx.compose.foundation.lazy.LazyListState,
    activeIndex: Int,
    scrollDurationMs: Int
) {
    val visibleItem = listState.layoutInfo.visibleItemsInfo
        .firstOrNull { it.index == activeIndex }

    val viewportHeight = listState.layoutInfo.viewportEndOffset -
            listState.layoutInfo.viewportStartOffset

    if (visibleItem != null && viewportHeight > 0) {
        val targetCenterOffset = visibleItem.offset -
                (listState.layoutInfo.viewportStartOffset + (viewportHeight - visibleItem.size) / 2)

        if (targetCenterOffset != 0) {
            var previousValue = 0f
            val animState = AnimationState(initialValue = 0f)

            listState.scroll {
                animState.animateTo(
                    targetValue = targetCenterOffset.toFloat(),
                    animationSpec = tween(
                        durationMillis = scrollDurationMs,
                        easing = LyricsMotionSpec.ScrollEasing
                    )
                ) {
                    val delta = this.value - previousValue
                    scrollBy(delta)
                    previousValue = this.value
                }
            }
        }
    } else {
        listState.animateScrollToItem(
            index = activeIndex,
            scrollOffset = -(viewportHeight / 2).coerceAtLeast(0)
        )
    }
}

private fun bloomScrollDurationMs(
    activeIndex: Int,
    lyrics: List<LyricLine>,
    timeline: LyricsMotionTimeline
): Int {
    if (activeIndex !in lyrics.indices) return LyricsMotionSpec.SCROLL_DURATION_MS.toInt()
    val targetLine = lyrics[activeIndex]
    if (targetLine.isBackground || targetLine.isInterlude) return LyricsMotionSpec.SCROLL_DURATION_MS.toInt()
    val previousMainIndex = (activeIndex - 1 downTo 0).firstOrNull {
        !lyrics[it].isBackground && !lyrics[it].isInterlude
    }
        ?: return LyricsMotionSpec.SCROLL_DURATION_MS.toInt()
    val roomMs = (targetLine.startTimeMs - timeline.sweepEndAt(previousMainIndex))
        .coerceIn(200L, 750L)
    val share = (roomMs - 200L) / 550f
    return (480f + 270f * share).roundToInt()
}

/**
 * Cubic easing out curve for smooth animations
 */
private fun easeOutCubic(t: Float): Float {
    val clampedT = t.coerceIn(0f, 1f)
    val f = clampedT - 1f
    return f * f * f + 1f
}

@Composable
internal fun LyricsRomanizePill(
    showRomanization: Boolean,
    romanizationDisplay: com.lumen.audio.data.lyrics.RomanizationDisplayMode,
    contentColor: Color,
    contentSecondary: Color,
    dynamicAccentColor: Color,
    onToggleRomanization: () -> Unit,
    onToggleRomanizationDisplay: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(50))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = onToggleRomanization,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            modifier = Modifier.height(36.dp)
        ) {
            Text(
                text = if (showRomanization) "Romanize • On" else "Romanize",
                color = if (showRomanization) dynamicAccentColor else contentColor,
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false
            )
        }
        if (showRomanization) {
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(16.dp)
                    .background(contentColor.copy(alpha = 0.22f))
            )
            TextButton(
                onClick = onToggleRomanizationDisplay,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text(
                    text = if (romanizationDisplay == com.lumen.audio.data.lyrics.RomanizationDisplayMode.UNDER_LINE) "Under" else "Replace",
                    color = contentSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun LyricsBottomControls(
    store: LyricsOffsetStore,
    trackKey: String,
    contentColor: Color,
    dynamicAccentColor: Color,
    showRomanization: Boolean,
    romanizationDisplay: com.lumen.audio.data.lyrics.RomanizationDisplayMode,
    onToggleRomanization: (() -> Unit)?,
    onToggleRomanizationDisplay: (() -> Unit)?,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val value by remember(store, trackKey) { store.observe(trackKey) }.collectAsState()
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (onToggleRomanization != null && onToggleRomanizationDisplay != null) {
            LyricsRomanizePill(
                showRomanization = showRomanization,
                romanizationDisplay = romanizationDisplay,
                contentColor = contentColor,
                contentSecondary = contentColor.copy(alpha = 0.72f),
                dynamicAccentColor = dynamicAccentColor,
                onToggleRomanization = onToggleRomanization,
                onToggleRomanizationDisplay = onToggleRomanizationDisplay
            )
        }
        Row(
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(50))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for ((label, delta) in listOf("-0.5s" to -500L, "-50ms" to -50L, "reset" to 0L, "+50ms" to 50L, "+0.5s" to 500L)) {
                TextButton(
                    onClick = { onInteraction(); if (delta == 0L) store.setOffset(trackKey, 0) else store.adjustOffset(trackKey, delta) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(
                        text = if (label == "reset") (if (value > 0) "+" else "") + value + "ms" else label,
                        color = contentColor,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun BackgroundVocal(
    line: LyricLine,
    position: () -> Int,
    color: Color,
    accent: Color,
    parentAlignment: TextAlign,
    showRomanization: Boolean,
    romanizationDisplay: com.lumen.audio.data.lyrics.RomanizationDisplayMode,
    visualStyle: SpicyVisualStyle,
    fadePreviousLines: Boolean,
    reading: Boolean,
    onClick: () -> Unit
) {
    val latestPosition = rememberUpdatedState(position)
    val endMs = remember(line) { getLineSweepEndTimeMs(line, line.startTimeMs + 2_000L) }
    val active by remember(line) { derivedStateOf {
        LyricsMotionSpec.activeBackingAt(latestPosition.value().toLong(), line.startTimeMs, endMs)
    } }
    val visible by remember(line) { derivedStateOf {
        LyricsMotionSpec.visibleBackingAt(latestPosition.value().toLong(), line.startTimeMs, endMs)
    } }
    AnimatedVisibility(visible = reading || visible, enter = backingEnter(), exit = backingExit()) {
        LyricLineItem(
            line = line.copy(isBackground = true, backgroundVocals = emptyList()),
            isActive = active,
            isPast = false,
            currentPositionProvider = position,
            lineStartMs = line.startTimeMs,
            lineEndMs = endMs,
            contentColor = color,
            accentColor = accent,
            onClick = onClick,
            singerAlignment = remember(line, parentAlignment) {
                if (line.agent == null) parentAlignment else resolveSingerAlignments(listOf(line)).single()
            },
            showRomanization = showRomanization,
            romanizationDisplay = romanizationDisplay,
            visualStyle = visualStyle,
            fadePreviousLines = fadePreviousLines
        )
    }
}

private val BackgroundSpringEasing = androidx.compose.animation.core.Easing { fraction ->
    if (fraction >= 1f) 1f else (1.0 - kotlin.math.exp(-7.0 * fraction) * kotlin.math.cos(8.0 * fraction)).toFloat()
}

private class SweepPaint(color: Color) {
    private val matrix = android.graphics.Matrix()
    private val fallback = android.graphics.LinearGradient(0f, 0f, 1f, 0f, color.toArgb(), Color.Transparent.toArgb(), android.graphics.Shader.TileMode.CLAMP)
    private val fallbackBrush = ShaderBrush(fallback)
    private val tint = color.toArgb()
    private var runtime = if (Build.VERSION.SDK_INT >= 33) SweepShader.cached else null
    fun disableShader() { runtime = null }
    fun update(start: Float, feather: Float, rtl: Boolean): Brush {
        val current = runtime
        if (Build.VERSION.SDK_INT >= 33 && current != null) {
            try { return current.update(start, feather, rtl, tint) } catch (_: Exception) { runtime = null }
        }
        matrix.setScale(if (rtl) -feather else feather, 1f)
        matrix.postTranslate(if (rtl) start + feather else start, 0f)
        fallback.setLocalMatrix(matrix)
        return fallbackBrush
    }
}

@androidx.annotation.RequiresApi(33)
private class SweepShader private constructor(private val shader: android.graphics.RuntimeShader) {
    private val brush = ShaderBrush(shader)
    fun update(start: Float, feather: Float, rtl: Boolean, tint: Int): Brush {
        shader.setColorUniform("tint", tint)
        shader.setFloatUniform("front", start)
        shader.setFloatUniform("feather", feather)
        shader.setFloatUniform("direction", if (rtl) 1f else 0f)
        return brush
    }
    companion object {
        private const val SOURCE = "uniform float front; uniform float feather; uniform float direction; layout(color) uniform half4 tint; half4 main(float2 point) { float coverage = smoothstep(front, front + feather, point.x); coverage = mix(1.0 - coverage, coverage, direction); return tint * coverage; }"
        val cached: SweepShader? by lazy {
            try { SweepShader(android.graphics.RuntimeShader(SOURCE)) } catch (_: Exception) { null }
        }
    }
}
