@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
 
package com.lumen.audio.ui.explore
 
import com.lumen.audio.model.ArtistCredit
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material3.Button
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.ThumbUpOffAlt
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumen.audio.data.innertube.HomeSection
import com.lumen.audio.data.innertube.OnlineAlbum
import com.lumen.audio.data.innertube.OnlineArtist
import com.lumen.audio.data.innertube.OnlinePlaylist
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.SearchItem
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.rememberDrawTimeMillis
import com.lumen.audio.ui.trianglePulse
import com.lumen.audio.util.FavoritesManager
import com.lumen.audio.data.personalization.ContentFilterStore
import com.lumen.audio.util.SongDownloader
import com.lumen.audio.viewmodel.ExploreViewModel
import com.lumen.audio.viewmodel.PlayerSharedViewModel

private fun Modifier.onTouchDown(key: Any?, onTouchDown: () -> Unit): Modifier =
    pointerInput(key) {
        awaitEachGesture {
            awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
            onTouchDown()
            waitForUpOrCancellation(pass = PointerEventPass.Initial)
        }
    }

/**
 * Standard UI Shimmer Modifier to render placeholder skeleton states efficiently.
 */
@Composable
fun ShimmerModifier(
    width: Dp,
    height: Dp,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(8.dp)
) {
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(shape)
            .shimmerEffect()
    )
}

@Composable
fun Modifier.shimmerEffect(): Modifier {
    val timeMillis = rememberDrawTimeMillis()
    val rootPosition = remember { arrayOf(Offset.Zero) }
    val low = MaterialTheme.colorScheme.surfaceContainerLow
    val high = MaterialTheme.colorScheme.surfaceContainerHigh
    return this
        .onGloballyPositioned { rootPosition[0] = it.positionInRoot() }
        .drawWithCache {
            val shimmer = Brush.linearGradient(listOf(low, high, low), Offset.Zero, Offset(600f, 600f))
            onDrawBehind {
                val sweep = -1000f + (timeMillis() % 2000L) * 2f
                val x = sweep - rootPosition[0].x
                val y = sweep - rootPosition[0].y
                withTransform({ translate(x, y) }) {
                    drawRect(shimmer, topLeft = Offset(-x, -y), size = size)
                }
            }
        }
}

@Composable
fun AnimatedEqualizerBars(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary
) {
    val timeMillis = rememberDrawTimeMillis()
    Canvas(modifier = modifier.width(13.dp).fillMaxHeight()) {
        val time = timeMillis()
        val barWidth = 3.dp.toPx()
        val spacing = 5.dp.toPx()
        repeat(3) { index ->
            val heightFraction = when (index) {
                0 -> 0.2f + 0.6f * trianglePulse(time, 450)
                1 -> 0.3f + 0.7f * trianglePulse(time, 350)
                else -> 0.1f + 0.6f * trianglePulse(time, 550)
            }
            val height = size.height * heightFraction
            drawRoundRect(color, Offset(index * spacing, size.height - height), Size(barWidth, height), CornerRadius(1.dp.toPx()))
        }
    }
}

/**
 * Main content skeleton loading structure for the explore home feed.
 */
