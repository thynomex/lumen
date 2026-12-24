@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.lumen.audio.ui.explore

import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.ui.canvas.CanvasDetail
import com.lumen.audio.ui.canvas.CanvasEntity
import com.lumen.audio.ui.canvas.DetailCanvas

import com.lumen.audio.data.innertube.toPlayableSong
import com.lumen.audio.data.innertube.thumbnailUrlOrNull
import com.lumen.audio.ui.library.PlaylistDownloadAction
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumen.audio.data.innertube.AlbumPage
import com.lumen.audio.data.innertube.ArtistPage
import com.lumen.audio.data.innertube.HomeSection
import com.lumen.audio.data.innertube.OnlineAlbum
import com.lumen.audio.data.innertube.OnlineArtist
import com.lumen.audio.data.innertube.OnlinePlaylist
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.PlaylistPage
import com.lumen.audio.data.innertube.SearchItem
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lumen.audio.viewmodel.PlayerSharedViewModel


/**
 * Enhanced premium detail view for an Album using Parallax visual language.
 */
@Composable
fun AlbumDetailView(
    albumPage: AlbumPage,
    onArtist: (com.lumen.audio.data.innertube.OnlineArtistRef) -> Unit,
    currentOnlineSong: OnlineSong?,
    isLoadingStream: Boolean,
    onBack: () -> Unit,
    onSongClick: (OnlineSong, List<OnlineSong>, Int) -> Unit,
    onSongMenuClick: (OnlineSong) -> Unit,
    onStartRadioClick: (String) -> Unit
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    AdaptiveDetailContainer(
        isLandscape = isLandscape,
        thumbnailUrl = albumPage.album.thumbnailUrl,
        motionCover = { DetailCanvas(CanvasDetail(CanvasEntity.ALBUM, albumPage.album.browseId, albumPage.album.title,
            albumPage.album.artists.firstOrNull()?.name.orEmpty()), Modifier.matchParentSize()) },
        title = albumPage.album.title,
        subtitle = listOfNotNull(albumPage.album.artists.firstOrNull()?.name,
            albumPage.album.year?.toString(), "${albumPage.songs.size} tracks",
            collectionDuration(albumPage.songs)).joinToString(" • "),
        onSubtitleClick = albumPage.album.artists.firstOrNull()?.let { artist -> { onArtist(artist) } },
        sharedElementKey = albumPage.album.browseId,
        onBack = onBack,
        headerActions = {
            val songs = albumPage.songs
            IconButton(enabled = songs.isNotEmpty(), onClick = {
                val shuffled = songs.shuffled()
                onSongClick(shuffled.first(), shuffled, 0)
            }) { Icon(Icons.Default.Shuffle, "Shuffle") }
            Button(modifier = Modifier.weight(1f), enabled = songs.isNotEmpty(), onClick = {
                onSongClick(songs.first(), songs, 0)
            }) {
                Icon(Icons.Default.PlayArrow, null)
                Text("Play")
            }
            IconButton(enabled = songs.isNotEmpty(), onClick = { onStartRadioClick(songs.first().videoId) }) {
                Icon(Icons.Default.Radio, "Start Radio")
            }
        }
    ) {
        item {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
            )
        }
        item(key = "download-tracks") {
            CollectionActions(albumPage.album.title, albumPage.album.thumbnailUrl,
                "https://music.youtube.com/browse/${albumPage.album.browseId}", albumPage.album.playlistId) { albumPage.songs }
            PlaylistDownloadAction(albumPage.album.title) { albumPage.songs.map { it.toPlayableSong() } }
        }
        itemsIndexed(
            items = albumPage.songs,
            key = { index, song -> "album-song-${song.videoId}-$index" },
            contentType = { _, _ -> "album_song" }
        ) { index, song ->
            SearchResultItem(
                item = SearchItem.Song(song),
                isCurrentlyPlaying = song.videoId == currentOnlineSong?.videoId,
                isLoading = isLoadingStream && song.videoId == currentOnlineSong?.videoId,
                onSongMenuClick = onSongMenuClick,
                onClick = { onSongClick(song, albumPage.songs, index) }
            )
        }
    }
}

