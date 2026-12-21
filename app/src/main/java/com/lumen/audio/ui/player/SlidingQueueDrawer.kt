package com.lumen.audio.ui.player

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.lumen.audio.R
import com.lumen.audio.model.SongItem
import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.ui.QueueListItem
import com.lumen.audio.ui.SnackbarController
import com.lumen.audio.ui.theme.observeKey
import com.lumen.audio.ui.rememberDragDropState
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import com.lumen.audio.viewmodel.QueueClearMode
import kotlin.math.abs

internal fun formatQueueSummary(songCount: Int, remainingDurationMs: Long): String {
    val count = songCount.coerceAtLeast(0)
    val summary = "$count ${if (count == 1) "song" else "songs"}"
    if (remainingDurationMs <= 0L) return summary
    val totalMinutes = remainingDurationMs / 60_000L
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    val duration = when {
        hours > 0 -> "$hours hr $minutes min remaining"
        minutes > 0 -> "$minutes min remaining"
        else -> "less than 1 min remaining"
    }
    return "$summary • $duration"
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
fun SlidingQueueDrawer(
    isQueueExpanded: Boolean,
    onQueueExpandedChange: (Boolean) -> Unit,
    songList: List<SongItem>,
    currentSongIndex: Int,
    isShuffleEnabled: Boolean,
    repeatMode: Int,
    sleepTimerMode: PlayerSharedViewModel.SleepTimerMode,
    onReorderQueue: (Int, Int) -> Unit,
    onPlaySongAtIndex: (Int) -> Unit,
    onToggleShuffle: () -> Unit,
    onToggleLoopMode: () -> Unit,
    onShowSleepTimerDialog: () -> Unit,
    playerBackgroundColor: Int,
    dynamicAccentColor: Color,
    isDark: Boolean,
    onRemoveFromQueue: ((Int) -> Unit)? = null,
    onClearQueue: ((QueueClearMode) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val configuration = LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.dp
    
    val slidingOffset = animateDpAsState(
        targetValue = if (isQueueExpanded) 0.dp else screenHeight + 100.dp,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 300f),
        label = "QueueSlidingOffset"
    )

    val queueCornerRadius = animateDpAsState(
        targetValue = if (isQueueExpanded) 0.dp else 32.dp,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 300f),
        label = "QueueCornerRadius"
    )
    val lazyListState = rememberLazyListState()
    val visible by remember(isQueueExpanded, screenHeight) {
        derivedStateOf {
            isQueueLayerVisible(isQueueExpanded, slidingOffset.value.value, (screenHeight + 100.dp).value)
        }
    }
    if (!visible) return
    val queueKeys = remember { QueueSongKeys() }.forSongs(songList)

    val queueBgColor = remember(playerBackgroundColor, isDark) { deriveArtworkSurfaceColor(
        sourceColor = Color(playerBackgroundColor),
        isDark = isDark,
        darkLightness = 0.155f,
        lightLightness = 0.835f,
        darkSaturationRange = 0.32f..0.54f,
        lightSaturationRange = 0.30f..0.48f
    ) }
    val queueTrayBackgroundColor = remember(playerBackgroundColor, isDark) {
        deriveArtworkSurfaceColor(
            sourceColor = Color(playerBackgroundColor),
            isDark = isDark,
            darkLightness = 0.24f,
            lightLightness = 0.73f,
            darkSaturationRange = 0.30f..0.60f,
            lightSaturationRange = 0.24f..0.50f
        )
    }
    val queueTrayInactiveButtonColor = remember(queueTrayBackgroundColor, isDark) {
        val hsl = FloatArray(3)
        androidx.core.graphics.ColorUtils.colorToHSL(queueTrayBackgroundColor.toArgb(), hsl)
        if (hsl[1] < 0.08f) {
            hsl[1] = 0f
        } else {
            hsl[1] = hsl[1].coerceIn(0.24f, 0.55f)
        }
        if (isDark) {
            hsl[2] = 0.33f
        } else {
            hsl[2] = 0.64f
        }
        Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
    }
    val queueTrayActiveButtonColor = remember(dynamicAccentColor, isDark) {
        val hsl = FloatArray(3)
        androidx.core.graphics.ColorUtils.colorToHSL(dynamicAccentColor.toArgb(), hsl)
        if (hsl[1] < 0.08f) {
            if (isDark) Color(0xFFE8E8EA) else Color(0xFF1F1E23)
        } else {
            hsl[1] = hsl[1].coerceAtLeast(0.45f)
            hsl[2] = if (isDark) 0.62f else 0.42f
            Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
        }
    }
    val queueTrayInactiveContentColor = remember(queueTrayInactiveButtonColor) {
        if (androidx.core.graphics.ColorUtils.calculateLuminance(queueTrayInactiveButtonColor.toArgb()) > 0.5) {
            Color(0xFF1C1B1F)
        } else {
            Color.White
        }
    }
    val queueTrayActiveContentColor = remember(queueTrayActiveButtonColor) {
        if (androidx.core.graphics.ColorUtils.calculateLuminance(queueTrayActiveButtonColor.toArgb()) > 0.5) {
            Color(0xFF1C1B1F)
        } else {
            Color.White
        }
    }

    val haptic = LocalHapticFeedback.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .graphicsLayer {
                translationY = slidingOffset.value.toPx()
                val radius = queueCornerRadius.value.coerceAtLeast(0.dp)
                shape = RoundedCornerShape(topStart = radius, topEnd = radius)
                clip = true
            },
        color = queueBgColor
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val boxScope = this
            
            val dragDropState = rememberDragDropState(lazyListState = lazyListState) { from, to ->
                onReorderQueue(from, to)
            }

            // Scroll active track into view on first open
            LaunchedEffect(isQueueExpanded) {
                if (isQueueExpanded && currentSongIndex in songList.indices) {
                    val distance = abs(lazyListState.firstVisibleItemIndex - currentSongIndex)
                    if (distance > 24) {
                        lazyListState.scrollToItem(currentSongIndex)
                    } else {
                        lazyListState.animateScrollToItem(currentSongIndex)
                    }
                }
            }

            val context = LocalContext.current
            val playbackQol = remember(context) { PlaybackQolPreferences(context) }
            val autoplayEnabled by context.getSharedPreferences(PlaybackQolPreferences.PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .observeKey("autoplay_enabled", true)
            val queueSummary = remember(songList, currentSongIndex) {
                val duration = songList.drop(currentSongIndex.coerceAtLeast(0))
                    .sumOf { it.duration.coerceAtLeast(0L) }
                formatQueueSummary(songList.size, duration)
            }
            var showClearMenu by remember { mutableStateOf(false) }
            val currentSong = songList.getOrNull(currentSongIndex)
            val queueSourceTitle = remember(currentSong, songList.size) {
                val album = currentSong?.albumName?.takeIf { it.isNotBlank() && !it.equals("Unknown Album", ignoreCase = true) }
                when {
                    songList.size > 1 && album != null && songList.all { it.albumName == album } -> album
                    songList.isNotEmpty() -> "Playlist"
                    else -> "Queue"
                }
            }

            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Title Strip Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Left Side Grouping
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { onQueueExpandedChange(false) }) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_keyboard_arrow_down),
                                    contentDescription = "Collapse Queue",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Playing from",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = queueSourceTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = queueSummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Right Side: Save Pill + Clear Queue Options
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            com.lumen.audio.ui.library.SaveQueueToPlaylist(songList, compactPill = true, currentIndex = currentSongIndex)
                            if (onClearQueue != null) {
                                Box {
                                    Surface(
                                        onClick = { if (songList.isNotEmpty()) showClearMenu = true },
                                        enabled = songList.isNotEmpty(),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
                                    ) {
                                        Box(
                                            modifier = Modifier.size(36.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteSweep,
                                                contentDescription = "Clear Queue Options",
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showClearMenu,
                                        onDismissRequest = { showClearMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Clear upcoming tracks") },
                                            enabled = currentSong != null,
                                            onClick = {
                                                showClearMenu = false
                                                onClearQueue(QueueClearMode.UPCOMING)
                                                SnackbarController.showMessage("Cleared upcoming tracks")
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Clear all except current") },
                                            enabled = currentSong != null,
                                            onClick = {
                                                showClearMenu = false
                                                onClearQueue(QueueClearMode.ALL_EXCEPT_CURRENT)
                                                SnackbarController.showMessage("Cleared queue except current track")
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Clear entire queue") },
                                            onClick = {
                                                showClearMenu = false
                                                onClearQueue(QueueClearMode.ENTIRE_QUEUE)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(top = 10.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)
                    )

                    // Inline Autoplay Toggle Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Autoplay",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Add similar content for endless listening",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = autoplayEnabled,
                            onCheckedChange = { enabled ->
                                playbackQol.autoplayEnabled = enabled
                            }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))

                // Queue List
                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
                ) {
                    itemsIndexed(
                        items = songList,
                        key = { index, _ -> queueKeys[index] },
                        contentType = { _, _ -> "queue-song" }
                    ) { index, song ->
                        val isPlaying = (index == currentSongIndex)
                        val shapes = ListItemDefaults.segmentedShapes(index = index, count = songList.size)
                        val isDragging by remember(index, dragDropState) {
                            derivedStateOf { index == dragDropState.currentIndexOfDraggedItem }
                        }

                        Box(
                            modifier = Modifier
                                .animateItem()
                                .zIndex(if (isDragging) 1f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDragging) dragDropState.elementDisplacement ?: 0f else 0f
                                    if (isDragging) {
                                        scaleX = 1.02f
                                        scaleY = 1.02f
                                    }
                                }
                        ) {
                            QueueListItem(
                                song = song,
                                isPlaying = isPlaying,
                                shapes = shapes,
                                showReorderControls = true,
                                dragDropState = if (isQueueExpanded) dragDropState else null,
                                index = index,
                                onRemove = onRemoveFromQueue?.let { remove -> { remove(index) } },
                                onMoveUp = {
                                    if (index > 0) {
                                        onReorderQueue(index, index - 1)
                                    }
                                },
                                onMoveDown = {
                                    if (index < songList.size - 1) {
                                        onReorderQueue(index, index + 1)
                                    }
                                },
                                onClick = {
                                    onPlaySongAtIndex(index)
                                }
                            )
                        }
                    }
                }
            } // Column (header + list)

            // Connected ButtonGroup tray with curved top clip
            Surface(
                modifier = with(boxScope) {
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                },
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = queueTrayBackgroundColor
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 20.dp, bottom = 16.dp)
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.material3.ButtonGroup(
                        modifier = Modifier.fillMaxWidth(),
                        expandedRatio = 0.3f,
                        overflowIndicator = {}
                    ) {
                        val scope = this

                        // 1. Shuffle Button
                        customItem(
                            buttonGroupContent = {
                                val interactionSource = remember { MutableInteractionSource() }
                                val isPressed by interactionSource.collectIsPressedAsState()
                                val cornerRadius by animateDpAsState(
                                    targetValue = if (isPressed) 12.dp else 28.dp,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    ),
                                    label = "ShuffleCorner"
                                )
                                androidx.compose.material3.Button(
                                    onClick = {
                                        onToggleShuffle()
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    modifier = with(scope) {
                                        Modifier
                                            .animateWidth(interactionSource)
                                            .weight(1f)
                                            .height(56.dp)
                                    },
                                    interactionSource = interactionSource,
                                    shape = RoundedCornerShape(cornerRadius),
                                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                        containerColor = if (isShuffleEnabled) queueTrayActiveButtonColor else queueTrayInactiveButtonColor,
                                        contentColor = if (isShuffleEnabled) queueTrayActiveContentColor else queueTrayInactiveContentColor
                                    ),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_shuffle),
                                        contentDescription = "Shuffle",
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            },
                            menuContent = {}
                        )

                        // 2. Loop Button
                        customItem(
                            buttonGroupContent = {
                                val interactionSource = remember { MutableInteractionSource() }
                                val isPressed by interactionSource.collectIsPressedAsState()
                                val cornerRadius by animateDpAsState(
                                    targetValue = if (isPressed) 12.dp else 28.dp,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    ),
                                    label = "LoopCorner"
                                )
                                val loopIcon = if (repeatMode == PlayerSharedViewModel.REPEAT_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat
                                val loopActive = repeatMode != PlayerSharedViewModel.REPEAT_OFF
                                androidx.compose.material3.Button(
                                    onClick = {
                                        onToggleLoopMode()
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    modifier = with(scope) {
                                        Modifier
                                            .animateWidth(interactionSource)
                                            .weight(1f)
                                            .height(56.dp)
                                    },
                                    interactionSource = interactionSource,
                                    shape = RoundedCornerShape(cornerRadius),
                                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                        containerColor = if (loopActive) queueTrayActiveButtonColor else queueTrayInactiveButtonColor,
                                        contentColor = if (loopActive) queueTrayActiveContentColor else queueTrayInactiveContentColor
                                    ),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(id = loopIcon),
                                        contentDescription = "Repeat Mode",
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            },
                            menuContent = {}
                        )

                        // 3. Sleep Timer Button
                        customItem(
                            buttonGroupContent = {
                                val interactionSource = remember { MutableInteractionSource() }
                                val isPressed by interactionSource.collectIsPressedAsState()
                                val cornerRadius by animateDpAsState(
                                    targetValue = if (isPressed) 12.dp else 28.dp,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    ),
                                    label = "TimerCorner"
                                )
                                val timerActive = sleepTimerMode != PlayerSharedViewModel.SleepTimerMode.OFF
                                androidx.compose.material3.Button(
                                    onClick = {
                                        onShowSleepTimerDialog()
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    modifier = with(scope) {
                                        Modifier
                                            .animateWidth(interactionSource)
                                            .weight(1f)
                                            .height(56.dp)
                                    },
                                    interactionSource = interactionSource,
                                    shape = RoundedCornerShape(cornerRadius),
                                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                        containerColor = if (timerActive) queueTrayActiveButtonColor else queueTrayInactiveButtonColor,
                                        contentColor = if (timerActive) queueTrayActiveContentColor else queueTrayInactiveContentColor
                                    ),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_timer),
                                        contentDescription = "Sleep Timer",
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            },
                            menuContent = {}
                        )
                    }
                }
            }
        }
    }
}
