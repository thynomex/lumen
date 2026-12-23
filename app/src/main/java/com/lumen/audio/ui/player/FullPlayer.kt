package com.lumen.audio.ui.player

import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.ui.theme.observeKey
import androidx.compose.animation.core.animateFloat
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.lumen.audio.service.dac.UsbDacManager
import com.lumen.audio.ui.CreateLocalPlaylistDialog
import com.lumen.audio.ui.LocalPlaylistPickerDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import com.lumen.audio.ui.theme.GlassQuality
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.shape.CircleShape
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumen.audio.ui.components.glassSurface
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lumen.audio.MainActivity
import com.lumen.audio.R
import com.lumen.audio.data.lyrics.LyricLine
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.model.SongItem
import com.lumen.audio.viewmodel.PlayerSharedViewModel

/**
 * Stateful wrapper for the FullPlayer UI component.
 * Decouples the UI component from ViewModel, Activity, and direct permission handling.
 */
@RequiresApi(Build.VERSION_CODES.Q)
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun FullPlayerScreen(
    layout: PlayerLayout,
    activity: MainActivity,
    viewModel: PlayerSharedViewModel,
    uiState: PlayerUiState,
    songList: List<SongItem>,
    accentColor: Color,
    context: Context,
    onCollapse: () -> Unit,
    dragModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    val isLyricsModeEnabled by viewModel.isLyricsModeEnabled.collectAsStateWithLifecycle()
    val syncedLyrics by viewModel.syncedLyrics.collectAsStateWithLifecycle()
    val plainLyrics by viewModel.plainLyrics.collectAsStateWithLifecycle()
    val isLyricsLoading by viewModel.isLyricsLoading.collectAsStateWithLifecycle()
    val lyricsError by viewModel.lyricsError.collectAsStateWithLifecycle()
    val providerResults by viewModel.providerResults.collectAsStateWithLifecycle()
    val selectedProvider by viewModel.selectedProvider.collectAsStateWithLifecycle()
    val currentPositionState = viewModel.currentPosition.collectAsStateWithLifecycle()

    // Handle back button when lyrics mode is enabled
    BackHandler(enabled = isLyricsModeEnabled) {
        viewModel.setLyricsModeEnabled(false)
    }

    // Modern Compose-way of handling audio recording permission
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            viewModel.setHapticsEnabled(true)
        } else {
            com.lumen.audio.ui.SnackbarController.showMessage("Microphone permission required for haptics")
        }
    }

    FullPlayer(
        layout = layout,
        viewModel = viewModel,
        uiState = uiState,
        songList = songList,
        accentColor = accentColor,
        isLyricsModeEnabled = isLyricsModeEnabled,
        syncedLyrics = syncedLyrics,
        plainLyrics = plainLyrics,
        isLyricsLoading = isLyricsLoading,
        lyricsError = lyricsError,
        providerResults = providerResults,
        selectedProvider = selectedProvider,
        onProviderSelected = { viewModel.selectLyricsProvider(it) },
        currentPositionProvider = { currentPositionState.value },
        onCollapse = onCollapse,
        onPlayPauseClick = {
            if (uiState.isPlaying) viewModel.pauseAudio() else viewModel.playAudio()
        },
        onPreviousClick = {
            viewModel.playPreviousSong()
        },
        onNextClick = {
            viewModel.playNextSong(force = true)
        },
        onHapticChipClick = {
            val hasPermission = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

            if (!hasPermission) {
                permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            } else {
                viewModel.setHapticsEnabled(!uiState.isHapticsEnabled)
            }
        },
        onLyricsModeChanged = { enabled ->
            viewModel.setLyricsModeEnabled(enabled)
        },
        onFetchLyrics = {
            viewModel.fetchLyricsForCurrentSong()
        },
        onRetryLyrics = {
            viewModel.retryLyrics()
        },
        onSeekTo = { position ->
            viewModel.seekTo(position)
        },
        onFavoriteClick = {
            viewModel.toggleFavorite()
        },
        onDislikeClick = {
            viewModel.toggleDislike()
        },
        onAlbumClick = { song ->
            onCollapse()
            activity.showAlbumForSong(song)
        },
        onArtistClick = { artistId, artistName ->
            onCollapse()
            activity.showArtistPage(artistId, artistName)
        },
        onNavigateToEffects = {
            onCollapse()
            activity.navigateToEffects()
        },
        dragModifier = dragModifier,
        modifier = modifier
    )
}