/**
 * Enhanced premium detail view for a Playlist leveraging Unified Parallax system.
 */
@Composable
fun PlaylistDetailView(
    playlistPage: PlaylistPage,
    currentOnlineSong: OnlineSong?,
    isLoadingStream: Boolean,
    onBack: () -> Unit,
    isPaging: Boolean,
    onPlay: (index: Int, shuffle: Boolean) -> Unit,
    onSongMenuClick: (OnlineSong) -> Unit,
    onStartRadioClick: (String) -> Unit,
    onRefresh: () -> Unit,
    onMore: () -> Unit
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    AdaptiveDetailContainer(
        isLandscape = isLandscape,
        thumbnailUrl = playlistPage.playlist.thumbnailUrl,
        motionCover = { DetailCanvas(CanvasDetail(CanvasEntity.PLAYLIST, playlistPage.playlist.playlistId, playlistPage.playlist.title,
            playlistPage.playlist.author?.name.orEmpty()), Modifier.matchParentSize()) },
        title = playlistPage.playlist.title,
        subtitle = listOfNotNull(playlistPage.playlist.author?.name,
            "${playlistPage.songs.size} tracks", collectionDuration(playlistPage.songs)).joinToString(" • "),
        sharedElementKey = playlistPage.playlist.playlistId,
        onBack = onBack,
        headerActions = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { onPlay(0, true) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(50.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Shuffle, contentDescription = "Shuffle")
                    }
                }
                Button(
                    onClick = { onPlay(0, false) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF141414)
                    ),
                    modifier = Modifier.height(50.dp).weight(1f)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Play", fontWeight = FontWeight.Bold)
                }
                Surface(
                    onClick = {
                        if (playlistPage.songs.isNotEmpty()) onStartRadioClick(playlistPage.songs.first().videoId)
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(50.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Radio, contentDescription = "Start Radio")
                    }
                }
            }
        }
    ) {
        item {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
            )
        }
        item(key = "download-tracks") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CollectionActions(playlistPage.playlist.title, playlistPage.playlist.thumbnailUrl,
                    "https://music.youtube.com/playlist?list=${playlistPage.playlist.playlistId.removePrefix("VL")}",
                    playlistPage.playlist.playlistId) { com.lumen.audio.data.innertube.YouTubeMusic.allPlaylistSongs(playlistPage) }
                PlaylistDownloadAction(playlistPage.playlist.title) {
                    com.lumen.audio.data.innertube.YouTubeMusic.allPlaylistSongs(playlistPage).map { it.toPlayableSong() }
                }
            }
            com.lumen.audio.ui.library.EditYouTubePlaylist(playlistPage, onRefresh, onBack)
        }
        itemsIndexed(
            items = playlistPage.songs,
            key = { index, song -> "playlist-song-${song.videoId}-$index" },
            contentType = { _, _ -> "playlist_song" }
        ) { index, song ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(26.dp)
                )
                Box(modifier = Modifier.weight(1f)) {
                    SearchResultItem(
                        item = SearchItem.Song(song),
                        isCurrentlyPlaying = song.videoId == currentOnlineSong?.videoId,
                        isLoading = isLoadingStream && song.videoId == currentOnlineSong?.videoId,
                        onSongMenuClick = onSongMenuClick,
                        showTypeBadge = false,
                        onClick = { onPlay(index, false) }
                    )
                }
            }
        }
        if (playlistPage.continuation != null) item {
            if (isPaging) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            else androidx.compose.material3.TextButton(onClick = onMore) { Text("Retry loading tracks") }
        }
    }
}

private fun collectionDuration(songs: List<OnlineSong>): String? {
    val minutes = songs.sumOf { it.durationMs } / 60_000L
    return when {
        minutes <= 0 -> null
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} hr ${minutes % 60} min"
    }
}

