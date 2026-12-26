package com.lumen.audio.ui.player

import com.lumen.audio.ui.canvas.LocalPlayerCanvas
import com.lumen.audio.ui.player.canvas.CanvasArtwork
import com.lumen.audio.model.ArtistCredit
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import com.lumen.audio.data.lyrics.LyricsOffsetStore
import com.lumen.audio.data.lyrics.LyricsFileFormat
import com.lumen.audio.data.lyrics.LrcParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.rememberCoroutineScope
import com.lumen.audio.data.lyrics.LyricsQolPreferences
import com.lumen.audio.data.lyrics.rememberLyricsQolState
import com.lumen.audio.data.lyrics.MetadataRepair
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lumen.audio.R
import com.lumen.audio.data.lyrics.LyricLine
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.player.betterlyrics.BetterLyricsMiniPlayer
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FullScreenLyricsOverlay(
    currentSong: SongItem?,
    syncedLyrics: List<LyricLine>?,
    plainLyrics: String?,
    isLoading: Boolean,
    lyricsError: Throwable?,
    currentPositionProvider: () -> Int,
    isPlaying: Boolean,
    durationMs: Int,
    isVideoModeEnabled: Boolean,
    onVideoModeChanged: (Boolean) -> Unit,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    isFavorite: Boolean,
    onFavoriteClick: () -> Unit,
    contentReady: Boolean,
    backgroundBrush: Brush,
    revealProgressProvider: () -> Float,
    transportControls: @Composable (resetTimer: () -> Unit) -> Unit,
    contentColor: Color,
    contentSecondary: Color,
    dynamicAccentColor: Color,
    onRetryLyrics: () -> Unit,
    onFetchLyrics: () -> Unit,
    onSeekTo: (Int) -> Unit,
    providerResults: Map<String, LyricsResult>,
    selectedProvider: String?,
    onProviderSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    trackKey: String? = null,
    romanizationEnabled: Boolean = false,
    onClose: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val qol = rememberLyricsQolState(context)
    val showRomanization = romanizationEnabled || qol.romanizationEnabled
    val resolvedKey = remember(trackKey, currentSong) {
        currentSong?.let { MetadataRepair().repair(it.title, it.artist, null, it.duration, it.path, it.videoId).getCacheKey() } ?: trackKey
    }
    var showEditor by remember(resolvedKey) { mutableStateOf(false) }
    var shareMode by remember(resolvedKey) { mutableStateOf(false) }
    var selectedLines by remember(resolvedKey, syncedLyrics, plainLyrics) { mutableStateOf(emptySet<Int>()) }
    val quoteLines = remember(syncedLyrics, plainLyrics) {
        syncedLyrics?.takeIf { it.isNotEmpty() }?.map { if (it.isInterlude) "" else it.content }
            ?: plainLyrics.orEmpty().lines()
    }
    fun selectLine(index: Int) {
        if (index in selectedLines) {
            selectedLines = selectedLines - index
            return
        }
        val requested = selectedLines + index
        if (LyricShareCardRenderer.canSelect(quoteLines, requested)) {
            shareMode = true
            selectedLines = requested
        } else {
            com.lumen.audio.ui.SnackbarController.showMessage("Select up to 12 lines and 450 characters")
        }
    }
    fun leaveShareMode() {
        shareMode = false
        selectedLines = emptySet()
    }
    androidx.activity.compose.BackHandler(enabled = shareMode, onBack = ::leaveShareMode)
    var controlsVisible by remember { mutableStateOf(true) }
    val handler = remember { Handler(Looper.getMainLooper()) }
    val hideControls = remember { Runnable { controlsVisible = false } }
    val resetTimer = remember(handler) { { handler.removeCallbacks(hideControls); controlsVisible = true; handler.postDelayed(hideControls, 3000L); Unit } }
    DisposableEffect(currentSong, handler) {
        resetTimer()
        onDispose { handler.removeCallbacks(hideControls) }
    }
    val isEmptyLyrics = syncedLyrics.isNullOrEmpty() && plainLyrics.isNullOrBlank()
    val effectiveControlsVisible = controlsVisible || isEmptyLyrics
    val headerAlpha = animateFloatAsState(if (effectiveControlsVisible) 1f else 0f, tween(180), label = "LyricsControls")
    val grain = remember(qol.lyricsFilmGrainEnabled) { if (qol.lyricsFilmGrainEnabled && Build.VERSION.SDK_INT >= 33) LyricsGrain.cached else null }
    val consumeClicks = remember { MutableInteractionSource() }
    var showProvidersSheet by remember { mutableStateOf(false) }
    var betterLyricsMode by remember(resolvedKey) { mutableStateOf(false) }
    var showShareStudio by remember(resolvedKey) { mutableStateOf(false) }
    val betterLyricsLines = remember(syncedLyrics, plainLyrics) {
        syncedLyrics?.filterNot { it.isInterlude && it.content.isBlank() }?.takeIf { it.isNotEmpty() }
            ?: plainLyrics.orEmpty().lines().mapIndexedNotNull { index, line ->
                line.trim().takeIf { it.isNotEmpty() }?.let { LyricLine(index * 4000L, it) }
            }
    }

    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
        }
    }

    Box(
        modifier = modifier
            .graphicsLayer { alpha = revealProgressProvider().coerceIn(0f, 1f) }
            .background(backgroundBrush)
            .spicyDynamicBackdrop(
                accentColor = dynamicAccentColor,
                enabled = contentReady && qol.visualStyle != com.lumen.audio.data.lyrics.SpicyVisualStyle.CLASSIC,
                positionProvider = currentPositionProvider
            )
            .lyricsGrain(grain, currentPositionProvider)
            .pointerInput(resetTimer) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed }) {
                            handler.removeCallbacks(hideControls)
                            handler.postDelayed(hideControls, 3000L)
                        }
                    }
                }
            }
            .clickable(
                interactionSource = consumeClicks,
                indication = null,
                onClick = {
                    controlsVisible = !controlsVisible
                    handler.removeCallbacks(hideControls)
                    if (controlsVisible) handler.postDelayed(hideControls, 3000L)
                }
            )
            .windowInsetsPadding(
                WindowInsets.statusBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            )
            .navigationBarsPadding()
            .padding(top = 24.dp, bottom = 12.dp)
    ) {
        val toggleRomanization = {
            resetTimer()
            LyricsQolPreferences.setRomanization(context, !showRomanization)
        }
        val toggleRomanizationDisplay = {
            resetTimer()
            val next = if (qol.romanizationDisplay == com.lumen.audio.data.lyrics.RomanizationDisplayMode.UNDER_LINE) {
                com.lumen.audio.data.lyrics.RomanizationDisplayMode.REPLACE
            } else {
                com.lumen.audio.data.lyrics.RomanizationDisplayMode.UNDER_LINE
            }
            LyricsQolPreferences.setRomanizationDisplay(context, next)
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Left-aligned Title + Artist header beside the flying 48.dp ArtworkPager thumbnail (tap thumbnail to exit lyrics)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 56.dp, height = 48.dp)
                        .then(
                            if (onClose != null) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onClose
                                )
                            } else Modifier
                        )
                )

                Column(
                    horizontalAlignment = Alignment.Start,
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            val progress = revealProgressProvider().coerceIn(0f, 1f)
                            alpha = progress
                            translationX = -12.dp.toPx() * (1f - progress)
                        }
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = currentSong?.title ?: "Unknown Title",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = contentColor,
                        maxLines = 1,
                        modifier = Modifier.basicMarqueeWithFadedEdges(edgeWidth = 6.dp)
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = ArtistCredit.display(currentSong?.artist),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box(
                    modifier = Modifier
                        .width(132.dp)
                        .graphicsLayer { alpha = headerAlpha.value },
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            enabled = effectiveControlsVisible && betterLyricsLines.isNotEmpty(),
                            onClick = { resetTimer(); betterLyricsMode = !betterLyricsMode }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = if (betterLyricsMode) "Exit BetterLyrics mode" else "Open BetterLyrics mode",
                                tint = if (betterLyricsMode) dynamicAccentColor else contentColor.copy(alpha = 0.85f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(
                            enabled = effectiveControlsVisible && betterLyricsLines.isNotEmpty(),
                            onClick = { resetTimer(); showShareStudio = true }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = "Open Share Studio",
                                tint = contentColor.copy(alpha = 0.85f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(enabled = effectiveControlsVisible, onClick = { resetTimer(); showProvidersSheet = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Lyrics Options",
                                tint = contentColor.copy(alpha = 0.85f),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .graphicsLayer {
                        val progress = revealProgressProvider().coerceIn(0f, 1f)
                        translationY = 24.dp.toPx() * (1f - progress)
                        scaleX = 0.96f + 0.04f * progress
                        scaleY = scaleX
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    !contentReady -> Unit

                    betterLyricsMode && betterLyricsLines.isNotEmpty() -> {
                        BetterLyricsMiniPlayer(
                            song = currentSong,
                            lyricsOffsetKey = resolvedKey.takeUnless { syncedLyrics.isNullOrEmpty() },
                            lyrics = betterLyricsLines,
                            isPlaying = isPlaying,
                            currentPositionProvider = currentPositionProvider,
                            durationMs = durationMs,
                            onSeekTo = onSeekTo,
                            onNext = onNextClick,
                            onPrevious = onPreviousClick,
                            onTogglePlay = onPlayPauseClick,
                            isFavorite = isFavorite,
                            onToggleFavorite = onFavoriteClick,
                            isVideoModeEnabled = isVideoModeEnabled,
                            onVideoModeChanged = onVideoModeChanged,
                            contentColor = contentColor,
                            dynamicAccentColor = dynamicAccentColor,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    !syncedLyrics.isNullOrEmpty() -> {
                        SyncedLyricsCompose(
                            onSeekTo = { resetTimer(); onSeekTo(it) },
                            lyrics = syncedLyrics,
                            currentPositionProvider = currentPositionProvider,
                            isPlaying = isPlaying,
                            contentColor = contentColor,
                            dynamicAccentColor = dynamicAccentColor,
                            currentSong = currentSong,
                            selectedProvider = selectedProvider,
                            providerResults = providerResults,
                            modifier = Modifier.fillMaxSize(),
                            trackKey = resolvedKey,
                            showSyncControls = false,
                            onInteraction = resetTimer,
                            romanizationEnabled = showRomanization,
                            onToggleRomanization = toggleRomanization,
                            onToggleRomanizationDisplay = toggleRomanizationDisplay,
                            selectionMode = shareMode,
                            selectedLineIndices = selectedLines,
                            onLineSelected = ::selectLine,
                            onLineLongPress = ::selectLine
                        )
                    }

                    !plainLyrics.isNullOrBlank() -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 96.dp)
                            ) {
                                if (shareMode) {
                                    quoteLines.forEachIndexed { index, line ->
                                        Text(line, color = contentColor, style = MaterialTheme.typography.titleLarge,
                                            modifier = Modifier.fillMaxWidth()
                                                .background(if (index in selectedLines) dynamicAccentColor.copy(alpha = 0.2f) else Color.Transparent)
                                                .clickable { selectLine(index) }.padding(vertical = 10.dp))
                                    }
                                } else {
                                    val plainRows by androidx.compose.runtime.produceState(plainLyrics.lines().map { it to (null as String?) }, plainLyrics, qol, showRomanization) {
                                        value = withContext(Dispatchers.Default) { plainLyrics.lines().map { rawLine ->
                                            val rom = if (showRomanization) com.lumen.audio.data.lyrics.LyricsRomanizer.romanize(
                                                rawLine, qol.copy(romanizationEnabled = true)
                                            ).trim() else ""
                                            val distinct = rom.takeIf {
                                                it.isNotEmpty() &&
                                                    com.lumen.audio.data.lyrics.LyricsRomanizer.bare(it) !=
                                                    com.lumen.audio.data.lyrics.LyricsRomanizer.bare(rawLine)
                                            }
                                            rawLine to distinct
                                        } }
                                    }
                                    plainRows.forEachIndexed { index, (orig, rom) ->
                                        val lineGesture = Modifier.combinedClickable(
                                            onClick = { resetTimer() }, onLongClickLabel = "Share lyric",
                                            onLongClick = { selectLine(index) }
                                        )
                                        if (orig.isBlank()) {
                                            Spacer(modifier = Modifier.height(14.dp))
                                        } else if (showRomanization && qol.romanizationDisplay == com.lumen.audio.data.lyrics.RomanizationDisplayMode.REPLACE && rom != null) {
                                            Text(
                                                text = rom,
                                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                                color = contentColor.copy(alpha = 0.9f),
                                                modifier = lineGesture.padding(vertical = 4.dp)
                                            )
                                        } else {
                                            Text(
                                                text = orig,
                                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                                color = contentColor.copy(alpha = 0.9f),
                                                modifier = lineGesture.padding(top = 4.dp)
                                            )
                                            if (showRomanization && rom != null) {
                                                Text(
                                                    text = rom,
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontSize = (MaterialTheme.typography.titleLarge.fontSize.value * 0.6f).sp,
                                                        fontWeight = FontWeight.Bold
                                                    ),
                                                    color = contentColor.copy(alpha = 0.85f * 0.65f),
                                                    modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                LyricsMetadataFooter(
                                    currentSong = currentSong,
                                    selectedProvider = selectedProvider,
                                    providerResults = providerResults,
                                    contentColor = contentColor
                                )
                            }
                        }
                    }

                    isLoading -> {
                        CircularProgressIndicator(color = dynamicAccentColor)
                    }

                    lyricsError != null -> {
                        LyricsErrorState(
                            message = lyricsError.message ?: "Lyrics not found",
                            onRetry = { resetTimer(); onRetryLyrics() }
                        )
                    }

                    else -> {
                        LyricsErrorState(
                            message = "Lyrics are not loaded yet",
                            onRetry = { resetTimer(); onFetchLyrics() }
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = !shareMode && effectiveControlsVisible,
                enter = fadeIn(tween(260)) + androidx.compose.animation.expandVertically(
                    animationSpec = tween(260), expandFrom = Alignment.Bottom
                ),
                exit = fadeOut(tween(260)) + androidx.compose.animation.shrinkVertically(
                    animationSpec = tween(260), shrinkTowards = Alignment.Bottom
                )
            ) {
                transportControls(resetTimer)
            }

            if (shareMode) {
                val lines = remember(quoteLines, selectedLines) {
                    if (selectedLines.isEmpty()) emptyList() else LyricShareCardRenderer.selectedLines(quoteLines, selectedLines)
                }
                LyricShareControls(currentSong, lines, dynamicAccentColor, contentColor, ::leaveShareMode) {
                    showShareStudio = true
                }
            }
            if (showEditor && resolvedKey != null) {
                CustomLyricsEditorSheet(resolvedKey, providerResults[selectedProvider]?.syncedLyrics ?: syncedLyrics?.filterNot { it.isInterlude }?.joinToString("\n") {
                    val time = it.startTimeMs.coerceAtLeast(0)
                    "[%02d:%02d.%03d]".format(java.util.Locale.ROOT, time / 60000, time / 1000 % 60, time % 1000) + it.content
                } ?: plainLyrics.orEmpty(),
                    onDismiss = { showEditor = false; resetTimer() }, onSaved = onRetryLyrics)
            }
            if (showShareStudio && betterLyricsLines.isNotEmpty()) {
                val sources = remember(syncedLyrics, quoteLines) {
                    syncedLyrics?.takeIf { it.isNotEmpty() }
                        ?: quoteLines.mapIndexed { index, text -> LyricLine(index * 4_000L, text) }
                }
                val studioLyrics = remember(sources, resolvedKey) {
                    val offsetMs = if (syncedLyrics.isNullOrEmpty() || resolvedKey.isNullOrBlank()) 0L
                        else LyricsOffsetStore.getInstance(context).getOffset(resolvedKey)
                    sources.forLyricsStudio(offsetMs)
                }
                val selected = remember(studioLyrics, selectedLines) {
                    selectedLines.sorted().mapNotNull(studioLyrics::getOrNull)
                }
                // The player owns artwork resolution. Cache-only URLs must never start network previews.
                val canvas = LocalPlayerCanvas.current
                val artwork = remember(canvas) {
                    canvas?.takeUnless { it.cacheOnly }?.let { CanvasArtwork(videoUrl = it.url) }
                }
                LyricShareBottomSheet(
                    currentSong = currentSong,
                    allLyrics = studioLyrics,
                    initialLine = selected.firstOrNull() ?: studioLyrics.first(),
                    initialSelection = selected,
                    canvasArtwork = artwork,
                    onDismiss = { showShareStudio = false; resetTimer() }
                )
            }
            if (showProvidersSheet && contentReady) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                var optionsTab by remember { mutableIntStateOf(0) } // 0 = Providers, 1 = Sync, 2 = Manage
                val offsetStore = remember(context) { LyricsOffsetStore.getInstance(context) }
                val offsetKey = resolvedKey.orEmpty()
                val currentOffsetMs by remember(offsetKey, offsetStore) { offsetStore.observe(offsetKey) }.collectAsState()

                ModalBottomSheet(
                    onDismissRequest = { showProvidersSheet = false; resetTimer() },
                    sheetState = sheetState,
                    containerColor = Color.Transparent,
                    dragHandle = null
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                            .background(backgroundBrush)
                            .navigationBarsPadding()
                            .padding(top = 14.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(bottom = 16.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(36.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(contentColor.copy(alpha = 0.4f))
                                    .align(Alignment.CenterHorizontally)
                            )
                            Spacer(modifier = Modifier.height(14.dp))

                            // 3-tab selector: Providers | Sync | Manage
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    Triple(0, "Providers", Icons.Rounded.Lyrics),
                                    Triple(1, "Sync", Icons.Rounded.Timer),
                                    Triple(2, "Manage", Icons.Rounded.Edit)
                                ).forEach { (idx, label, icon) ->
                                    val selected = optionsTab == idx
                                    Surface(
                                        onClick = { resetTimer(); optionsTab = idx },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (selected) dynamicAccentColor.copy(alpha = 0.28f) else contentColor.copy(alpha = 0.08f),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = if (selected) contentColor else contentColor.copy(alpha = 0.72f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                color = if (selected) contentColor else contentColor.copy(alpha = 0.78f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            when (optionsTab) {
                                0 -> {
                                    ProvidersSelector(
                                        providerResults = providerResults,
                                        selectedProvider = selectedProvider,
                                        onProviderSelected = { resetTimer(); onProviderSelected(it) },
                                        onRefindClick = { resetTimer(); onRetryLyrics() },
                                        accentColor = dynamicAccentColor,
                                        contentColor = contentColor,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 4.dp)
                                    )
                                }

                                1 -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Text(
                                            text = "TIMING OFFSET",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.sp,
                                            color = contentColor.copy(alpha = 0.55f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = contentColor.copy(alpha = 0.08f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(14.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Text(
                                                    text = if (currentOffsetMs == 0L) "0 ms (In Sync)" else "%+d ms".format(currentOffsetMs),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = dynamicAccentColor
                                                )
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .horizontalScroll(rememberScrollState()),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                                                ) {
                                                    listOf(-500L to "-0.5s", -50L to "-50ms", 0L to "Reset", 50L to "+50ms", 500L to "+0.5s").forEach { (delta, label) ->
                                                        Surface(
                                                            onClick = {
                                                                resetTimer()
                                                                if (offsetKey.isNotBlank()) {
                                                                    if (delta == 0L) offsetStore.setOffset(offsetKey, 0L)
                                                                    else offsetStore.adjustOffset(offsetKey, delta)
                                                                }
                                                            },
                                                            shape = CircleShape,
                                                            color = contentColor.copy(alpha = 0.12f)
                                                        ) {
                                                            Text(
                                                                text = label,
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = contentColor,
                                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        HorizontalDivider(color = contentColor.copy(alpha = 0.12f))

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("Romanize Lyrics", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = contentColor)
                                                Text("Show Latinized pronunciation for non-Latin scripts", style = MaterialTheme.typography.bodySmall, color = contentSecondary)
                                            }
                                            Switch(
                                                checked = showRomanization,
                                                onCheckedChange = {
                                                    resetTimer()
                                                    LyricsQolPreferences.setRomanization(context, it)
                                                }
                                            )
                                        }

                                        if (showRomanization) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                com.lumen.audio.data.lyrics.RomanizationDisplayMode.entries.forEach { mode ->
                                                    val selected = qol.romanizationDisplay == mode
                                                    Surface(
                                                        onClick = {
                                                            resetTimer()
                                                            LyricsQolPreferences.setRomanizationDisplay(context, mode)
                                                        },
                                                        shape = CircleShape,
                                                        color = if (selected) dynamicAccentColor.copy(alpha = 0.26f) else contentColor.copy(alpha = 0.08f),
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                                            Text(
                                                                text = if (mode == com.lumen.audio.data.lyrics.RomanizationDisplayMode.UNDER_LINE) "Under Original" else "Replace Original",
                                                                style = MaterialTheme.typography.labelLarge,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = contentColor
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                else -> {
                                    LyricsManageTabContent(
                                        currentSong = currentSong,
                                        resolvedKey = resolvedKey,
                                        exportableLyrics = providerResults[selectedProvider]?.syncedLyrics
                                            ?: syncedLyrics?.filterNot { it.isInterlude }?.joinToString("\n") {
                                                val time = it.startTimeMs.coerceAtLeast(0)
                                                "[%02d:%02d.%03d]".format(java.util.Locale.ROOT, time / 60000, time / 1000 % 60, time % 1000) + it.content
                                            }
                                            ?: plainLyrics.orEmpty(),
                                        hasSyncedLyrics = providerResults[selectedProvider]?.isSynced
                                            ?: !syncedLyrics.isNullOrEmpty(),
                                        hasQuoteLines = quoteLines.any { it.isNotBlank() },
                                        contentColor = contentColor,
                                        contentSecondary = contentSecondary,
                                        dynamicAccentColor = dynamicAccentColor,
                                        onEditLyrics = { showProvidersSheet = false; showEditor = true; resetTimer() },
                                        onShareLyricsCard = { showProvidersSheet = false; shareMode = true; resetTimer() },
                                        onLyricsImported = { showProvidersSheet = false; onRetryLyrics(); resetTimer() },
                                        onInteraction = resetTimer
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsManageTabContent(
    currentSong: SongItem?,
    resolvedKey: String?,
    exportableLyrics: String,
    hasSyncedLyrics: Boolean,
    hasQuoteLines: Boolean,
    contentColor: Color,
    contentSecondary: Color,
    dynamicAccentColor: Color,
    onEditLyrics: () -> Unit,
    onShareLyricsCard: () -> Unit,
    onLyricsImported: () -> Unit,
    onInteraction: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", android.content.Context.MODE_PRIVATE) }
    val storage = remember(context) { com.lumen.audio.data.lyrics.CustomLyricsStorage.getInstance(context) }
    val exportOptions = remember(hasSyncedLyrics) { LyricsFileFormat.exportOptions(hasSyncedLyrics) }
    var showExportPicker by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<Pair<LyricsFileFormat, String>?>(null) }

    // Ensure stable Better Lyrics identity alias + Key ID exist for copy/export/import
    var identityAlias by remember {
        mutableStateOf(
            prefs.getString("better_lyrics_identity_alias", null) ?: run {
                val prefixes = listOf("Neon", "Prism", "Solar", "Velvet", "Sonic", "Crystal")
                val nouns = listOf("BassVibe", "Pulse", "Wave", "Echo", "Chord", "Aura")
                val generated = prefixes.random() + nouns.random()
                prefs.edit().putString("better_lyrics_identity_alias", generated).apply()
                generated
            }
        )
    }
    var identityKeyId by remember {
        mutableStateOf(
            prefs.getString("better_lyrics_identity_key_id", null) ?: run {
                val raw = java.util.UUID.randomUUID().toString().replace("-", "") +
                    java.util.UUID.randomUUID().toString().replace("-", "").take(16)
                prefs.edit().putString("better_lyrics_identity_key_id", raw).apply()
                raw
            }
        )
    }

    var unifiedToken by remember { mutableStateOf<String?>(null) }
    var showRefreshDialog by remember { mutableStateOf(false) }
    var showPasteJwtDialog by remember { mutableStateOf(false) }
    var jwtInput by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        unifiedToken = withContext(Dispatchers.IO) {
            com.lumen.audio.data.lyrics.providers.UnifiedLyricsAccess.read(context)
        }
    }

    val importLyricsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && resolvedKey != null) {
            onInteraction()
            scope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (!loaded.isNullOrBlank()) {
                    withContext(Dispatchers.IO) {
                        storage.awaitLoaded()
                        storage.saveCustomLyrics(resolvedKey, loaded)
                    }
                    com.lumen.audio.ui.SnackbarController.showMessage("Custom lyrics imported")
                    onLyricsImported()
                } else {
                    com.lumen.audio.ui.SnackbarController.showMessage("Unable to import lyrics file")
                }
            }
        }
    }

    val exportLyricsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val request = pendingExport
        if (uri != null && request != null) {
            onInteraction()
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val encoded = withContext(Dispatchers.Default) {
                            request.first.encode(request.second, LrcParser.parseWithTiming(request.second))
                        }
                        context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use {
                            it.write(encoded)
                        } ?: return@runCatching false
                        true
                    }.getOrDefault(false)
                }
                com.lumen.audio.ui.SnackbarController.showMessage(
                    if (ok) "Lyrics exported" else "Could not export lyrics"
                )
                pendingExport = null
            }
        } else {
            pendingExport = null
        }
    }

    val exportIdentityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            onInteraction()
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val json = org.json.JSONObject().apply {
                            put("alias", identityAlias)
                            put("keyId", identityKeyId)
                        }.toString(2)
                        context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(json) }
                        true
                    }.getOrDefault(false)
                }
                com.lumen.audio.ui.SnackbarController.showMessage(
                    if (ok) "Identity JSON exported" else "Failed to export identity"
                )
            }
        }
    }

    val importIdentityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onInteraction()
            scope.launch {
                val parsed = withContext(Dispatchers.IO) {
                    runCatching {
                        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@runCatching null
                        val obj = org.json.JSONObject(raw)
                        val alias = obj.optString("alias").takeIf { it.isNotBlank() } ?: return@runCatching null
                        val key = obj.optString("keyId").takeIf { it.isNotBlank() } ?: return@runCatching null
                        alias to key
                    }.getOrNull()
                }
                if (parsed != null) {
                    identityAlias = parsed.first
                    identityKeyId = parsed.second
                    prefs.edit()
                        .putString("better_lyrics_identity_alias", parsed.first)
                        .putString("better_lyrics_identity_key_id", parsed.second)
                        .apply()
                    com.lumen.audio.ui.SnackbarController.showMessage("Identity imported")
                } else {
                    com.lumen.audio.ui.SnackbarController.showMessage("Invalid identity JSON")
                }
            }
        }
    }

    val cardColor = contentColor.copy(alpha = 0.06f)
    val pillColor = dynamicAccentColor.copy(alpha = 0.22f)
    val ctaTint = remember(dynamicAccentColor) {
        if (dynamicAccentColor.luminance() > 0.52f) Color(0xFF1C1B1F) else Color.White
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Row 1: Import | Export side-by-side pills
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                onClick = { onInteraction(); importLyricsLauncher.launch(arrayOf("text/*", "application/octet-stream")) },
                enabled = resolvedKey != null,
                shape = CircleShape,
                color = pillColor,
                modifier = Modifier.weight(1f).height(48.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Import", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = contentColor)
                }
            }
            Surface(
                onClick = {
                    onInteraction()
                    showExportPicker = true
                },
                enabled = exportableLyrics.isNotBlank(),
                shape = CircleShape,
                color = pillColor,
                modifier = Modifier.weight(1f).height(48.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Export", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = contentColor)
                }
            }
        }

        if (showExportPicker) {
            AlertDialog(
                onDismissRequest = { showExportPicker = false },
                title = { Text("Export lyrics") },
                text = {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        exportOptions.forEach { format ->
                            TextButton(
                                onClick = {
                                    showExportPicker = false
                                    pendingExport = format to exportableLyrics
                                    val safeName = (currentSong?.title ?: "lyrics")
                                        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                    exportLyricsLauncher.launch("$safeName.${format.extension}")
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("${format.label}  (.${format.extension})", modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showExportPicker = false }) { Text("Cancel") }
                }
            )
        }

        // Full-width accent Edit Lyrics CTA
        Surface(
            onClick = onEditLyrics,
            enabled = resolvedKey != null,
            shape = CircleShape,
            color = dynamicAccentColor,
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = null, tint = ctaTint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Edit Lyrics", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = ctaTint)
            }
        }

        // Better Lyrics Identity Card
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = cardColor,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = dynamicAccentColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Better Lyrics Identity",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(shape = CircleShape, color = dynamicAccentColor.copy(alpha = 0.28f)) {
                        Text(
                            text = identityAlias,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = contentColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                val maskedKey = remember(identityKeyId) {
                    if (identityKeyId.length > 18) "${identityKeyId.take(10)}...${identityKeyId.takeLast(8)}" else identityKeyId
                }
                Text(
                    text = "Key ID: $maskedKey",
                    style = MaterialTheme.typography.bodySmall,
                    color = contentSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "Copy Key ID" to {
                            onInteraction()
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Key ID", identityKeyId))
                            com.lumen.audio.ui.SnackbarController.showMessage("Key ID copied")
                        },
                        "Export JSON" to {
                            onInteraction()
                            exportIdentityLauncher.launch("better_lyrics_identity.json")
                        },
                        "Import JSON" to {
                            onInteraction()
                            importIdentityLauncher.launch(arrayOf("application/json", "text/*"))
                        }
                    ).forEach { (label, click) ->
                        Surface(
                            onClick = click,
                            shape = RoundedCornerShape(12.dp),
                            color = pillColor,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = contentColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Better Lyrics Unified Token Card
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = cardColor,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Better Lyrics Unified Token",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = contentColor
                        )
                        Text(
                            text = "Powers Portato (QQ) & Musixmatch rich-sync",
                            style = MaterialTheme.typography.bodySmall,
                            color = contentSecondary
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (unifiedToken != null) dynamicAccentColor.copy(alpha = 0.28f) else contentColor.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = if (unifiedToken != null) "Active" else "Not Set",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = contentColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                val tokenSummary = remember(unifiedToken) {
                    val t = unifiedToken ?: return@remember "No token configured — refresh or paste a JWT"
                    val masked = if (t.length > 18) "${t.take(10)}...${t.takeLast(6)}" else t
                    val expSec = com.lumen.audio.data.lyrics.security.BetterLyricsTokenManager.expirySeconds(t)
                    val nowSec = System.currentTimeMillis() / 1000
                    val rem = if (expSec != null && expSec > nowSec) {
                        val mins = (expSec - nowSec) / 60
                        " (valid for ${mins / 60}h ${mins % 60}m)"
                    } else ""
                    "Token: $masked$rem"
                }
                Text(
                    text = tokenSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        onClick = { onInteraction(); showRefreshDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        color = pillColor,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text("Refresh Token", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = contentColor)
                        }
                    }
                    Surface(
                        onClick = { onInteraction(); jwtInput = ""; showPasteJwtDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        color = pillColor,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text("Paste JWT", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = contentColor)
                        }
                    }
                }
            }
        }

        if (hasQuoteLines) {
            Surface(
                onClick = onShareLyricsCard,
                shape = CircleShape,
                color = contentColor.copy(alpha = 0.08f),
                modifier = Modifier.fillMaxWidth().height(44.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, tint = dynamicAccentColor, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share Lyric Quote Card", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = contentColor)
                }
            }
        }
    }

    if (showRefreshDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRefreshDialog = false },
            title = { Text("Refresh Unified Token") },
            text = {
                Column {
                    BetterLyricsChallenge(
                        onVerified = { newToken ->
                            showRefreshDialog = false
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    com.lumen.audio.data.lyrics.providers.UnifiedLyricsAccess.write(context, newToken)
                                }
                                unifiedToken = newToken
                                com.lumen.audio.ui.SnackbarController.showMessage("Unified token refreshed")
                            }
                        },
                        onFailure = {
                            showRefreshDialog = false
                            com.lumen.audio.ui.SnackbarController.showMessage("Verification failed — try Paste JWT")
                        }
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showRefreshDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPasteJwtDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showPasteJwtDialog = false },
            title = { Text("Paste Better Lyrics JWT") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = jwtInput,
                    onValueChange = { jwtInput = it.trim().take(com.lumen.audio.data.lyrics.security.BetterLyricsTokenManager.MAX_TOKEN_LENGTH) },
                    label = { Text("JWT Access Token") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = jwtInput.isNotBlank(),
                    onClick = {
                        val toSave = jwtInput
                        showPasteJwtDialog = false
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    com.lumen.audio.data.lyrics.providers.UnifiedLyricsAccess.write(context, toSave)
                                }
                            }.onSuccess {
                                unifiedToken = toSave
                                com.lumen.audio.ui.SnackbarController.showMessage("Unified token saved")
                            }.onFailure {
                                com.lumen.audio.ui.SnackbarController.showMessage("Invalid JWT token")
                            }
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showPasteJwtDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProvidersSelector(
    providerResults: Map<String, LyricsResult>,
    selectedProvider: String?,
    onProviderSelected: (String) -> Unit,
    onRefindClick: () -> Unit,
    accentColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    val knownProviders = listOf(
        "Better Lyrics",
        "Better Lyrics Portato",
        "Unison",
        "BiniLyrics",
        "YouLyPlus",
        "YouTube (Paxsenix)",
        "EmbeddedID3",
        "Musixmatch",
        "Kouzu",
        "SyncLRC",
        "LRCLIB",
        "Apple Music",
        "Spotify",
        "YouTube Music",
        "SimpMusic",
        "BetterLyrics",
        "Kugou"
    ).plus(providerResults.keys).distinct()

    val visibleProviders = knownProviders.sortedBy { provider ->
        val result = providerResults[provider]
        when {
            result != null && result.hasLyrics() && result.confidence >= 0f -> 0
            result == null -> 1
            else -> 2
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "LYRICS PROVIDERS",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = contentColor.copy(alpha = 0.5f),
            letterSpacing = 1.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            visibleProviders.forEachIndexed { index, provider ->
                val result = providerResults[provider]

                val isSelected = selectedProvider == provider

                val hasData = result != null && result.hasLyrics() && result.confidence >= 0f

                val displayName = when (provider) {
                    "Better Lyrics" -> "Unified Lyrics"
                    "Better Lyrics Portato" -> "Portato (QQ)"
                    "Unison" -> "Unison (Community)"
                    "BiniLyrics" -> "BiniLyrics (TTML)"
                    "YouTube (Paxsenix)" -> "Musixmatch (Paxsenix)"
                    "EmbeddedID3" -> "Embedded ID3"
                    "Kouzu" -> "Kouzu MLC (Karaoke)"
                    else -> provider
                }

                val supportingText = when {
                    result == null -> "Searching..."
                    !result.hasLyrics() -> "No lyrics found"
                    result.isWordByWord -> "✦ Syllable-synced (TTML Richsync)"
                    result.isSynced -> "Line-synced (LRC)"
                    else -> "Plain Text"
                }

                val shape = getSegmentedShape(index = index, count = visibleProviders.size)

                val itemBgColor = when {
                    isSelected -> accentColor.copy(alpha = 0.15f)
                    hasData || result == null -> contentColor.copy(alpha = 0.06f)
                    else -> contentColor.copy(alpha = 0.02f)
                }

                ListItem(
                    selected = isSelected,
                    onClick = {
                        if (hasData) {
                            onProviderSelected(provider)
                        }
                    },
                    supportingContent = {
                        Text(text = supportingText)
                    },
                    leadingContent = {
                        val iconRes = when (provider) {
                            "SyncLRC" -> R.drawable.ic_lyrics
                            "LRCLIB" -> R.drawable.ic_lyrics
                            "YouTube Music" -> R.drawable.ic_youtube_music
                            else -> R.drawable.ic_lyrics
                        }
                        Icon(
                            painter = painterResource(id = iconRes),
                            contentDescription = provider,
                            modifier = Modifier.size(24.dp)
                        )
                    },
                    trailingContent = {
                        if (isSelected) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_check),
                                contentDescription = "Selected",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    colors = ListItemDefaults.colors(
                        containerColor = itemBgColor,
                        selectedContainerColor = itemBgColor,
                        contentColor = contentColor.copy(alpha = if (hasData || result == null) 0.9f else 0.4f),
                        selectedContentColor = accentColor,
                        leadingContentColor = contentColor.copy(alpha = if (hasData || result == null) 0.8f else 0.4f),
                        selectedLeadingContentColor = accentColor,
                        trailingContentColor = contentColor.copy(alpha = 0.8f),
                        selectedTrailingContentColor = accentColor,
                        supportingContentColor = contentColor.copy(alpha = 0.6f),
                        selectedSupportingContentColor = accentColor.copy(alpha = 0.7f),
                        disabledContainerColor = itemBgColor,
                        disabledContentColor = contentColor.copy(alpha = 0.3f),
                        disabledLeadingContentColor = contentColor.copy(alpha = 0.3f),
                        disabledTrailingContentColor = contentColor.copy(alpha = 0.3f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                ) {
                    Text(
                        text = displayName,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        val buttonInteractionSource = remember { MutableInteractionSource() }
        val buttonIsPressed by buttonInteractionSource.collectIsPressedAsState()

        val buttonCornerRadius by animateDpAsState(
            targetValue = if (buttonIsPressed) 28.dp else 16.dp,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            ),
            label = "refind_button_corners"
        )

        androidx.compose.material3.Button(
            onClick = onRefindClick,
            interactionSource = buttonInteractionSource,
            shape = RoundedCornerShape(buttonCornerRadius),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = accentColor,
                contentColor = Color.Black
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_refresh),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = Color.Black
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Refind & Re-search All Providers",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun getSegmentedShape(index: Int, count: Int): androidx.compose.ui.graphics.Shape {
    val outer = 24.dp
    val inner = 4.dp
    return when {
        count <= 1 -> RoundedCornerShape(outer)
        index == 0 -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        index == count - 1 -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> RoundedCornerShape(inner)
    }
}
private fun Modifier.spicyDynamicBackdrop(
    accentColor: Color,
    enabled: Boolean,
    positionProvider: () -> Int
): Modifier = drawWithCache {
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.colorToHSL(accentColor.toArgb(), hsl)
    val orb1Color = Color(
        androidx.core.graphics.ColorUtils.HSLToColor(
            floatArrayOf(hsl[0], hsl[1].coerceIn(0.45f, 0.85f), hsl[2].coerceIn(0.28f, 0.50f))
        )
    )
    val orb2Color = Color(
        androidx.core.graphics.ColorUtils.HSLToColor(
            floatArrayOf((hsl[0] + 42f) % 360f, (hsl[1] * 0.9f).coerceIn(0.38f, 0.78f), hsl[2].coerceIn(0.22f, 0.44f))
        )
    )
    val orb3Color = Color(
        androidx.core.graphics.ColorUtils.HSLToColor(
            floatArrayOf((hsl[0] + 315f) % 360f, (hsl[1] * 0.85f).coerceIn(0.35f, 0.75f), hsl[2].coerceIn(0.20f, 0.40f))
        )
    )
    val vignette = Brush.verticalGradient(
        colors = listOf(Color.Black.copy(alpha = 0.28f), Color.Black.copy(alpha = 0.14f), Color.Black.copy(alpha = 0.34f))
    )
    onDrawBehind {
        if (!enabled) return@onDrawBehind
        val t = (positionProvider() / 1000f) * 0.085f
        val w = size.width
        val h = size.height
        val radiusBig = maxOf(w, h) * 0.72f

        val c1 = Offset(
            x = w * (0.25f + 0.22f * kotlin.math.cos(t.toDouble()).toFloat()),
            y = h * (0.28f + 0.18f * kotlin.math.sin((t * 0.8f).toDouble()).toFloat())
        )
        val c2 = Offset(
            x = w * (0.76f + 0.20f * kotlin.math.sin((t * 0.7f + 1.4f).toDouble()).toFloat()),
            y = h * (0.68f + 0.18f * kotlin.math.cos((t * 0.6f + 0.8f).toDouble()).toFloat())
        )
        val c3 = Offset(
            x = w * (0.50f + 0.28f * kotlin.math.cos((t * 0.5f + 3.1f).toDouble()).toFloat()),
            y = h * (0.52f + 0.24f * kotlin.math.sin((t * 0.9f + 2.2f).toDouble()).toFloat())
        )

        drawRect(Brush.radialGradient(listOf(orb1Color.copy(alpha = 0.42f), Color.Transparent), center = c1, radius = radiusBig))
        drawRect(Brush.radialGradient(listOf(orb2Color.copy(alpha = 0.36f), Color.Transparent), center = c2, radius = radiusBig * 0.92f))
        drawRect(Brush.radialGradient(listOf(orb3Color.copy(alpha = 0.28f), Color.Transparent), center = c3, radius = radiusBig * 0.85f))
        drawRect(vignette)
    }
}

private fun Modifier.lyricsGrain(grain: LyricsGrain?, positionProvider: () -> Int): Modifier = drawWithCache {
    var enabled = grain != null && Build.VERSION.SDK_INT >= 33
    onDrawBehind {
        if (enabled && Build.VERSION.SDK_INT >= 33 && grain != null) {
            try { drawRect(grain.update(positionProvider())) } catch (_: Exception) { enabled = false }
        }
    }
}

@androidx.annotation.RequiresApi(33)
private class LyricsGrain private constructor(private val shader: android.graphics.RuntimeShader) {
    private val brush = ShaderBrush(shader)
    fun update(positionMs: Int): Brush {
        shader.setFloatUniform("phase", positionMs / 1000f)
        return brush
    }
    companion object {
        private const val SOURCE = "uniform float phase; half4 main(float2 point) { float noise = fract(sin(dot(floor(point) + phase, float2(12.9898,78.233))) * 43758.5453); return half4(half3(noise * 0.022), 0.022); }"
        val cached: LyricsGrain? by lazy {
            try { LyricsGrain(android.graphics.RuntimeShader(SOURCE)) } catch (_: Exception) { null }
        }
    }
}