/**
 * Purely stateless UI representation of the Full Player.
 * Does not depend on ViewModels or Activities, ensuring great previewability and testability.
 */
@RequiresApi(Build.VERSION_CODES.Q)
@SuppressLint("ConfigurationScreenWidthHeight")
@OptIn(
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalMaterial3Api::class
)
@Composable
internal fun FullPlayer(
    layout: PlayerLayout,
    viewModel: PlayerSharedViewModel,
    uiState: PlayerUiState,
    songList: List<SongItem>,
    accentColor: Color,
    isLyricsModeEnabled: Boolean,
    syncedLyrics: List<LyricLine>?,
    plainLyrics: String?,
    isLyricsLoading: Boolean,
    lyricsError: Throwable?,
    currentPositionProvider: () -> Int,
    onCollapse: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    onHapticChipClick: () -> Unit,
    onLyricsModeChanged: (Boolean) -> Unit,
    onFetchLyrics: () -> Unit,
    onRetryLyrics: () -> Unit,
    onSeekTo: (Int) -> Unit,
    onFavoriteClick: () -> Unit,
    onDislikeClick: () -> Unit,
    providerResults: Map<String, LyricsResult>,
    selectedProvider: String?,
    onProviderSelected: (String) -> Unit,
    onArtistClick: (String?, String) -> Unit = { _, _ -> },
    onAlbumClick: (SongItem) -> Unit = {},
    onNavigateToEffects: () -> Unit = {},
    dragModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isVideoModeEnabled by viewModel.isVideoModeEnabled.collectAsStateWithLifecycle()
    val appearance = rememberPlayerAppearanceState(context)
    val isDark = isSystemInDarkTheme()
    val contentColor = if (isDark) Color.White else Color(0xFF1C1B1F)
    val contentSecondary = if (isDark) Color.White.copy(alpha = 0.6f) else Color(0xFF1C1B1F).copy(alpha = 0.6f)

    val dynamicAccentColor = remember(accentColor, isDark) {
        val hsl = FloatArray(3)
        androidx.core.graphics.ColorUtils.colorToHSL(accentColor.toArgb(), hsl)
        if (hsl[1] < 0.08f) {
            // Monochromatic / Grayscale
            if (isDark) Color.White else Color(0xFF1C1B1F)
        } else {
            if (isDark) {
                accentColor
            } else {
                hsl[2] = hsl[2].coerceAtMost(0.45f)
                hsl[1] = hsl[1].coerceAtLeast(0.6f)
                Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
            }
        }
    }

    val backgroundBrush = remember(uiState.playerBackgroundColor, isDark, dynamicAccentColor, appearance.backgroundStyle) {
        val playerColor = Color(uiState.playerBackgroundColor)
        val finalColor = deriveArtworkSurfaceColor(
            sourceColor = playerColor,
            isDark = isDark,
            darkLightness = 0.155f,
            lightLightness = 0.835f,
            darkSaturationRange = 0.32f..0.54f,
            lightSaturationRange = 0.30f..0.48f
        )
        if (appearance.backgroundStyle == NowPlayingBackgroundStyle.ADAPTIVE_GRADIENT) {
            Brush.verticalGradient(listOf(
                finalColor,
                androidx.compose.ui.graphics.lerp(finalColor, dynamicAccentColor, 0.28f),
                androidx.compose.ui.graphics.lerp(finalColor, dynamicAccentColor, 0.10f),
                finalColor
            ))
        } else SolidColor(finalColor)
    }

    val haptic = LocalHapticFeedback.current
    val hasLyrics = !syncedLyrics.isNullOrEmpty() || !plainLyrics.isNullOrBlank()
    val currentSongId = uiState.currentSong?.id
    var lastLyricsFetchSongId by remember { mutableStateOf<Long?>(null) }
    
    // Sliding Queue Drawer State
    val isQueueExpanded by viewModel.isQueueExpanded.collectAsStateWithLifecycle()
    val isPlayerExpanded by viewModel.isPlayerExpanded.collectAsStateWithLifecycle()
    val isShuffleEnabled by viewModel.isShuffleEnabled.collectAsStateWithLifecycle()
    val repeatMode by viewModel.repeatMode.collectAsStateWithLifecycle()
    val currentSongIndex by viewModel.currentSongIndex.collectAsStateWithLifecycle()
    var sharingSong by remember { mutableStateOf<com.lumen.audio.model.SongItem?>(null) }
    sharingSong?.let { SongShareBottomSheet(it) { sharingSong = null } }
    val canvasTransitionStyle = appearance.canvasTransitionStyle
    val canvasArtworkModel = remember(uiState.currentSong) {
        uiState.currentSong?.getArtworkModel()
    }
    val canvasPaletteColors = remember(uiState.playerBackgroundColor, dynamicAccentColor) {
        listOf(Color(uiState.playerBackgroundColor), dynamicAccentColor)
    }

    // Unify BackHandler to collapse the sliding Queue drawer first
    BackHandler(enabled = isLyricsModeEnabled || isQueueExpanded) {
        if (isLyricsModeEnabled) {
            onLyricsModeChanged(false)
        } else if (isQueueExpanded) {
            viewModel.setQueueExpanded(false)
        }
    }

    // Sleep Timer State & Controller Dialog state
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showPlayerOptionsSheet by remember { mutableStateOf(false) }
    var showTrackInfoSheet by remember { mutableStateOf(false) }
    var showAudioOutputSheet by remember { mutableStateOf(false) }
    var showCastSheet by remember { mutableStateOf(false) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    val localPlaylists by viewModel.localPlaylistsFlow.collectAsStateWithLifecycle(emptyList())
    val routeState by UsbDacManager.state.collectAsStateWithLifecycle()
    val appSettingsPrefs = remember(context) { context.getSharedPreferences(PlayerAppearancePrefs.PREFERENCES_NAME, Context.MODE_PRIVATE) }
    val dolbyAtmosEnabled by appSettingsPrefs.observeKey("dolby_atmos_enabled", true)
    val codecBadgeLabel = remember(routeState, dolbyAtmosEnabled) {
        buildCodecBadgeLabel(routeState, dolbyAtmosEnabled)
    }
    val codecBitrateDetail = remember(routeState) {
        buildCodecBitrateDetail(routeState)
    }
    val sleepTimerMode by viewModel.sleepTimerMode.collectAsStateWithLifecycle()
    val sleepTimerEndTime by viewModel.sleepTimerEndTime.collectAsStateWithLifecycle()
    
    val lyricsBackgroundBrush = remember(uiState.playerBackgroundColor, isDark) {
        val playerColor = Color(uiState.playerBackgroundColor)
        val finalColor = deriveArtworkSurfaceColor(
            sourceColor = playerColor,
            isDark = isDark,
            darkLightness = 0.145f,
            lightLightness = 0.825f,
            darkSaturationRange = 0.32f..0.54f,
            lightSaturationRange = 0.30f..0.48f
        )
        androidx.compose.ui.graphics.SolidColor(finalColor)
    }

    // Trigger lyrics load when enabled
    LaunchedEffect(isLyricsModeEnabled, currentSongId) {
        if (!isLyricsModeEnabled) return@LaunchedEffect
        if (currentSongId == null) {
            lastLyricsFetchSongId = null
            return@LaunchedEffect
        }
        if (lastLyricsFetchSongId != currentSongId) {
            lastLyricsFetchSongId = currentSongId
            onFetchLyrics()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .then(if (isQueueExpanded || isLyricsModeEnabled) Modifier else dragModifier) // Drag down anywhere to collapse
    ) {
        when (appearance.backgroundStyle) {
            NowPlayingBackgroundStyle.CANVAS -> com.lumen.audio.ui.canvas.CanvasBackdropOverlay(
                artworkModel = canvasArtworkModel,
                canvasUrl = com.lumen.audio.ui.canvas.LocalPlayerCanvas.current?.url,
                paletteColors = canvasPaletteColors,
                transitionStyle = canvasTransitionStyle,
                isVisible = isPlayerExpanded && !isLyricsModeEnabled,
                isPlaying = uiState.isPlaying,
                modifier = Modifier.fillMaxSize()
            )
            NowPlayingBackgroundStyle.FLUID -> if (isPlayerExpanded && !isLyricsModeEnabled) {
                val base = Color(uiState.playerBackgroundColor)
                Box(Modifier.fillMaxSize().fluidShaderBackground(
                    backgroundColor = base, vibrant = dynamicAccentColor,
                    darkVibrant = androidx.compose.ui.graphics.lerp(dynamicAccentColor, Color.Black, 0.6f),
                    darkMuted = androidx.compose.ui.graphics.lerp(base, Color.Black, 0.5f), isAnimated = uiState.isPlaying))
            }
            NowPlayingBackgroundStyle.BLURRED_ARTWORK -> if (isPlayerExpanded && !isLyricsModeEnabled) {
                BlurredPlayerArtwork(canvasArtworkModel, Color(uiState.playerBackgroundColor), isDark, uiState.isPlaying)
            }
            else -> Unit
        }
        val configuration = LocalConfiguration.current
        val twoPane = layout.twoPane
        val pane = if (twoPane) Modifier.fillMaxWidth(0.5f).align(Alignment.CenterEnd) else Modifier.fillMaxWidth()
        val albumArtSize = layout.artSize
        val titleSize = if (configuration.smallestScreenWidthDp in 360..411) 28.sp else 26.sp
        val artistStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = when {
            configuration.smallestScreenWidthDp < 360 -> 20.sp
            configuration.smallestScreenWidthDp < 412 -> 24.sp
            else -> 22.sp
        })

        val lyricsRevealProgress = animateFloatAsState(
            targetValue = if (isLyricsModeEnabled) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 140f),
            label = "LyricsTransition"
        )

        val lyricsContentReady by remember(lyricsRevealProgress) {
            derivedStateOf { lyricsRevealProgress.value > 0.8f }
        }
        val lyricsVisible by remember(lyricsRevealProgress) {
            derivedStateOf { lyricsRevealProgress.value > 0f }
        }
        if (twoPane && !lyricsVisible) {
            IconButton(onClick = onCollapse, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding()) {
                Icon(painterResource(R.drawable.ic_keyboard_arrow_down), "Collapse player", tint = contentColor)
            }
        }
        val marqueeModifier = if (!isQueueExpanded && !lyricsVisible) Modifier.basicMarqueeWithFadedEdges() else Modifier

        Column(
            modifier = pane
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.statusBars
                        .union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = if (twoPane) 0.dp else 8.dp)
                .then(if (twoPane || configuration.fontScale > 1.2f || layout.compact)
                    Modifier.verticalScroll(rememberScrollState()) else Modifier),
            verticalArrangement = if (twoPane) Arrangement.Center else Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!twoPane) {
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                        IconButton(onClick = onCollapse) {
                            Icon(painterResource(R.drawable.ic_keyboard_arrow_down), "Collapse Player",
                                tint = contentColor, modifier = Modifier.size(28.dp))
                        }
                    }
                    Text(
                        text = "NOW PLAYING",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = contentColor,
                        modifier = Modifier.graphicsLayer {
                            alpha = 1f - lyricsRevealProgress.value
                            translationY = 12.dp.toPx() * lyricsRevealProgress.value
                        }
                    )
                    IconButton(onClick = { showPlayerOptionsSheet = true }) {
                        Icon(Icons.Default.MoreVert, "Player Options",
                            tint = contentColor, modifier = Modifier.size(26.dp))
                    }
                }

                // The shared artwork is drawn by the sheet, outside this column.
                Spacer(Modifier.height(layout.artTop - layout.safeTop - 80.dp + albumArtSize + 16.dp))
                Spacer(Modifier.weight(1f))
            }

            val metadataMotion = Modifier.graphicsLayer {
                val progress = lyricsRevealProgress.value.coerceIn(0f, 1f)
                alpha = 1f - progress
                translationY = -24.dp.toPx() * progress
                scaleX = 1f - 0.04f * progress
                scaleY = scaleX
            }
            // Metadata row: title/artist
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(metadataMotion).padding(horizontal = layout.margin),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = uiState.currentSong?.title ?: "Unknown Title",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = com.lumen.audio.ui.theme.GoogleSansFlexDisplay,
                            fontSize = titleSize, lineHeight = titleSize * 1.25f
                        ),
                        color = contentColor,
                        maxLines = 1,
                        modifier = marqueeModifier.clickable(enabled = uiState.currentSong != null) {
                            uiState.currentSong?.let(onAlbumClick)
                        }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val song = uiState.currentSong
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (song?.isExplicit == true) com.lumen.audio.ui.components.ExplicitBadge()
                        if (song != null && ArtistCredit.canNavigate(song.artistId, song.artist)) {
                            ClickableArtists(ArtistCredit.display(song.artist), song.artistId, onArtistClick,
                                style = artistStyle, modifier = marqueeModifier, color = contentColor)
                        } else Text(ArtistCredit.display(song?.artist), style = artistStyle, color = contentColor, maxLines = 1)
                    }
                }
                if (twoPane) IconButton(onClick = { showPlayerOptionsSheet = true }) {
                    Icon(Icons.Default.MoreVert, "Player options", tint = contentColor)
                }
            }

            Spacer(modifier = Modifier.height(if (twoPane) 4.dp else layout.metadataGap))

            // Premium YT Music style horizontal control chips row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val pad = 20.dp.roundToPx()
                        val placeable = measurable.measure(
                            constraints.copy(
                                maxWidth = constraints.maxWidth + 2 * pad
                            )
                        )
                        layout(placeable.width - 2 * pad, placeable.height) {
                            placeable.place(-pad, 0)
                        }
                    }
                    .then(metadataMotion).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.width(12.dp))

                if (appearance.playerTheme == PlayerThemeStyle.MINIMAL && !appearance.useGlassPlayer) {
                    IconButton(onClick = onFavoriteClick) {
                        Icon(painterResource(if (uiState.isCurrentSongFavorite) R.drawable.ic_thumbup else R.drawable.ic_outline_thumbup),
                            "Like", tint = if (uiState.isCurrentSongFavorite) dynamicAccentColor else contentColor)
                    }
                    IconButton(onClick = onDislikeClick) {
                        Icon(painterResource(if (uiState.isCurrentSongDisliked) R.drawable.ic_thumbdown else R.drawable.ic_outline_thumbdown),
                            "Dislike", tint = contentColor)
                    }
                } else {
                    SplitLikeDislikeChip(
                        isLiked = uiState.isCurrentSongFavorite,
                        isDisliked = uiState.isCurrentSongDisliked,
                        likesCount = uiState.likesCount,
                        onLikeClick = onFavoriteClick,
                        onDislikeClick = onDislikeClick,
                        contentColor = contentColor,
                        accentColor = dynamicAccentColor,
                        isDark = isDark,
                        glassQuality = when {
                            appearance.allInOneLiquidGlass -> GlassQuality.LiquidGlass
                            appearance.useGlassPlayer -> GlassQuality.Balanced
                            else -> GlassQuality.Off
                        }
                    )
                }

                // Interactive Music Haptics Chip inside the same row
                AppearancePillChip(
                    appearance = appearance,
                    icon = painterResource(id = R.drawable.ic_haptic),
                    label = "Music Haptics",
                    isSelected = uiState.isHapticsEnabled,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onHapticChipClick()
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark
                )

                // Interactive Lyrics Chip inside the same row
                AppearancePillChip(
                    appearance = appearance,
                    icon = painterResource(id = R.drawable.ic_lyrics),
                    label = "Lyrics",
                    isSelected = isLyricsModeEnabled,
                    onClick = {
                        onLyricsModeChanged(true)
                        if (currentSongId != null && lastLyricsFetchSongId != currentSongId && !hasLyrics && !isLyricsLoading) {
                            lastLyricsFetchSongId = currentSongId
                            onFetchLyrics()
                        }
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark
                )

                AppearancePillChip(
                    appearance = appearance,
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    label = "Save",
                    onClick = {
                        if (uiState.currentSong != null) {
                            showAddToPlaylistDialog = true
                        }
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark
                )

                AppearancePillChip(
                    appearance = appearance,
                    icon = painterResource(id = R.drawable.ic_share),
                    label = "Share",
                    onClick = {
                        sharingSong = uiState.currentSong
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark
                )

                val realDownloaded = uiState.isCurrentSongDownloaded
                val realDownloadProgress = uiState.currentSongDownloadProgress
                val isDownloading = realDownloadProgress != null
                
                val downloadLabel = when {
                    realDownloaded -> "Downloaded"
                    isDownloading -> "Downloading ${realDownloadProgress}%"
                    else -> "Download"
                }
                val downloadIcon: Any = when {
                    realDownloaded -> painterResource(id = R.drawable.ic_downloaded)
                    else -> painterResource(id = R.drawable.ic_download)
                }
                AppearancePillChip(
                    appearance = appearance,
                    icon = downloadIcon,
                    label = downloadLabel,
                    isSelected = realDownloaded || isDownloading,
                    progress = if (isDownloading) realDownloadProgress / 100f else null,
                    onClick = {
                        val currentSong = uiState.currentSong
                        if (currentSong != null && !realDownloaded && !isDownloading) {
                            com.lumen.audio.util.SongDownloader.downloadSong(context, currentSong)
                        }
                    },
                    contentColor = contentColor,
                    accentColor = dynamicAccentColor,
                    isDark = isDark
                )

                Spacer(modifier = Modifier.width(12.dp))
            }

            PlayerTransportControls(
                uiState = uiState,
                appearance = appearance,
                twoPane = twoPane,
                currentPositionProvider = currentPositionProvider,
                onSeekTo = onSeekTo,
                dynamicAccentColor = dynamicAccentColor,
                contentColor = contentColor,
                isDark = isDark,
                codecBadgeLabel = codecBadgeLabel,
                codecBitrateDetail = codecBitrateDetail,
                onCodecBadgeClick = { if (uiState.currentSong != null) showTrackInfoSheet = true },
                onPreviousClick = onPreviousClick,
                onPlayPauseClick = onPlayPauseClick,
                onNextClick = onNextClick
            )

            // Swipe Up / Click Chevron Up Indicator to expand Queue
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (twoPane) 32.dp else 20.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { _, dragAmount ->
                            if (dragAmount < -10f && !isQueueExpanded && !isLyricsModeEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.setQueueExpanded(true)
                            }
                        }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        viewModel.setQueueExpanded(true)
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_keyboard_arrow_down),
                    contentDescription = "Open Queue",
                    tint = contentColor.copy(alpha = 0.65f),
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = 180f }
                )
            }
        }

        if (lyricsVisible) {
            FullScreenLyricsOverlay(
                currentSong = uiState.currentSong,
                syncedLyrics = syncedLyrics,
                plainLyrics = plainLyrics,
                isLoading = isLyricsLoading,
                lyricsError = lyricsError,
                currentPositionProvider = currentPositionProvider,
                isPlaying = uiState.isPlaying,
                durationMs = uiState.duration,
                onPlayPauseClick = onPlayPauseClick,
                onPreviousClick = onPreviousClick,
                onNextClick = onNextClick,
                isFavorite = uiState.isCurrentSongFavorite,
                onFavoriteClick = onFavoriteClick,
                isVideoModeEnabled = isVideoModeEnabled,
                onVideoModeChanged = viewModel::setVideoModeEnabled,
                contentReady = lyricsContentReady,
                backgroundBrush = lyricsBackgroundBrush,
                revealProgressProvider = { lyricsRevealProgress.value },
                contentColor = contentColor,
                contentSecondary = contentSecondary,
                dynamicAccentColor = dynamicAccentColor,
                onRetryLyrics = onRetryLyrics,
                onFetchLyrics = onFetchLyrics,
                onSeekTo = onSeekTo,
                providerResults = providerResults,
                selectedProvider = selectedProvider,
                onProviderSelected = onProviderSelected,
                trackKey = uiState.currentSong?.let { it.videoId ?: it.id.toString() },
                onClose = { onLyricsModeChanged(false) },
                transportControls = { resetTimer ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        PlayerTransportControls(
                            uiState = uiState, appearance = appearance, twoPane = twoPane,
                            currentPositionProvider = currentPositionProvider,
                            onSeekTo = { resetTimer(); onSeekTo(it) },
                            dynamicAccentColor = dynamicAccentColor, contentColor = contentColor, isDark = isDark,
                            codecBadgeLabel = codecBadgeLabel, codecBitrateDetail = codecBitrateDetail,
                            onCodecBadgeClick = { if (uiState.currentSong != null) showTrackInfoSheet = true },
                            onPreviousClick = { resetTimer(); onPreviousClick() },
                            onPlayPauseClick = { resetTimer(); onPlayPauseClick() },
                            onNextClick = { resetTimer(); onNextClick() }
                        )
                        Spacer(Modifier.height(16.dp))
                    }
                },
                modifier = pane.fillMaxSize()
            )
        }

        // --- CUSTOM EMBEDDED SLIDING PLAY QUEUE ---
        SlidingQueueDrawer(
            isQueueExpanded = isQueueExpanded,
            onQueueExpandedChange = { viewModel.setQueueExpanded(it) },
            songList = songList,
            currentSongIndex = currentSongIndex,
            isShuffleEnabled = isShuffleEnabled,
            repeatMode = repeatMode,
            sleepTimerMode = sleepTimerMode,
            onReorderQueue = { from, to -> viewModel.reorderQueue(from, to) },
            onPlaySongAtIndex = { index -> viewModel.playSongAtIndex(index) },
            onToggleShuffle = { viewModel.toggleShuffle() },
            onToggleLoopMode = { viewModel.toggleLoopMode() },
            onShowSleepTimerDialog = { showSleepTimerDialog = true },
            playerBackgroundColor = uiState.playerBackgroundColor,
            dynamicAccentColor = dynamicAccentColor,
            isDark = isDark,
            onRemoveFromQueue = { index -> viewModel.removeFromQueue(index) },
            onClearQueue = viewModel::clearQueue
        )

        // --- Standalone Sleep Timer Bottom Sheet ---
        if (showSleepTimerDialog) {
            SleepTimerBottomSheet(
                onDismissRequest = { showSleepTimerDialog = false },
                sleepTimerEndTime = sleepTimerEndTime,
                sleepTimerMode = sleepTimerMode,
                onStartTimer = { mins ->
                    viewModel.startCustomSleepTimer(mins)
                },
                onCancelTimer = {
                    viewModel.cancelSleepTimer()
                },
                onSetEndOfSong = { enable ->
                    if (enable) viewModel.setSleepTimerMode(PlayerSharedViewModel.SleepTimerMode.END_OF_SONG)
                    else viewModel.cancelSleepTimer()
                }
            )
        }

        var chooseArtist by remember(uiState.currentSong?.id) { mutableStateOf(false) }
    val activeSong = uiState.currentSong
    if (chooseArtist && activeSong != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { chooseArtist = false },
            title = { Text("Choose artist") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    parseArtistLine(activeSong.artist, activeSong.artistId).forEach { artist ->
                        androidx.compose.material3.TextButton(onClick = {
                            chooseArtist = false
                            onArtistClick(artist.artistId, artist.name)
                        }) { Text(artist.name) }
                    }
                }
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { chooseArtist = false }) { Text("Close") } }
        )
    }
    // --- Player Options Bottom Sheet ---
        if (showPlayerOptionsSheet) {
            PlayerOptionsSheet(
                song = uiState.currentSong,
                appearance = appearance,
                onDismiss = { showPlayerOptionsSheet = false },
                onAudioEqClick = onNavigateToEffects,
                onAddToPlaylistClick = {
                    if (uiState.currentSong != null) {
                        showAddToPlaylistDialog = true
                    }
                },
                onSleepTimerClick = { showSleepTimerDialog = true },
                onTrackInfoClick = {
                    if (uiState.currentSong != null) {
                        showTrackInfoSheet = true
                    }
                },
                onViewAlbumClick = { uiState.currentSong?.let(onAlbumClick) },
            onViewArtistClick = {
                    val song = uiState.currentSong
                    if (song != null && ArtistCredit.canNavigate(song.artistId, song.artist)) {
                        if (parseArtistLine(song.artist, song.artistId).size > 1) chooseArtist = true
                    else onArtistClick(song.artistId, song.artist)
                    }
                },
                onAudioOutputClick = { showAudioOutputSheet = true },
                onCastClick = { showCastSheet = true }
            )
        }
        if (showCastSheet) {
            CastBottomSheet(
                currentSong = uiState.currentSong,
                viewModel = viewModel,
                onDismissRequest = { showCastSheet = false }
            )
        }

        // --- Track Info & Specs Bottom Sheet ---
        if (showTrackInfoSheet && uiState.currentSong != null) {
            TrackInfoSpecsSheet(
                song = uiState.currentSong,
                durationMs = uiState.duration,
                onDismiss = { showTrackInfoSheet = false },
                onShareClick = { sharingSong = uiState.currentSong }
            )
        }

        // --- Audio Output & USB DAC Sheet ---
        if (showAudioOutputSheet) {
            AudioOutputSheet(onDismiss = { showAudioOutputSheet = false })
        }

        // --- Add to Local Playlist Dialogs ---
        if (showAddToPlaylistDialog && uiState.currentSong != null) {
            LocalPlaylistPickerDialog(
                playlists = localPlaylists,
                selectedSong = uiState.currentSong,
                onCreateNew = {
                    showCreatePlaylistDialog = true
                    showAddToPlaylistDialog = false
                },
                onPlaylistSelected = { playlist ->
                    viewModel.addSongToLocalPlaylist(playlist.id, uiState.currentSong)
                    showAddToPlaylistDialog = false
                },
                onDismiss = { showAddToPlaylistDialog = false }
            )
        }
        if (showCreatePlaylistDialog) {
            CreateLocalPlaylistDialog(
                onConfirm = { name ->
                    viewModel.createLocalPlaylist(name)
                    showCreatePlaylistDialog = false
                    showAddToPlaylistDialog = true
                },
                onDismiss = {
                    showCreatePlaylistDialog = false
                    showAddToPlaylistDialog = true
                }
            )
        }
    }
}