@Composable
private fun ArtistProfile(
    page: ArtistPage,
    onAlbumClick: (OnlineAlbum) -> Unit,
    onSongClick: (OnlineSong, List<OnlineSong>, Int) -> Unit
) {
    val context = LocalContext.current
    val artist = page.artist
    val latest = remember(page.sections) {
        val sections = page.sections
        val section = sections.firstOrNull { it.title.contains("latest", true) || it.title.contains("new release", true) }
            ?: sections.firstOrNull { it.title.contains("album", true) || it.title.contains("single", true) }
        section?.items?.firstOrNull { it is SearchItem.Album || it is SearchItem.Song }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        page.description?.takeIf { it.isNotBlank() }?.let { bio ->
            var expanded by remember(artist.browseId) { mutableStateOf(false) }
            Text(bio, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "Read more") }
        }
        Row {
            TextButton(onClick = {
                val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Artist", artist.title))
                com.lumen.audio.ui.SnackbarController.showMessage("Artist name copied")
            }) { Text("Copy name") }
            TextButton(onClick = {
                com.lumen.audio.data.personalization.ContentFilterStore.getInstance(context).blockArtist(artist.title)
                com.lumen.audio.ui.SnackbarController.showMessage("Hidden artist: ${artist.title}")
            }) { Text("Don’t recommend") }
        }
        if (latest != null) {
            val title = when (latest) {
                is SearchItem.Album -> latest.album.title
                is SearchItem.Song -> latest.song.title
                else -> return@Column
            }
            Surface(onClick = {
                when (latest) {
                    is SearchItem.Album -> onAlbumClick(latest.album)
                    is SearchItem.Song -> onSongClick(latest.song, listOf(latest.song), 0)
                }
            }, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(model = latest.thumbnailUrlOrNull(), contentDescription = null,
                        modifier = Modifier.size(88.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                    Column(Modifier.weight(1f)) {
                        Text("Latest release", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val year = (latest as? SearchItem.Album)?.album?.year
                        Text(if (latest is SearchItem.Song) "Play single" else listOfNotNull("View album", year).joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Default.ChevronRight, null)
                }
            }
        }
    }
}

/**
 * High-Fidelity Detail view for an Artist with Parallax scaling and Dynamic Content rendering.
 */
@Composable
fun ArtistDetailView(
    artistPage: ArtistPage,
    onCommunityRadio: (SearchItem) -> Unit,
    onCommunitySave: (SearchItem) -> Unit,
    currentOnlineSong: OnlineSong?,
    isSubscribed: Boolean = false,
    onBack: () -> Unit,
    onSongClick: (OnlineSong, List<OnlineSong>, Int) -> Unit,
    onAlbumClick: (OnlineAlbum) -> Unit,
    onPlaylistClick: (OnlinePlaylist) -> Unit,
    onArtistClick: (OnlineArtist) -> Unit,
    onSongMenuClick: (OnlineSong) -> Unit,
    onSubscribeClick: ((String) -> Unit)? = null,
    onStartRadioClick: ((String) -> Unit)? = null,
    onSectionClick: ((String, String?, String) -> Unit)? = null
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    val formattedSubtitle = remember(artistPage.artist.subscriberCount) {
        val raw = artistPage.artist.subscriberCount ?: ""
        if (raw.isBlank()) return@remember ""
        val parts = raw.split(Regex(pattern = " • | •|• |•| · |·|,"))
        parts.joinToString(" • ") { part ->
            val trimmed = part.trim()
            val lower = trimmed.lowercase()
            when {
                lower.contains("subscriber") || lower.contains("subscribers") || lower.contains("subs") -> {
                    trimmed.replace("subscribers", "Subscribers", ignoreCase = true)
                        .replace("subscriber", "Subscriber", ignoreCase = true)
                        .replace("subs", "Subscribers", ignoreCase = true)
                }

                lower.contains("monthly listener") || lower.contains("monthly listeners") || lower.contains(
                    "listeners"
                ) -> {
                    trimmed.replace("monthly listeners", "Monthly Listeners", ignoreCase = true)
                        .replace("monthly listener", "Monthly Listener", ignoreCase = true)
                        .replace("listeners", "Monthly Listeners", ignoreCase = true)
                }

                else -> "$trimmed Subscribers"
            }
        }
    }

    AdaptiveDetailContainer(
        isLandscape = isLandscape,
        thumbnailUrl = artistPage.artist.thumbnailUrl,
        motionCover = { DetailCanvas(CanvasDetail(CanvasEntity.ARTIST, artistPage.artist.browseId, artistPage.artist.title, ""),
            Modifier.matchParentSize()) },
        title = artistPage.artist.title,
        subtitle = formattedSubtitle,
        isCircular = true,
        sharedElementKey = artistPage.artist.browseId,
        onBack = onBack,
        headerActions = {
            // Follow/Subscribe Button
            if (onSubscribeClick != null) {
                val label = if (isSubscribed) "Subscribed" else "Subscribe"
                FilledTonalButton(
                    onClick = {
                        onSubscribeClick(artistPage.artist.browseId)
                    },
                    shape = CircleShape,
                    modifier = Modifier.height(38.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isSubscribed) {
                            MaterialTheme.colorScheme.surfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        contentColor = if (isSubscribed) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        }
                    )
                ) {
                    Text(
                        label,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Start Radio Button
            if (onStartRadioClick != null) {
                IconButton(
                    onClick = {
                        val allSongs = artistPage.sections.flatMap { it.items }
                            .filterIsInstance<SearchItem.Song>().map { it.song }
                        if (allSongs.isNotEmpty()) onStartRadioClick(allSongs.random().videoId)
                    },
                    modifier = Modifier.size(40.dp)
                        .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
                ) {
                    Icon(
                        painter = painterResource(id = com.lumen.audio.R.drawable.ic_radio),
                        contentDescription = "Start Radio",
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(2.dp))
            }

            // Play All Button
            IconButton(
                onClick = {
                    val allSongs = artistPage.sections.flatMap { it.items }
                        .filterIsInstance<SearchItem.Song>().map { it.song }
                    if (allSongs.isNotEmpty()) onSongClick(allSongs.first(), allSongs, 0)
                },
                modifier = Modifier.size(56.dp)
                    .background(MaterialTheme.colorScheme.onBackground, CircleShape)
            ) {
                Icon(painter = painterResource(id = com.lumen.audio.R.drawable.ic_play)
                    , "Play All",
                    tint = MaterialTheme.colorScheme.background,
                    modifier = Modifier.size(28.dp))
            }
        }
    ) {
        item(key = "artist-library-actions") {
            ArtistProfile(artistPage, onAlbumClick, onSongClick)
            CollectionActions("${artistPage.artist.title} (Top Tracks)", artistPage.artist.thumbnailUrl,
                "https://music.youtube.com/channel/${artistPage.artist.browseId}") {
                artistPage.sections.flatMap { section -> section.items.filterIsInstance<SearchItem.Song>().map { it.song } }
                    .distinctBy { it.videoId }
            }
        }
        artistPage.sections.forEach { section ->
            val isTopSongs = section.title.contains("song", ignoreCase = true)
            if (isTopSongs) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Top songs", style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable {
                                if (section.browseEndpoint != null) {
                                    onSectionClick?.invoke(section.browseEndpoint, section.params, "Top songs")
                                } else {
                                    val songs = section.items.filterIsInstance<SearchItem.Song>().map { it.song }
                                    if (songs.isNotEmpty()) onSongClick(songs.first(), songs, 0)
                                }
                            }
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = if (section.browseEndpoint != null) "See all" else "Play all",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Default.ChevronRight, "See all",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                val songs = section.items.filterIsInstance<SearchItem.Song>()
                val topSongsToTake = songs.take(5)
                val columns = if (isLandscape) 2 else 1
                val songChunks = topSongsToTake.chunked(columns)

                songChunks.forEachIndexed { chunkIdx, chunk ->
                    item(key = "top-songs-row-$chunkIdx") {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            chunk.forEachIndexed { colIdx, item ->
                                val song = item.song
                                val isPlaying = song.videoId == currentOnlineSong?.videoId
                                val index = chunkIdx * columns + colIdx
                                Box(modifier = Modifier.weight(1f)) {
                                    ArtistTopSongItem(
                                        song = song,
                                        isPlaying = isPlaying,
                                        onClick = { onSongClick(song, songs.map { it.song }, index) },
                                        onMenuClick = { onSongMenuClick(song) }
                                    )
                                }
                            }
                            if (chunk.size < columns) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                item {
                    HomeSectionRow(
                        section = section,
                        onCommunityRadio = onCommunityRadio,
                        onCommunitySave = onCommunitySave,
                        currentOnlineSong = currentOnlineSong,
                        onSongClick = { song ->
                            val sectionSongs = section.items.filterIsInstance<SearchItem.Song>().map { it.song }
                            val idx = sectionSongs.indexOfFirst { it.videoId == song.videoId }
                            onSongClick(song, sectionSongs, idx)
                        },
                        onAlbumClick = onAlbumClick,
                        onArtistClick = onArtistClick,
                        onPlaylistClick = onPlaylistClick,
                        onSongMenuClick = onSongMenuClick,
                        onSectionClick = { browseId, params, title ->
                            onSectionClick?.invoke(browseId, params, title)
                        }
                    )
                }
            }
        }
    }
}

/**
 * Adaptive container that hosts both optimized 2-pane landscape layout and hero parallax portrait layout.
 */
@Composable
fun AdaptiveDetailContainer(
    isLandscape: Boolean,
    thumbnailUrl: String?,
    title: String,
    subtitle: String,
    onSubtitleClick: (() -> Unit)? = null,
    isCircular: Boolean = false,
    sharedElementKey: String? = null,
    headerActions: @Composable (RowScope.() -> Unit)?,
    onBack: () -> Unit,
    motionCover: (@Composable BoxScope.() -> Unit)? = null,
    content: LazyListScope.() -> Unit
) {
    val lazyListState = rememberLazyListState()

    val context = LocalContext.current
    val activity = remember(context) { context as? androidx.fragment.app.FragmentActivity }
    val playerSharedViewModel = remember(activity) {
        activity?.let { androidx.lifecycle.ViewModelProvider(it)[PlayerSharedViewModel::class.java] }
    }
    val isPlayerExpanded = playerSharedViewModel?.isPlayerExpanded?.collectAsStateWithLifecycle()?.value ?: false

    androidx.activity.compose.BackHandler(enabled = !isPlayerExpanded) {
        onBack()
    }

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        if (isLandscape) {
        // --- LANDSCAPE TWO-PANE ---
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // Ambient glass backdrop in landscape mode
            if (!thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = com.lumen.audio.ui.rememberArtworkRequest(thumbnailUrl, 128),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = 0.22f }
                        .blur(56.dp),
                    contentScale = ContentScale.Crop
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.88f))
                )
            }
            
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .displayCutoutPadding(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // LEFT: Sticky Hero (Fixed premium width to eliminate stretching)
                Box(
                    modifier = Modifier
                        .width(320.dp)
                        .fillMaxHeight()
                        .padding(start = 16.dp, top = 24.dp, bottom = 24.dp, end = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val baseModifier = Modifier
                        .fillMaxHeight(0.85f)
                        .aspectRatio(1f)
                        .clip(if (isCircular) CircleShape else RoundedCornerShape(24.dp))

                    Box(if (sharedElementKey != null) baseModifier.sharedElementIfAvailable("image-$sharedElementKey") else baseModifier) {
                        AsyncImage(model = thumbnailUrl, contentDescription = null, modifier = Modifier.matchParentSize(),
                            contentScale = ContentScale.Crop)
                        if (!isPlayerExpanded) motionCover?.invoke(this)
                    }
                }

                // RIGHT: Scrollable Info & Content (Consumes remaining width tightly)
                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = PaddingValues(top = 32.dp, bottom = 120.dp, start = 8.dp, end = 24.dp)
                ) {
                    item {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = if (sharedElementKey != null) {
                                Modifier.sharedElementIfAvailable("title-$sharedElementKey")
                            } else Modifier
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = subtitle,
                            modifier = if (onSubtitleClick != null) Modifier.clickable(onClick = onSubtitleClick) else Modifier,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                    if (headerActions != null) {
                        item {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                headerActions()
                            }
                        }
                    }
                    item { Spacer(modifier = Modifier.height(16.dp)) }
                    content()
                }
            }

            // Floating Back Button (High-contrast visible)
            Box(modifier = Modifier.statusBarsPadding().padding(start = 16.dp, top = 16.dp)) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                    shape = IconButtonDefaults.filledShape
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack, 
                        contentDescription = "Back", 
                        tint = MaterialTheme.colorScheme.onSurface
                    )


                }
            }
        }
    } else {
        // --- PORTRAIT: PARALLAX ---
        val density = LocalDensity.current
        val fadeDistancePx = with(density) { 240.dp.toPx() }
        val imageAlphaState = remember(fadeDistancePx) {
            derivedStateOf {
                val offset = if (lazyListState.firstVisibleItemIndex == 0) lazyListState.firstVisibleItemScrollOffset.toFloat() else fadeDistancePx
                1f - (offset / fadeDistancePx).coerceIn(0f, 1f)
            }
        }
        val showMotionCover by remember(fadeDistancePx) {
            derivedStateOf { imageAlphaState.value > .02f }
        }

        // 1:1 scroll tracking to move elements up in perfect sync with the list (no parallax)
        val scrollOffsetState = remember(fadeDistancePx) {
            derivedStateOf {
                if (lazyListState.firstVisibleItemIndex == 0) {
                    -lazyListState.firstVisibleItemScrollOffset.toFloat()
                } else {
                    -fadeDistancePx
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // Ambient dynamic blurred background art
            if (!thumbnailUrl.isNullOrBlank()) {
                val ambientArtRequest = com.lumen.audio.ui.rememberArtworkRequest(thumbnailUrl, 128)
                AsyncImage(
                    model = ambientArtRequest,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp)
                        .graphicsLayer {
                            alpha = imageAlphaState.value * 0.5f
                            translationY = scrollOffsetState.value
                        }
                        .blur(56.dp),
                    contentScale = ContentScale.Crop
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp)
                        .graphicsLayer {
                            translationY = scrollOffsetState.value
                        }
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.2f),
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                                    MaterialTheme.colorScheme.background
                                )
                            )
                        )
                )
            }

            // Foreground image translating 1:1 on scroll
            Box(modifier = Modifier.fillMaxWidth().height(400.dp)) {
                val baseModifier = Modifier.fillMaxSize().graphicsLayer {
                    alpha = imageAlphaState.value
                    translationY = scrollOffsetState.value
                }
                Box(if (sharedElementKey != null) baseModifier.sharedElementIfAvailable("image-$sharedElementKey") else baseModifier) {
                    AsyncImage(model = thumbnailUrl, contentDescription = null, modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop)
                    if (showMotionCover && !isPlayerExpanded) motionCover?.invoke(this)
                }
                Box(
                    modifier = Modifier.fillMaxSize()
                        .graphicsLayer {
                            alpha = imageAlphaState.value
                            translationY = scrollOffsetState.value
                        }
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.45f),
                                0.35f to Color.Black.copy(alpha = 0.22f),
                                0.68f to Color.Black.copy(alpha = 0.72f),
                                1.0f to MaterialTheme.colorScheme.background
                            )
                        )
                )
            }

            LazyColumn(
                state = lazyListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 120.dp)
            ) {
                item { Spacer(modifier = Modifier.height(240.dp)) }

                item {
                    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.displayMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = if (sharedElementKey != null) {
                                Modifier.sharedElementIfAvailable("title-$sharedElementKey")
                            } else Modifier
                        )
                        if (subtitle.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = subtitle,
                                modifier = if (onSubtitleClick != null) Modifier.clickable(onClick = onSubtitleClick) else Modifier,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                if (headerActions != null) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            headerActions()
                        }
                    }
                }

                content()
            }

            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.45f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack, 
                        contentDescription = "Back", 
                        tint = Color.White
                    )
                }
            }
        }
    }
}
}