@Composable
fun HomeFeedSkeleton() {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 120.dp)
    ) {
        item {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp)) {
                ShimmerModifier(width = 160.dp, height = 40.dp, shape = RoundedCornerShape(12.dp))
                Spacer(modifier = Modifier.height(20.dp))
                // Chip row shimmer
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(4) {
                        ShimmerModifier(width = 72.dp, height = 32.dp, shape = CircleShape)
                    }
                }
            }
        }
        items(4) {
            Column(modifier = Modifier.padding(vertical = 10.dp)) {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    ShimmerModifier(width = 140.dp, height = 26.dp, shape = RoundedCornerShape(8.dp))
                    ShimmerModifier(width = 64.dp, height = 28.dp, shape = CircleShape)
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(4) {
                        Column(horizontalAlignment = Alignment.Start) {
                            ShimmerModifier(width = 170.dp, height = 170.dp, shape = RoundedCornerShape(8.dp))
                            Spacer(modifier = Modifier.height(8.dp))
                            ShimmerModifier(width = 120.dp, height = 16.dp, shape = RoundedCornerShape(6.dp))
                            Spacer(modifier = Modifier.height(4.dp))
                            ShimmerModifier(width = 80.dp, height = 12.dp, shape = RoundedCornerShape(6.dp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Contextual welcome banner dynamically responding to internal application time states.
 */
@Composable
fun WelcomeGreetingBanner(userName: String?) {
    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val greeting = remember(hour) {
        when (hour) { in 0..11 -> "Good Morning"; in 12..16 -> "Good Afternoon"; else -> "Good Evening" }
    }
    val iconResId = remember(hour) {
        when (hour) {
            in 0..11 -> com.lumen.audio.R.drawable.ic_morning
            in 12..16 -> com.lumen.audio.R.drawable.ic_afternoon
            else -> com.lumen.audio.R.drawable.ic_evening
        }
    }
    val name = if (!userName.isNullOrBlank()) userName else "Listener"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(id = iconResId),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = greeting,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.headlineLarge.copy(letterSpacing = (-1).sp),
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
// ===== Search Result Item =====

@Composable
fun SearchResultItem(
    item: SearchItem,
    isCurrentlyPlaying: Boolean,
    isLoading: Boolean,
    onSongMenuClick: ((OnlineSong) -> Unit)? = null,
    onSongTouchDown: ((OnlineSong) -> Unit)? = null,
    showTypeBadge: Boolean = true,
    onClick: () -> Unit
) {
    com.lumen.audio.ui.components.SwipeOnlineSong((item as? SearchItem.Song)?.song) {
        SearchResultRow(item, isCurrentlyPlaying, isLoading, onSongMenuClick, onSongTouchDown, showTypeBadge, onClick)
    }
}

@Composable
private fun SearchResultRow(
    item: SearchItem,
    isCurrentlyPlaying: Boolean,
    isLoading: Boolean,
    onSongMenuClick: ((OnlineSong) -> Unit)? = null,
    onSongTouchDown: ((OnlineSong) -> Unit)? = null,
    showTypeBadge: Boolean = true,
    onClick: () -> Unit
) {
    val backgroundColor = if (isCurrentlyPlaying)
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    else Color.Transparent

    val containerShape = RoundedCornerShape(8.dp)

    val thumbnailUrl = when (item) {
        is SearchItem.Song -> item.song.thumbnailUrl
        is SearchItem.Album -> item.album.thumbnailUrl
        is SearchItem.Artist -> item.artist.thumbnailUrl
        is SearchItem.Playlist -> item.playlist.thumbnailUrl
    }
    val isCircle = item is SearchItem.Artist
    val itemId = when (item) {
        is SearchItem.Song -> item.song.videoId
        is SearchItem.Album -> item.album.browseId
        is SearchItem.Artist -> item.artist.browseId
        is SearchItem.Playlist -> item.playlist.playlistId
    }
    val imageShape = if (isCircle) CircleShape else RoundedCornerShape(4.dp) // Match YT Music sharp rounded corner
    val touchDownModifier = (item as? SearchItem.Song)?.let { songItem ->
        onSongTouchDown?.let { callback -> Modifier.onTouchDown(songItem.song.videoId) { callback(songItem.song) } }
    } ?: Modifier

    Row(
        modifier = touchDownModifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp) // Perfect gap between items
            .clip(containerShape)
            .background(backgroundColor)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    if (item is SearchItem.Song && onSongMenuClick != null) {
                        onSongMenuClick(item.song)
                    }
                }
            )
            .padding(horizontal = 8.dp, vertical = 6.dp), // Tighter inner layout padding
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Thumbnail Image
        Box(modifier = Modifier.size(48.dp)) {
            val thumbRequest = rememberExploreArtRequest(thumbnailUrl, 192)
            AsyncImage(
                model = thumbRequest,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().clip(imageShape).sharedElementIfAvailable("image-$itemId"),
                contentScale = ContentScale.Crop
            )
            if (isLoading) {
                val timeMillis = rememberDrawTimeMillis()
                val shimmerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                Box(
                    modifier = Modifier.fillMaxSize().clip(imageShape)
                        .drawBehind { drawRect(shimmerColor, alpha = 0.3f + 0.4f * trianglePulse(timeMillis(), 800)) },
                    contentAlignment = Alignment.Center
                ) {
                    LoadingIndicator(modifier = Modifier.size(20.dp))
                }
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        // Titles and Details
        Column(modifier = Modifier.weight(1f)) {
            if (item.topResult) Text("Top result", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                text = when (item) {
                    is SearchItem.Song -> item.song.title
                    is SearchItem.Album -> item.album.title
                    is SearchItem.Artist -> item.artist.title
                    is SearchItem.Playlist -> item.playlist.title
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (isCurrentlyPlaying) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (isCurrentlyPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (showTypeBadge && item is SearchItem.Song) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Text(
                            text = if (item.song.title.contains("official video", ignoreCase = true) ||
                                item.song.title.contains("music video", ignoreCase = true)
                            ) "VIDEO" else "SONG",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = when (item) {
                        is SearchItem.Song -> listOfNotNull(
                            ArtistCredit.known(item.song.artist)?.takeUnless { it == item.song.duration },
                            item.song.duration?.takeIf { it.isNotBlank() }
                        ).joinToString(" • ").ifBlank { "Song" }
                        is SearchItem.Album -> "Album • ${item.album.artists.joinToString { it.name }}${item.album.year?.let { " • $it" } ?: ""}"
                        is SearchItem.Artist -> "Artist${item.artist.subscriberCount?.let { " • $it" } ?: ""}"
                        is SearchItem.Playlist -> "Playlist${item.playlist.songCount?.let { " • $it songs" } ?: ""}"
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Trailing Content
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (item is SearchItem.Song && item.song.isExplicit) com.lumen.audio.ui.components.ExplicitBadge()
            if (item is SearchItem.Song && isCurrentlyPlaying && !isLoading) {
                AnimatedEqualizerBars(
                    modifier = Modifier.size(20.dp).height(12.dp),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            
            when (item) {
                is SearchItem.Song -> {
                    if (onSongMenuClick != null) {
                        IconButton(
                            onClick = { onSongMenuClick(item.song) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "More Options",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.size(36.dp))
                    }
                }
                is SearchItem.Album, is SearchItem.Playlist -> {
                    Box(
                        modifier = Modifier.size(36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    Spacer(modifier = Modifier.size(36.dp))
                }
            }
        }
    }
}

// ===== Bento Discovery Cells =====

@Composable
fun BentoCell(
    item: SearchItem,
    modifier: Modifier = Modifier,
    isFeature: Boolean = false,
    onClick: () -> Unit
) {
    val title = when (item) {
        is SearchItem.Song -> item.song.title
        is SearchItem.Album -> item.album.title
        is SearchItem.Artist -> item.artist.title
        is SearchItem.Playlist -> item.playlist.title
    }
    val subtitle = when (item) {
        is SearchItem.Song -> ArtistCredit.display(item.song.artist)
        is SearchItem.Album -> item.album.artists.joinToString { it.name }
        is SearchItem.Artist -> "Artist"
        is SearchItem.Playlist -> item.playlist.author?.name ?: "Playlist"
    }
    val thumbnailUrl = when (item) {
        is SearchItem.Song -> item.song.thumbnailUrl
        is SearchItem.Album -> item.album.thumbnailUrl
        is SearchItem.Artist -> item.artist.thumbnailUrl
        is SearchItem.Playlist -> item.playlist.thumbnailUrl
    }

    Card(
        modifier = modifier.clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val cardArtRequest = rememberExploreArtRequest(thumbnailUrl, if (isFeature) 512 else 320)
            AsyncImage(
                model = cardArtRequest,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = if (isFeature) 0.9f else 0.7f)),
                        startY = 50f
                    )
                )
            )
            Column(
                modifier = Modifier.fillMaxSize().padding(if (isFeature) 16.dp else 12.dp),
                verticalArrangement = Arrangement.Bottom
            ) {
                if (isFeature) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                        shape = CircleShape,
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = "Feature",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Text(
                    text = title,
                    style = if (isFeature) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = if (isFeature) 2 else 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ===== Home Feed Section =====

@Composable
fun HomeSectionRow(
    section: HomeSection,
    currentOnlineSong: OnlineSong?,
    onSongClick: (OnlineSong) -> Unit,
    onAlbumClick: (OnlineAlbum) -> Unit,
    onArtistClick: (OnlineArtist) -> Unit,
    onPlaylistClick: (OnlinePlaylist) -> Unit,
    onSongMenuClick: (OnlineSong) -> Unit,
    onCommunityRadio: (SearchItem) -> Unit,
    onCommunitySave: (SearchItem) -> Unit,
    onSongTouchDown: (OnlineSong) -> Unit = {},
    onSectionClick: (browseId: String, params: String?, title: String) -> Unit = { _, _, _ -> }
) {
    val layout = remember(section) { homeSectionLayout(section) }
    val hasSongsOnly = remember(section) { section.items.isNotEmpty() && section.items.all { it is SearchItem.Song } }

    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        // Universal Section Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = section.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (hasSongsOnly || section.title.contains("daily discover", ignoreCase = true)) {
                    OutlinedButton(
                        onClick = {
                            val songs = section.items.filterIsInstance<SearchItem.Song>().map { it.song }
                            if (songs.isNotEmpty()) onSongClick(songs.first())
                        },
                        modifier = Modifier.height(32.dp),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onBackground
                        )
                    ) {
                        Text("Play all", style = MaterialTheme.typography.labelSmall)
                    }
                }
                
                if (section.browseEndpoint != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(
                        onClick = { onSectionClick(section.browseEndpoint, section.params, section.title) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "See All",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }

        when (layout) {
            // 0. BENTO GRID — High Fidelity Personal Mix
            HomeSectionLayout.PERSONALIZED_MIX -> {
                val items = section.items
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(modifier = Modifier.height(260.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // Dominant Feature
                        BentoCell(
                            item = items[0],
                            modifier = Modifier.weight(1.25f).fillMaxHeight(),
                            isFeature = true,
                            onClick = {
                                when (val it = items[0]) {
                                    is SearchItem.Song -> onSongClick(it.song)
                                    is SearchItem.Album -> onAlbumClick(it.album)
                                    is SearchItem.Artist -> onArtistClick(it.artist)
                                    is SearchItem.Playlist -> onPlaylistClick(it.playlist)
                                }
                            }
                        )
                        // Column of stacked tiles
                        Column(modifier = Modifier.weight(0.75f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            BentoCell(item = items[1], modifier = Modifier.weight(1f).fillMaxWidth(), onClick = {
                                when (val it = items[1]) {
                                    is SearchItem.Song -> onSongClick(it.song)
                                    is SearchItem.Album -> onAlbumClick(it.album)
                                    is SearchItem.Artist -> onArtistClick(it.artist)
                                    is SearchItem.Playlist -> onPlaylistClick(it.playlist)
                                }
                            })
                            BentoCell(item = items[2], modifier = Modifier.weight(1f).fillMaxWidth(), onClick = {
                                when (val it = items[2]) {
                                    is SearchItem.Song -> onSongClick(it.song)
                                    is SearchItem.Album -> onAlbumClick(it.album)
                                    is SearchItem.Artist -> onArtistClick(it.artist)
                                    is SearchItem.Playlist -> onPlaylistClick(it.playlist)
                                }
                            })
                        }
                    }
                    Row(modifier = Modifier.height(130.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // Lower row wide tiles
                        BentoCell(item = items[3], modifier = Modifier.weight(1f).fillMaxHeight(), onClick = {
                            when (val it = items[3]) {
                                is SearchItem.Song -> onSongClick(it.song)
                                is SearchItem.Album -> onAlbumClick(it.album)
                                is SearchItem.Artist -> onArtistClick(it.artist)
                                is SearchItem.Playlist -> onPlaylistClick(it.playlist)
                            }
                        })
                        BentoCell(item = items[4], modifier = Modifier.weight(1f).fillMaxHeight(), onClick = {
                            when (val it = items[4]) {
                                is SearchItem.Song -> onSongClick(it.song)
                                is SearchItem.Album -> onAlbumClick(it.album)
                                is SearchItem.Artist -> onArtistClick(it.artist)
                                is SearchItem.Playlist -> onPlaylistClick(it.playlist)
                            }
                        })
                    }
                }
            }

            // 1. SPEED DIAL — 3×3 Squircle Grid
            HomeSectionLayout.SPEED_DIAL -> {
                val rows = remember(section) { section.items.take(9).chunked(3) }
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rows.forEach { rowItems ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowItems.forEach { item ->
                                val title = when (item) {
                                    is SearchItem.Song -> item.song.title
                                    is SearchItem.Album -> item.album.title
                                    is SearchItem.Artist -> item.artist.title
                                    is SearchItem.Playlist -> item.playlist.title
                                }
                                val thumbnailUrl = when (item) {
                                    is SearchItem.Song -> item.song.thumbnailUrl
                                    is SearchItem.Album -> item.album.thumbnailUrl
                                    is SearchItem.Artist -> item.artist.thumbnailUrl
                                    is SearchItem.Playlist -> item.playlist.thumbnailUrl
                                }
                                Box(
                                    modifier = Modifier.weight(1f).aspectRatio(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            when (item) {
                                                is SearchItem.Song -> onSongClick(item.song)
                                                is SearchItem.Album -> onAlbumClick(item.album)
                                                is SearchItem.Artist -> onArtistClick(item.artist)
                                                is SearchItem.Playlist -> onPlaylistClick(item.playlist)
                                            }
                                        }
                                ) {
                                    val gridArtRequest = rememberExploreArtRequest(thumbnailUrl, 320)
                                    AsyncImage(
                                        model = gridArtRequest,
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                    // Scrim overlay using theme token scrim is always dark by M3 spec
                                    Box(
                                        modifier = Modifier.fillMaxSize().background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    Color.Transparent,
                                                    MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f)
                                                ),
                                                startY = 80f
                                            )
                                        )
                                    )
                                    Text(
                                        text = title,
                                        color = MaterialTheme.colorScheme.inverseOnSurface,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                                    )
                                }
                            }
                            if (rowItems.size < 3) repeat(3 - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                }
            }

            // 2. YOUR DAILY DISCOVER â€” Large Immersive Cards
            HomeSectionLayout.DISCOVER -> {
                val prefetch = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 3) }
                val rowState = rememberLazyListState(prefetchStrategy = prefetch)
                LazyRow(
                    state = rowState,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    itemsIndexed(
                        items = section.items,
                        key = { index, item ->
                            val baseKey = when (item) {
                                is SearchItem.Song -> "discover-song-${item.song.videoId}"
                                is SearchItem.Album -> "discover-album-${item.album.browseId}"
                                is SearchItem.Artist -> "discover-artist-${item.artist.browseId}"
                                is SearchItem.Playlist -> "discover-playlist-${item.playlist.playlistId}"
                            }
                            "$index-$baseKey"
                        },
                        contentType = { _, _ -> "discover_card" }
                    ) { _, item ->
                        val title = when (item) {
                            is SearchItem.Song -> item.song.title
                            is SearchItem.Album -> item.album.title
                            is SearchItem.Artist -> item.artist.title
                            is SearchItem.Playlist -> item.playlist.title
                        }
                        val subtitle = when (item) {
                            is SearchItem.Song -> ArtistCredit.display(item.song.artist)
                            is SearchItem.Album -> item.album.artists.joinToString { it.name }
                            is SearchItem.Artist -> item.artist.subscriberCount ?: "Artist"
                            is SearchItem.Playlist -> item.playlist.author?.name ?: "Playlist"
                        }
                        val thumbnailUrl = when (item) {
                            is SearchItem.Song -> item.song.thumbnailUrl
                            is SearchItem.Album -> item.album.thumbnailUrl
                            is SearchItem.Artist -> item.artist.thumbnailUrl
                            is SearchItem.Playlist -> item.playlist.thumbnailUrl
                        }
                        val promptText = when (item) {
                            is SearchItem.Song -> "Because you liked ${ArtistCredit.known(item.song.artist) ?: item.song.title}"
                            else -> "Handpicked based on your interests"
                        }

                        Box(
                            modifier = Modifier.width(300.dp).height(300.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    when (item) {
                                        is SearchItem.Song -> onSongClick(item.song)
                                        is SearchItem.Album -> onAlbumClick(item.album)
                                        is SearchItem.Artist -> onArtistClick(item.artist)
                                        is SearchItem.Playlist -> onPlaylistClick(item.playlist)
                                    }
                                }
                        ) {
                            val discoverArtRequest = rememberExploreArtRequest(thumbnailUrl, 640)
                            AsyncImage(
                                model = discoverArtRequest,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                            Box(
                                modifier = Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        0f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f),
                                        0.35f to Color.Transparent,
                                        1f to MaterialTheme.colorScheme.scrim.copy(alpha = 0.88f)
                                    )
                                )
                            )
                            Column(
                                modifier = Modifier.fillMaxSize().padding(16.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = title,
                                        color = Color.White,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = subtitle,
                                        color = Color.White.copy(alpha = 0.8f),
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = promptText,
                                    color = Color.White.copy(alpha = 0.65f),
                                    style = MaterialTheme.typography.labelSmall.copy(fontStyle = FontStyle.Italic),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 3. FROM THE COMMUNITY â€” Nested Card with Song Preview
            HomeSectionLayout.COMMUNITY -> {
                val prefetch = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 3) }
                val rowState = rememberLazyListState(prefetchStrategy = prefetch)
                LazyRow(
                    state = rowState,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    itemsIndexed(
                        items = section.items,
                        key = { index, item ->
                            val baseKey = when (item) {
                                is SearchItem.Song -> "community-song-${item.song.videoId}"
                                is SearchItem.Album -> "community-album-${item.album.browseId}"
                                is SearchItem.Artist -> "community-artist-${item.artist.browseId}"
                                is SearchItem.Playlist -> "community-playlist-${item.playlist.playlistId}"
                            }
                            "$index-$baseKey"
                        },
                        contentType = { _, _ -> "community_card" }
                    ) { _, item ->
                        val title = when (item) {
                            is SearchItem.Song -> item.song.title
                            is SearchItem.Album -> item.album.title
                            is SearchItem.Artist -> item.artist.title
                            is SearchItem.Playlist -> item.playlist.title
                        }
                        val author = when (item) {
                            is SearchItem.Song -> ArtistCredit.display(item.song.artist)
                            is SearchItem.Album -> item.album.artists.firstOrNull()?.name ?: ""
                            is SearchItem.Artist -> "Artist"
                            is SearchItem.Playlist -> item.playlist.author?.name ?: "Community Curator"
                        }
                        val songCount = when (item) {
                            is SearchItem.Playlist -> item.playlist.songCount?.let { "$it songs" } ?: ""
                            is SearchItem.Album -> item.album.let { "" }
                            else -> ""
                        }
                        val thumbnailUrl = when (item) {
                            is SearchItem.Song -> item.song.thumbnailUrl
                            is SearchItem.Album -> item.album.thumbnailUrl
                            is SearchItem.Artist -> item.artist.thumbnailUrl
                            is SearchItem.Playlist -> item.playlist.thumbnailUrl
                        }

                        Card(
                            modifier = Modifier.width(320.dp).padding(vertical = 4.dp),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                // Community Pick & count badges
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                    ) {
                                        Text(
                                            text = "Community Pick",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                    if (songCount.isNotBlank()) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHighest
                                        ) {
                                            Text(
                                                text = songCount,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val communityArtRequest = rememberExploreArtRequest(thumbnailUrl, 256)
                                    AsyncImage(
                                        model = communityArtRequest,
                                        contentDescription = null,
                                        modifier = Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)),
                                        contentScale = ContentScale.Crop
                                    )
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(title, style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurface)
                                        Text(author, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Button(
                                        onClick = {
                                            when (item) {
                                                is SearchItem.Song -> onSongClick(item.song)
                                                is SearchItem.Playlist -> onPlaylistClick(item.playlist)
                                                is SearchItem.Album -> onAlbumClick(item.album)
                                                is SearchItem.Artist -> onArtistClick(item.artist)
                                            }
                                        },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        ),
                                        modifier = Modifier.weight(1f).height(44.dp)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Play", fontWeight = FontWeight.Bold)
                                    }
                                    IconButton(
                                        onClick = { onCommunityRadio(item) },
                                        modifier = Modifier
                                            .size(44.dp)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)
                                    ) {
                                        Icon(
                                            Icons.Default.Radio,
                                            contentDescription = "Start Radio",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onCommunitySave(item) },
                                        modifier = Modifier
                                            .size(44.dp)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)
                                    ) {
                                        Icon(
                                            Icons.Default.BookmarkBorder,
                                            contentDescription = "Save to Library",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. GENERAL FALLBACK â€” Song List or Carousel
            else -> {
                if (hasSongsOnly) {
                    val chunkedSongs = remember(section) { section.items.filterIsInstance<SearchItem.Song>().chunked(4) }
                    val prefetch = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 2) }
                    val rowState = rememberLazyListState(prefetchStrategy = prefetch)
                    LazyRow(
                        state = rowState,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        itemsIndexed(
                            items = chunkedSongs,
                            key = { idx, _ -> "song-col-$idx-${section.title}" },
                            contentType = { _, _ -> "song_column" }
                        ) { _, songChunk ->
                            Column(modifier = Modifier.width(320.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                songChunk.forEach { item ->
                                    HomeSongListItem(
                                        song = item.song,
                                        isPlaying = item.song.videoId == currentOnlineSong?.videoId,
                                        onClick = { onSongClick(item.song) },
                                        onMenuClick = { onSongMenuClick(item.song) },
                                        onTouchDown = { onSongTouchDown(item.song) }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val prefetch = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 3) }
                    val rowState = rememberLazyListState(prefetchStrategy = prefetch)
                    LazyRow(
                        state = rowState,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(
                            items = section.items,
                            key = { index, item ->
                                val baseKey = when (item) {
                                    is SearchItem.Song -> "carousel-song-${item.song.videoId}-${section.title}"
                                    is SearchItem.Album -> "carousel-album-${item.album.browseId}-${section.title}"
                                    is SearchItem.Artist -> "carousel-artist-${item.artist.browseId}-${section.title}"
                                    is SearchItem.Playlist -> "carousel-playlist-${item.playlist.playlistId}-${section.title}"
                                }
                                "$index-$baseKey"
                            },
                            contentType = { _, item -> item::class.simpleName }
                        ) { _, item ->
                            HomeCarouselItem(
                                item = item,
                                isPlaying = when (item) {
                                    is SearchItem.Song -> item.song.videoId == currentOnlineSong?.videoId
                                    else -> false
                                },
                                onClick = {
                                    when (item) {
                                        is SearchItem.Song -> onSongClick(item.song)
                                        is SearchItem.Album -> onAlbumClick(item.album)
                                        is SearchItem.Artist -> onArtistClick(item.artist)
                                        is SearchItem.Playlist -> onPlaylistClick(item.playlist)
                                    }
                                },
                                onSongTouchDown = onSongTouchDown
                            )
                        }
                    }
                }
            }
        }
    }
}

// ===== Carousel Item =====

@Composable
fun HomeCarouselItem(
    item: SearchItem,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onSongTouchDown: (OnlineSong) -> Unit = {},
    modifier: Modifier = Modifier.width(160.dp)
) {
    val isCircle = item is SearchItem.Artist
    val imageShape = if (isCircle) CircleShape else RoundedCornerShape(8.dp)
    val itemId = when (item) {
        is SearchItem.Song -> item.song.videoId
        is SearchItem.Album -> item.album.browseId
        is SearchItem.Artist -> item.artist.browseId
        is SearchItem.Playlist -> item.playlist.playlistId
    }
    val thumbnailUrl = when (item) {
        is SearchItem.Song -> item.song.thumbnailUrl
        is SearchItem.Album -> item.album.thumbnailUrl
        is SearchItem.Artist -> item.artist.thumbnailUrl
        is SearchItem.Playlist -> item.playlist.thumbnailUrl
    }
    val title = when (item) {
        is SearchItem.Song -> item.song.title
        is SearchItem.Album -> item.album.title
        is SearchItem.Artist -> item.artist.title
        is SearchItem.Playlist -> item.playlist.title
    }
    val subtitle = when (item) {
        is SearchItem.Song -> ArtistCredit.display(item.song.artist)
        is SearchItem.Album -> item.album.artists.joinToString { it.name }
        is SearchItem.Artist -> item.artist.subscriberCount ?: ""
        is SearchItem.Playlist -> item.playlist.author?.name ?: ""
    }
    val touchDownModifier = (item as? SearchItem.Song)?.let { songItem ->
        Modifier.onTouchDown(songItem.song.videoId) { onSongTouchDown(songItem.song) }
    } ?: Modifier

    Column(
        modifier = modifier
            .then(touchDownModifier)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.Start
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            contentAlignment = Alignment.TopStart
        ) {
            Card(
                modifier = Modifier.fillMaxSize().sharedElementIfAvailable("image-$itemId"),
                shape = imageShape,
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    val cardThumbRequest = rememberExploreArtRequest(thumbnailUrl, 384)
                    AsyncImage(
                        model = cardThumbRequest,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                    if (isPlaying) {
                        Box(
                            modifier = Modifier.fillMaxSize()
                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedEqualizerBars(
                                modifier = Modifier.size(32.dp).height(24.dp),
                                color = MaterialTheme.colorScheme.inverseOnSurface
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onBackground,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = subtitle.ifBlank { " " },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            minLines = 1,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// ===== Song List Item =====

@Composable
fun HomeSongListItem(
    song: OnlineSong,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMenuClick: () -> Unit,
    onTouchDown: () -> Unit = {}
) {
    com.lumen.audio.ui.components.SwipeOnlineSong(song) { HomeSongRow(song, isPlaying, onClick, onMenuClick, onTouchDown) }
}

@Composable
private fun HomeSongRow(
    song: OnlineSong,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMenuClick: () -> Unit,
    onTouchDown: () -> Unit
) {
    Row(
        modifier = Modifier.onTouchDown(song.videoId, onTouchDown)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onMenuClick
            )
            .padding(vertical = 10.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(56.dp)) {
            val rowThumbRequest = rememberExploreArtRequest(song.thumbnailUrl, 224)
            AsyncImage(
                model = rowThumbRequest,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp)),
                contentScale = ContentScale.Crop
            )
            if (isPlaying) {
                Box(
                    modifier = Modifier.fillMaxSize()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedEqualizerBars(
                        modifier = Modifier.size(24.dp).height(16.dp),
                        color = MaterialTheme.colorScheme.inverseOnSurface
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = ArtistCredit.display(song.artist),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onMenuClick) {
            Icon(Icons.Default.MoreVert, "More", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun rememberExploreArtRequest(url: String?, sizePx: Int): ImageRequest =
    com.lumen.audio.ui.rememberArtworkRequest(model = url, sizePx = sizePx)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CompactMenuItem(
    text: String,
    icon: ImageVector,
    shapes: ListItemShapes = ListItemDefaults.shapes(),
    onClick: () -> Unit
) {
    ListItem(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
            )
        },
        shapes = shapes,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        colors = ListItemDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            headlineColor = MaterialTheme.colorScheme.onSurface,
            leadingIconColor = MaterialTheme.colorScheme.primary
        ),
        content = {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OnlineSongBottomSheet(
    song: OnlineSong,
    isPinned: Boolean,
    onDismissRequest: () -> Unit,
    playerSharedViewModel: PlayerSharedViewModel,
    exploreViewModel: ExploreViewModel,
    onPlaylistAddClick: (SongItem) -> Unit,
    onViewCreditsClick: (OnlineSong) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val favoritesManager = remember { FavoritesManager(context) }
    var isFavorite by remember(song.videoId) { mutableStateOf(favoritesManager.isFavorite(song.videoId.hashCode().toLong())) }

    val onlineSongItem = remember(song.videoId) {
        SongItem.createOnlineSong(
            song.videoId,
            song.title,
            song.artist,
            "https://music.youtube.com/watch?v=${song.videoId}",
            song.durationMs,
            song.thumbnailUrl,
            song.artistId,
            song.isExplicit
        )
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        modifier = modifier.statusBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 24.dp, start = 16.dp, end = 16.dp, top = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header Row: Title/Artist + Like + Close
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = ArtistCredit.display(song.artist),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = {
                        val target = !isFavorite
                        favoritesManager.setFavorite(song.videoId.hashCode().toLong(), target)
                        isFavorite = target
                        com.lumen.audio.ui.SnackbarController.showMessage(
                            if (target) "Added to library" else "Removed from library"
                        )
                    }
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.ThumbUp else Icons.Filled.ThumbUpOffAlt,
                        contentDescription = "Like",
                        tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(onClick = onDismissRequest) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Big Square Button Grid: Play next, Share
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Card 1: Play next
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            playerSharedViewModel.addToQueueNext(onlineSongItem)
                            exploreViewModel.addToQueueNext(song)
                            com.lumen.audio.ui.SnackbarController.showMessage("Playing next: ${song.title}")
                            onDismissRequest()
                        }
                        .padding(bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .aspectRatio(1.5f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text("Play next", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                }

                // Card 2: Share
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            val shareIntent = android.content.Intent().apply {
                                action = android.content.Intent.ACTION_SEND
                                val credit = ArtistCredit.known(song.artist)?.let { " by $it" }.orEmpty()
                                putExtra(android.content.Intent.EXTRA_TEXT, "Check out ${song.title}$credit: https://music.youtube.com/watch?v=${song.videoId}")
                                type = "text/plain"
                            }
                            context.startActivity(android.content.Intent.createChooser(shareIntent, "Share via"))
                            onDismissRequest()
                        }
                        .padding(bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .aspectRatio(1.5f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text("Share", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            // Optimized 2-Pane Actions for Landscape Width
            val artistName = ArtistCredit.known(song.artist)
            val menuItems = listOfNotNull(
                Triple("Start mix", Icons.Default.Radio) {
                    exploreViewModel.playOnlineSongWithQueue(song, listOf(song), 0)
                    com.lumen.audio.ui.SnackbarController.showMessage("Starting mix based on ${song.title}")
                    onDismissRequest()
                },
                Triple("Add to queue", Icons.AutoMirrored.Filled.PlaylistPlay) {
                    playerSharedViewModel.addToQueue(onlineSongItem)
                    exploreViewModel.addToQueueLast(song)
                    com.lumen.audio.ui.SnackbarController.showMessage(
                        "Added to queue",
                        iconVector = androidx.compose.material.icons.Icons.AutoMirrored.Filled.PlaylistAdd
                    )
                    onDismissRequest()
                },
                Triple("Add to playlist", Icons.AutoMirrored.Filled.PlaylistAdd) {
                    onPlaylistAddClick(onlineSongItem)
                    onDismissRequest()
                },
                Triple("Download", Icons.Default.Download) {
                    SongDownloader.downloadSong(context, onlineSongItem)
                    onDismissRequest()
                },
                Triple("Go to album", Icons.Default.Album) {
                    val id = song.albumId
                    if (!id.isNullOrBlank()) {
                        exploreViewModel.loadAlbum(id)
                        onDismissRequest()
                    } else {
                        exploreViewModel.loadAlbumForSong(song.title, song.artist, song.albumName, song.videoId)
                        onDismissRequest()
                    }
                },
                if (ArtistCredit.canNavigate(song.artistId, artistName)) Triple("Go to artist", Icons.Default.Person) {
                    val aId = song.artistId
                    if (!aId.isNullOrBlank()) {
                        exploreViewModel.loadArtist(aId)
                    } else if (artistName != null) {
                        exploreViewModel.loadArtistByName(artistName)
                    }
                    onDismissRequest()
                } else null,
                Triple("View song credits", Icons.Default.Groups) {
                    onViewCreditsClick(song)
                    onDismissRequest()
                },
                Triple(
                    if (isPinned) "Unpin from Speed dial" else "Pin to Speed dial",
                    Icons.Default.PushPin
                ) {
                    exploreViewModel.pinToSpeedDial(song)
                    val msg = if (isPinned) "Song removed from Speed Dial!" else "Song pinned to Speed Dial!"
                    com.lumen.audio.ui.SnackbarController.showMessage(msg)
                    onDismissRequest()
                },
                Triple("Not Interested", Icons.Default.Block) {
                    ContentFilterStore.getInstance(context).markNotInterested(song.videoId)
                    exploreViewModel.setNotInterested(song)
                    com.lumen.audio.ui.SnackbarController.showMessage("Song marked as not interested")
                    onDismissRequest()
                },
                if (artistName != null) Triple("Hide Artist ($artistName)", Icons.Default.Block) {
                    ContentFilterStore.getInstance(context).blockArtist(artistName)
                    com.lumen.audio.ui.SnackbarController.showMessage("Hidden artist: $artistName")
                    onDismissRequest()
                } else null
            )

            val menuColumns = if (isLandscape) 2 else 1
            val menuChunks = menuItems.chunked(menuColumns)

            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                menuChunks.forEachIndexed { chunkIdx, chunk ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
                    ) {
                        chunk.forEachIndexed { innerIdx, itemTuple ->
                            val (title, icon, action) = itemTuple
                            val globalIndex = chunkIdx * menuColumns + innerIdx
                            Box(modifier = Modifier.weight(1f)) {
                                CompactMenuItem(
                                    text = title,
                                    icon = icon,
                                    shapes = if (isLandscape) {
                                        ListItemDefaults.shapes()
                                    } else {
                                        ListItemDefaults.segmentedShapes(index = globalIndex, count = menuItems.size)
                                    },
                                    onClick = action
                                )
                            }
                        }
                        if (chunk.size < menuColumns) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

