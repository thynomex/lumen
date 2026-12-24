package com.lumen.audio.ui.player

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.canvas.CanvasTransitionStyle
import com.lumen.audio.ui.canvas.CanvasVideo
import com.lumen.audio.ui.canvas.LocalPlayerCanvas
import com.lumen.audio.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.abs

internal val ArtworkShape = RoundedCornerShape(20.dp)

/** SongItem equality is ID-only; a new queue can contain a different file with the same ID. */
private class ArtworkQueueSource(private val songs: List<SongItem>) {
    override fun equals(other: Any?) = other is ArtworkQueueSource && songs === other.songs
    override fun hashCode() = System.identityHashCode(songs)
}

private fun artworkPageIdentity(song: SongItem): String {
    val source = song.videoId?.takeIf { it.isNotBlank() }?.let { "youtube:$it" }
        ?: run {
            val uri = song.contentUri.toString()
            val path = song.path.orEmpty()
            "${uri.length}:$uri:${path.length}:$path"
        }
    return "${song.id}:${source.length}:$source"
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ArtworkPager(
    viewModel: PlayerSharedViewModel,
    currentSong: SongItem,
    songList: List<SongItem>,
    currentSongIndex: Int,
    context: Context,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    transitionStyle: CanvasTransitionStyle = CanvasTransitionStyle.SHUFFLE,
    captureCanvasBackdrop: Boolean = false
) {
    val playing by viewModel.isPlaying.collectAsStateWithLifecycle()
    val expanded by viewModel.isPlayerExpanded.collectAsStateWithLifecycle()
    val lyrics by viewModel.isLyricsModeEnabled.collectAsStateWithLifecycle()
    val halfExpanded by remember(viewModel) {
        viewModel.playerExpansionFraction.map { it >= 0.5f }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.playerExpansionFraction.value >= 0.5f)
    val config = LocalConfiguration.current
    val fullSizeSlot = (expanded || halfExpanded) && (!lyrics || config.screenWidthDp > config.screenHeightDp)
    val scaleState = animateFloatAsState(
        targetValue = if (fullSizeSlot && !playing) 0.85f else 1f,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>(),
        label = "PlayPauseArtworkScale"
    )
    Box(modifier.graphicsLayer {
        // Consume the animated value in the layer block so scale frames do not
        // recompose the pager and its artwork content.
        val scale = scaleState.value
        scaleX = scale
        scaleY = scale
    }) {
        if (transitionStyle == CanvasTransitionStyle.SLIDE) {
            SlidingArtwork(currentSong, songList, currentSongIndex, userScrollEnabled, viewModel::playSongAtIndex) { song, active ->
                ArtworkImage(song, context, active, captureCanvasBackdrop)
            }
        } else key(transitionStyle) {
            TimedArtwork(
                currentSong, artworkPageIdentity(currentSong), transitionStyle,
                currentSongIndex, songList.size, userScrollEnabled, viewModel::playSongAtIndex
            ) { song, active -> ArtworkImage(song, context, active, captureCanvasBackdrop) }
        }
    }
}

@Composable
private fun SlidingArtwork(
    currentSong: SongItem,
    songList: List<SongItem>,
    currentSongIndex: Int,
    userScrollEnabled: Boolean,
    onSelect: (Int) -> Unit,
    content: @Composable (SongItem, Boolean) -> Unit
) {
    val pageKeys = remember(ArtworkQueueSource(songList)) {
        val occurrences = HashMap<String, Int>(songList.size)
        songList.map { song ->
            val identity = artworkPageIdentity(song)
            val occurrence = occurrences[identity] ?: 0
            occurrences[identity] = occurrence + 1
            "$identity:$occurrence"
        }
    }
    val pagerState = rememberPagerState(initialPage = currentSongIndex.coerceAtLeast(0)) {
        songList.size.coerceAtLeast(1)
    }
    // Only a settled user swipe can update playback. Queue changes take priority.
    LaunchedEffect(pagerState, currentSongIndex, pageKeys, userScrollEnabled) {
        if (currentSongIndex !in songList.indices) return@LaunchedEffect
        if (pagerState.currentPage != currentSongIndex) pagerState.scrollToPage(currentSongIndex)
        if (!userScrollEnabled) return@LaunchedEffect
        var scrolling = false
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }.collect { (page, busy) ->
            if (scrolling && !busy && page != currentSongIndex && page in songList.indices) onSelect(page)
            scrolling = busy
        }
    }
    HorizontalPager(
        state = pagerState,
        key = { page -> pageKeys.getOrNull(page) ?: "${artworkPageIdentity(currentSong)}:0" },
        userScrollEnabled = userScrollEnabled,
        modifier = Modifier.fillMaxSize()
    ) { page ->
        val current = page == currentSongIndex
        val song = if (current) currentSong else songList.getOrNull(page) ?: currentSong
        Box(Modifier.fillMaxSize().graphicsLayer {
            val offset = ArtworkPageTransition.offset(pagerState.currentPage, page, pagerState.currentPageOffsetFraction)
            val fraction = abs(offset).coerceAtMost(1f)
            scaleX = ArtworkPageTransition.scale(CanvasTransitionStyle.SLIDE, offset)
            scaleY = scaleX
            translationX = ArtworkPageTransition.translation(CanvasTransitionStyle.SLIDE, offset) * size.width
            rotationX = fraction * 12f
            rotationY = (-offset * 20f).coerceIn(-30f, 30f)
            cameraDistance = 16f * density
            alpha = ArtworkPageTransition.alpha(CanvasTransitionStyle.SLIDE, offset)
            shape = ArtworkShape
            shadowElevation = (1f - fraction) * 10.dp.toPx()
        }) { content(song, current) }
    }
}

@Composable
private fun ArtworkImage(song: SongItem, context: Context, active: Boolean, captureCanvasBackdrop: Boolean) {
    val artwork = remember(context, song.getArtworkCacheKey()) {
        ImageRequest.Builder(context)
            .data(song.getArtworkModel())
            .allowRgb565(false)
            .crossfade(false)
            .precision(coil.size.Precision.EXACT)
            .build()
    }
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.fillMaxSize().clip(ArtworkShape)
            .background(Brush.verticalGradient(listOf(colors.surfaceVariant, colors.surface))),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Rounded.MusicNote, null, modifier = Modifier.size(64.dp), tint = colors.onSurfaceVariant.copy(alpha = 0.5f))
        AsyncImage(
            model = artwork,
            contentDescription = if (active) song.title else null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )
        if (active) LocalPlayerCanvas.current?.let { canvas ->
            CanvasVideo(canvas, captureCanvasBackdrop, Modifier.fillMaxSize())
        }
    }
}