@Composable
fun ArtistTopSongItem(
    song: OnlineSong,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    com.lumen.audio.ui.components.SwipeOnlineSong(song) { ArtistTopSongRow(song, isPlaying, onClick, onMenuClick, modifier) }
}

@Composable
private fun ArtistTopSongRow(
    song: OnlineSong,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onMenuClick
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(56.dp)) {
            AsyncImage(
                model = com.lumen.audio.ui.rememberArtworkRequest(song.thumbnailUrl, 224),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)),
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
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${ArtistCredit.display(song.artist)}${song.duration?.let { " • $it" } ?: ""}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onMenuClick) {
            Icon(Icons.Default.MoreVert, "More", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Animated skeleton shown while waiting for Detail content to load.
 */
@Composable
fun DetailScreenSkeleton() {
    Column(
        modifier = Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .displayCutoutPadding()
            .padding(16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ShimmerModifier(width = 140.dp, height = 140.dp, shape = RoundedCornerShape(16.dp))
            Spacer(modifier = Modifier.width(16.dp))
            Column {
                ShimmerModifier(width = 160.dp, height = 24.dp, shape = RoundedCornerShape(8.dp))
                Spacer(modifier = Modifier.height(8.dp))
                ShimmerModifier(width = 100.dp, height = 16.dp, shape = RoundedCornerShape(6.dp))
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShimmerModifier(width = 90.dp, height = 36.dp, shape = RoundedCornerShape(18.dp))
                    ShimmerModifier(width = 90.dp, height = 36.dp, shape = RoundedCornerShape(18.dp))
                }
            }
        }
        Spacer(modifier = Modifier.height(32.dp))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(6) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ShimmerModifier(width = 48.dp, height = 48.dp, shape = RoundedCornerShape(6.dp))
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        ShimmerModifier(width = 160.dp, height = 16.dp, shape = RoundedCornerShape(8.dp))
                        Spacer(modifier = Modifier.height(4.dp))
                        ShimmerModifier(width = 100.dp, height = 12.dp, shape = RoundedCornerShape(6.dp))
                    }
                }
            }
        }
    }
}