@Composable
private fun AppearancePillChip(
    appearance: PlayerAppearanceState,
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
    if (appearance.playerTheme == PlayerThemeStyle.MINIMAL && !appearance.useGlassPlayer) {
        IconButton(onClick = onClick, modifier = modifier) {
            val tint = if (isSelected) accentColor else contentColor
            when (icon) {
                is Painter -> Icon(icon, label, tint = tint)
                is ImageVector -> Icon(icon, label, tint = tint)
            }
        }
    } else {
        PillChip(icon, label, onClick, contentColor, accentColor, isDark, isSelected, progress,
            modifier.then(if (appearance.useGlassPlayer) Modifier.glassSurface(CircleShape, quality = if (appearance.allInOneLiquidGlass) GlassQuality.LiquidGlass else GlassQuality.Balanced, isDark = isDark) else Modifier))
    }
}

@Composable
private fun BlurredPlayerArtwork(artworkModel: Any?, tint: Color, isDark: Boolean, playing: Boolean) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("AppSettings", android.content.Context.MODE_PRIVATE) }
    val panEnabled by preferences.observeKey("now_playing_background_effect", false)
    val motion = if (playing && panEnabled && !com.lumen.audio.ui.components.rememberReducedMotion()) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "Cover pan").animateFloat(
            initialValue = -1f, targetValue = 1f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = androidx.compose.animation.core.tween(12000),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse),
            label = "Cover offset")
    } else null
    val request = remember(context, artworkModel) {
        ImageRequest.Builder(context).data(artworkModel).size(256)
            .precision(coil.size.Precision.EXACT).crossfade(false).build()
    }
    val blur = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PlayerArtworkBlur.create() else null
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().graphicsLayer {
            renderEffect = blur
            // Overscan avoids exposed edges around the blurred layer.
            scaleX = 1.12f
            scaleY = 1.12f
            translationX = (motion?.value ?: 0f) * size.width * 0.045f
            translationY = (motion?.value ?: 0f) * size.height * 0.03f
        }
    )
    Box(Modifier.fillMaxSize().background(tint.copy(alpha = if (isDark) 0.65f else 0.78f)))
}

@RequiresApi(Build.VERSION_CODES.S)
private object PlayerArtworkBlur {
    @androidx.annotation.DoNotInline
    fun create() = android.graphics.RenderEffect.createBlurEffect(
        36f, 36f, android.graphics.Shader.TileMode.CLAMP
    ).asComposeRenderEffect()
}