/**
 * Reusable Material 3 Expressive Button Group (Shuffle / Radio).
 * Renders standard M3 Expressive buttons utilizing native shape morphing
 * and native width animation on click/interaction.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveConnectedButtonGroup(
    onShuffleClick: () -> Unit,
    onRadioClick: () -> Unit,
    modifier: Modifier = Modifier
) {

    androidx.compose.material3.ButtonGroup(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        expandedRatio = 0.3f,
        overflowIndicator = {}
    ) {
        val scope = this
        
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
                    onClick = onShuffleClick,
                    modifier = with(scope) {
                        Modifier
                            .animateWidth(interactionSource)
                            .weight(1f)
                            .height(52.dp)
                    },
                    interactionSource = interactionSource,
                    shape = RoundedCornerShape(cornerRadius),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Default.Shuffle, null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Shuffle", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            menuContent = {}
        )
        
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
                    label = "RadioCorner"
                )
                androidx.compose.material3.Button(
                    onClick = onRadioClick,
                    modifier = with(scope) {
                        Modifier
                            .animateWidth(interactionSource)
                            .weight(1f)
                            .height(52.dp)
                    },
                    interactionSource = interactionSource,
                    shape = RoundedCornerShape(cornerRadius),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Default.Radio, null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Radio", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            menuContent = {}
        )
    }
}

/**
 * Generic detail view for any section type (Albums, Artists, Playlists, Songs)
 */
@Composable
fun SectionDetailView(
    section: HomeSection,
    currentOnlineSong: OnlineSong?,
    isLoadingStream: Boolean,
    onBack: () -> Unit,
    onSongClick: (OnlineSong, List<OnlineSong>, Int) -> Unit,
    onAlbumClick: (OnlineAlbum) -> Unit,
    onPlaylistClick: (OnlinePlaylist) -> Unit,
    onArtistClick: (OnlineArtist) -> Unit,
    onSongMenuClick: (OnlineSong) -> Unit,
    onStartRadioClick: (String) -> Unit
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val hasSongsOnly = section.items.isNotEmpty() && section.items.all { it is SearchItem.Song }

    if (hasSongsOnly) {
        val songs = section.items.filterIsInstance<SearchItem.Song>().map { it.song }
        AdaptiveDetailContainer(
            isLandscape = isLandscape,
            thumbnailUrl = songs.firstOrNull()?.thumbnailUrl,
            title = section.title,
            subtitle = "Songs • ${songs.size} items",
            sharedElementKey = section.title,
            onBack = onBack,
            headerActions = {
                ExpressiveConnectedButtonGroup(
                    onShuffleClick = { songs.shuffled().let { shuffled -> shuffled.firstOrNull()?.let { onSongClick(it, shuffled, 0) } } },
                    onRadioClick = { if (songs.isNotEmpty()) onStartRadioClick(songs.random().videoId) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        ) {
            item {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                )
            }
            itemsIndexed(
                items = songs,
                key = { index, song -> "section-song-${song.videoId}-$index" },
                contentType = { _, _ -> "section_song" }
            ) { index, song ->
                SearchResultItem(
                    item = SearchItem.Song(song),
                    isCurrentlyPlaying = song.videoId == currentOnlineSong?.videoId,
                    isLoading = isLoadingStream && song.videoId == currentOnlineSong?.videoId,
                    onSongMenuClick = onSongMenuClick,
                    onClick = { onSongClick(song, songs, index) }
                )
            }
        }
    } else {
        val firstItemThumb = when (val item = section.items.firstOrNull()) {
            is SearchItem.Song -> item.song.thumbnailUrl
            is SearchItem.Album -> item.album.thumbnailUrl
            is SearchItem.Artist -> item.artist.thumbnailUrl
            is SearchItem.Playlist -> item.playlist.thumbnailUrl
            null -> null
        }

        val columns = if (isLandscape) 4 else 2
        val chunked = remember(section.items, columns) { section.items.chunked(columns) }

        AdaptiveDetailContainer(
            isLandscape = isLandscape,
            thumbnailUrl = firstItemThumb,
            title = section.title,
            subtitle = "Collection • ${section.items.size} items",
            sharedElementKey = section.title,
            onBack = onBack,
            headerActions = null
        ) {
            item {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                )
            }

            itemsIndexed(
                items = chunked,
                key = { idx, _ -> "section-grid-row-$idx" },
                contentType = { _, _ -> "section_grid_row" }
            ) { _, rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    rowItems.forEach { item ->
                        Box(modifier = Modifier.weight(1f)) {
                            HomeCarouselItem(
                                item = item,
                                isPlaying = when (item) {
                                    is SearchItem.Song -> item.song.videoId == currentOnlineSong?.videoId
                                    else -> false
                                },
                                onClick = {
                                    when (item) {
                                        is SearchItem.Song -> onSongClick(item.song, listOf(item.song), 0)
                                        is SearchItem.Album -> onAlbumClick(item.album)
                                        is SearchItem.Artist -> onArtistClick(item.artist)
                                        is SearchItem.Playlist -> onPlaylistClick(item.playlist)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    if (rowItems.size < columns) {
                        repeat(columns - rowItems.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

