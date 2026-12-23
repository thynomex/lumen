package com.lumen.audio.data.innertube

import android.util.Log
import com.google.gson.JsonObject
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.response.AccountsListResponse
import com.metrolist.innertubex.pages.browsePage
import com.metrolist.innertubex.pages.charts
import com.metrolist.innertubex.pages.moreSearchResults
import com.metrolist.innertubex.pages.moreSections
import com.metrolist.innertubex.pages.searchPage
import io.ktor.client.call.body
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.time.Duration.Companion.milliseconds

/** High-level YouTube Music API facade. */
object YouTubeMusic {
    private const val TAG = "YouTubeMusic"
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val streamUrlCache = StreamRequestCache<StreamSelectionKey, ResolvedStream>(
        scope = appScope,
        maxEntries = 200,
        expiresAt = { stream, now -> StreamCachePolicy.expiresAt(stream.url, now) }
    )
    private val playerResultCache = StreamRequestCache<StreamSelectionKey, PlayerResult>(
        scope = appScope,
        maxEntries = 200,
        expiresAt = { player, now ->
            player.streams.minOfOrNull { StreamCachePolicy.expiresAt(it.url, now) } ?: now
        }
    )
    private val trackMetadata = PlayerMetadataStore()
    private val watchTrackCache = StreamRequestCache<String, OnlineSong>(
        scope = appScope,
        maxEntries = 200,
        expiresAt = { _, now -> now + StreamCachePolicy.MAX_AGE_MS }
    )
    private val webMetadataCache = PlayerWebMetadataCache(appScope, InnerTubeClient::playerWebRemix)
    private val nativeRetryPolicy = NativePlayerRetryPolicy()
    private val innerTubeX get() = InnerTubeBase.innerTube
    private val prefetchLock = Any()
    private var prefetchJob: Job? = null
    private var prefetchedVideoId: String? = null

    /** Keep speculative traffic to one track and disable it in Data Saver. */
    @JvmStatic
    fun prefetch(videoId: String?) {
        if (videoId.isNullOrBlank()) return
        if (NewPipeStreamExtractor.selectionKey(videoId).quality == StreamQuality.DATA_SAVER) return
        synchronized(prefetchLock) {
            if (prefetchedVideoId == videoId && prefetchJob?.isActive == true) return
            prefetchJob?.cancel()
            prefetchedVideoId = videoId
            prefetchJob = appScope.launch(start = CoroutineStart.LAZY) {
                withTimeoutOrNull(10_000L) { getStreamUrl(videoId) }
            }.also { it.start() }
        }
    }

    @JvmStatic
    fun invalidateStream(videoId: String) {
        nativeRetryPolicy.invalidate(videoId)
        InnerTubeXResolver.invalidateVideo(videoId)
        // Drop raw URLs first, before a facade waiter can rejoin a fresh generation.
        NewPipeStreamExtractor.clearVideoCache(videoId)
        streamUrlCache.invalidateMatching { it.videoId == videoId }
        playerResultCache.invalidateMatching { it.videoId == videoId }
        webMetadataCache.invalidate(videoId)
    }

    @JvmStatic
    fun clearStreamCache() {
        synchronized(prefetchLock) {
            prefetchJob?.cancel()
            prefetchJob = null
            prefetchedVideoId = null
        }
        NewPipeStreamExtractor.clearCache()
        streamUrlCache.clear()
        playerResultCache.clear()
        webMetadataCache.clear()
        watchTrackCache.clear()
        trackMetadata.clear()
        nativeRetryPolicy.clear()
    }

    private suspend fun <T : Any> requestWithDeadline(timeoutMs: Long, request: suspend () -> T): Result<T> =
        try {
            Result.success(withTimeoutOrNull(timeoutMs) { request() }
                ?: throw SocketTimeoutException("Request timed out"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }

    internal fun knownMusicArtist(videoId: String?): String? = videoId?.let { trackMetadata[it]?.musicArtist }

    private fun rememberItems(items: List<SearchItem>) {
        items.forEach { if (it is SearchItem.Song) trackMetadata.remember(it.song) }
    }

    private fun rememberSections(sections: List<HomeSection>) = sections.forEach { rememberItems(it.items) }

    // ========== Search ==========

    internal suspend fun executeSearchWithFallback(
        androidMusic: suspend () -> SearchResult?,
        innerTubeX: suspend () -> SearchResult?,
        webRemix: suspend () -> SearchResult,
        preferInnerTubeX: Boolean = false,
        onFallback: (String, Exception) -> Unit = { msg, err -> Log.w(TAG, "$msg: ${err.message}") }
    ): SearchResult {
        suspend fun tryStep(label: String, block: suspend () -> SearchResult?): SearchResult? = try {
            block()?.takeIf { it.items.isNotEmpty() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onFallback(label, error)
            null
        }

        val first = if (preferInnerTubeX) {
            tryStep("InnerTubeX search failed, falling back to ANDROID_MUSIC", innerTubeX)
                ?: tryStep("ANDROID_MUSIC search failed, falling back to WEB_REMIX", androidMusic)
        } else {
            tryStep("ANDROID_MUSIC search failed, falling back to InnerTubeX", androidMusic)
                ?: tryStep("InnerTubeX search failed, falling back to WEB_REMIX", innerTubeX)
        }
        return first ?: webRemix()
    }

    suspend fun search(query: String, filter: SearchFilter? = null): Result<SearchResult> = withContext(Dispatchers.IO) {
        requestWithDeadline(20_000L) {
            val parsed = executeSearchWithFallback(
                androidMusic = {
                    InnerTubeParser.parseSearchResponse(InnerTubeClient.searchAndroidMusic(query, filter?.value))
                },
                innerTubeX = {
                    val page = InnerTubeBase.withAnonymousFallbackOnAuthError {
                        innerTubeX.searchPage(query, InnerTubePageMapper.toItxSearchFilter(filter))
                    }
                    withContext(Dispatchers.Default) { InnerTubePageMapper.toSearchResult(page) }
                },
                webRemix = {
                    InnerTubeParser.parseSearchResponse(InnerTubeClient.search(query, filter?.value))
                }
            )
            parsed.also { rememberItems(it.items) }
        }
    }

    suspend fun searchContinuation(continuation: String): Result<SearchResult> = withContext(Dispatchers.IO) {
        requestWithDeadline(20_000L) {
            val isInnerTubeXToken = InnerTubePageMapper.hasCachedContinuation(continuation)
            val parsed = executeSearchWithFallback(
                androidMusic = {
                    InnerTubeParser.parseSearchResponse(InnerTubeClient.searchAndroidMusic("", continuation = continuation))
                },
                innerTubeX = {
                    val page = InnerTubeBase.withAnonymousFallbackOnAuthError {
                        innerTubeX.moreSearchResults(InnerTubePageMapper.resolveContinuation(continuation))
                    }
                    SearchResult(
                        items = page.items.map(InnerTubePageMapper::toSearchItem),
                        continuation = InnerTubePageMapper.rememberContinuation(page.continuation)
                    )
                },
                webRemix = {
                    InnerTubeParser.parseSearchResponse(InnerTubeClient.search("", continuation = continuation))
                },
                preferInnerTubeX = isInnerTubeXToken
            )
            parsed.also { rememberItems(it.items) }
        }
    }

    suspend fun searchSuggestions(query: String): Result<List<String>> = withContext(Dispatchers.IO) {
        requestWithDeadline(5_000L) {
            val response = InnerTubeClient.searchSuggestions(query)
            val suggestions = mutableListOf<String>()
            response.path("contents")?.asJsonArray?.forEach { section ->
                val renderer = section.asJsonObject.getAsJsonObject("searchSuggestionsSectionRenderer")
                renderer?.getAsJsonArray("contents")?.forEach { item ->
                    item.asJsonObject.getAsJsonObject("searchSuggestionRenderer")
                        ?.path("suggestion.runs")?.asJsonArray
                        ?.joinToString("") { it.asJsonObject.get("text")?.asString ?: "" }
                        ?.let(suggestions::add)
                }
            }
            suggestions
        }
    }

    // ========== Player & Streaming ==========

    suspend fun player(videoId: String?): Result<PlayerResult> = withContext(Dispatchers.IO) {
        requestWithDeadline(25_000L) {
            require(!videoId.isNullOrBlank()) { "Invalid videoId" }
            coroutineScope {
                val metadata = async { requestWithDeadline(20_000L) { selectedPlayerResult(videoId) }.getOrNull() }
                val tracking = async {
                    if (InnerTubeClient.cookie.isNullOrBlank() ||
                        NewPipeStreamExtractor.selectionKey(videoId).quality == StreamQuality.DATA_SAVER) {
                        null
                    } else {
                        try {
                            withTimeoutOrNull(3_000L) {
                                playbackMetadata(videoId).getOrNull()
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Log.d(TAG, "Playback tracking unavailable: ${error.message}")
                            null
                        }
                    }
                }
                val selected = metadata.await()
                val urls = tracking.await()
                val result = trackMetadata.resolve(videoId, selected) {
                    requestWithDeadline(3_000L) {
                        watchTrackCache.get(videoId) {
                            InnerTubeParser.parseQueueSongs(InnerTubeClient.next(videoId))
                                .firstOrNull { it.videoId == videoId }
                        } ?: throw IOException("Track missing from watch queue")
                    }.getOrNull()
                } ?: throw IOException("No player metadata found for $videoId")
                result.copy(
                    playbackUrl = urls?.playbackUrl ?: result.playbackUrl,
                    watchtimeUrl = urls?.watchtimeUrl ?: result.watchtimeUrl
                )
            }
        }
    }

    suspend fun getStreamUrl(videoId: String?): Result<String> = getResolvedStream(videoId).map { it.url }

    /** Resolves the same source as playback, without starting account playback tracking. */
    suspend fun getDownloadStream(videoId: String?): Result<StreamData> = requestWithDeadline(30_000L) {
        require(!videoId.isNullOrBlank()) { "Invalid videoId" }
        val key = NewPipeStreamExtractor.selectionKey(videoId)
        val innerTubeXStream = try {
            withTimeoutOrNull(12_000L) {
                InnerTubeXResolver.extractAudio(
                    videoId = videoId,
                    preferOpus = key.preferOpus,
                    isDataSaver = key.quality == StreamQuality.DATA_SAVER
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "InnerTubeX download extraction failed, falling back: ${error.message}")
            null
        }
        if (innerTubeXStream != null && innerTubeXStream.url.isNotBlank()) {
            return@requestWithDeadline StreamData(
                url = innerTubeXStream.url,
                mimeType = innerTubeXStream.mimeType.ifBlank { "audio/mp4" },
                bitrate = innerTubeXStream.kbps * 1000,
                contentLength = null,
                audioQuality = null,
                isProgressive = true
            )
        }
        val stream = selectedPlayerResult(videoId).streams.first()
        if (!stream.isProgressive) throw IOException("This stream cannot be saved as an offline audio file")
        stream
    }

    internal fun cachedDownloadStream(videoId: String): StreamData? =
        playerResultCache.peekForOfflineCopy(NewPipeStreamExtractor.selectionKey(videoId))
            ?.streams?.firstOrNull()?.takeIf { it.isProgressive }

    suspend fun getResolvedStream(videoId: String?): Result<ResolvedStream> {
        if (videoId.isNullOrBlank()) return Result.failure(IllegalArgumentException("Invalid videoId"))
        synchronized(prefetchLock) {
            if (prefetchedVideoId != videoId) {
                prefetchJob?.cancel()
                prefetchJob = null
                prefetchedVideoId = null
            }
        }
        return try {
            var selectedStream: ResolvedStream? = null
            while (selectedStream == null) {
                val key = NewPipeStreamExtractor.selectionKey(videoId)
                val stream = streamUrlCache.get(key) {
                    val innerTubeXStream = try {
                        withTimeoutOrNull(12_000L) {
                            InnerTubeXResolver.extractAudio(
                                videoId = videoId,
                                preferOpus = key.preferOpus,
                                isDataSaver = key.quality == StreamQuality.DATA_SAVER
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.w(TAG, "InnerTubeX audio extraction failed, falling back: ${error.message}")
                        null
                    }
                    if (innerTubeXStream != null) {
                        ResolvedStream(
                            url = innerTubeXStream.url,
                            bitrateBps = innerTubeXStream.kbps.takeIf { it > 0 }?.times(1000),
                            youtubeVideoId = videoId
                        )
                    } else {
                        val selected = selectedPlayerResult(key)
                        ResolvedStream.from(videoId, selected.streams.first()).withMetadataFrom(selected)
                    }
                } ?: throw IOException("No playable audio found")
                if (key == NewPipeStreamExtractor.selectionKey(videoId)) {
                    selectedStream = stream.withMetadataFrom(trackMetadata[videoId])
                }
            }
            Result.success(selectedStream)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun selectedPlayerResult(videoId: String): PlayerResult {
        while (true) {
            val key = NewPipeStreamExtractor.selectionKey(videoId)
            val player = selectedPlayerResult(key)
            // A quality change while waiting must apply to this selection too.
            if (key == NewPipeStreamExtractor.selectionKey(videoId)) return player
        }
    }

    private suspend fun selectedPlayerResult(key: StreamSelectionKey): PlayerResult {
        val videoId = key.videoId
        return playerResultCache.get(key) {
            withTimeoutOrNull(30_000L) {
                PlayerStreamSelection.nativeFirst(
                    videoId = videoId,
                    quality = key.quality,
                    native = {
                        // A slow or blocked native endpoint must release its call and extraction slot.
                        if (!nativeRetryPolicy.shouldTryNative(videoId)) null else NewPipeStreamExtractor.networkSlots.withPermit {
                            val response = InnerTubeClient.player(videoId, onMetadata = trackMetadata::remember)
                            InnerTubeParser.parseSelectedPlayerResponse(response, key.quality, key.preferOpus)
                        }
                    },
                    newPipe = { NewPipeStreamExtractor.getPlayerResult(key)?.also(trackMetadata::remember) }
                ) ?: throw IOException("No playable audio found")
            } ?: throw SocketTimeoutException("Stream resolution timed out")
        }?.withMetadataFrom(trackMetadata[videoId]) ?: throw IOException("No playable audio found")
    }

    internal suspend fun playbackMetadata(videoId: String): Result<PlayerWebMetadata> =
        requestWithDeadline(5_000L) {
            val metadata = webMetadataCache.get(videoId) ?: throw IOException("Player metadata unavailable")
            if (metadata.track != null) {
                if (metadata.track.videoId != videoId) throw IOException("Player returned another video")
                trackMetadata.remember(metadata.track)
            }
            metadata
        }

    /** Shares the same WEB_REMIX response as tracking and resume. */
    suspend fun getLoudnessDb(videoId: String): Result<Float> = withContext(Dispatchers.IO) {
        playbackMetadata(videoId).mapCatching { metadata ->
            metadata.loudnessDb ?: throw IOException("Loudness DB not found in player response")
        }
    }

    // ========== Home Feed ==========

    /**
     * Get the YouTube Music home page with personalized recommendations.
     */
    suspend fun home(): Result<HomePage> = withContext(Dispatchers.IO) {
        runCatching {
            val context = InnerTubeBase.getAppContext()
            val region = YtmRegionManager.getRegionCode(context)
            val cached = context?.let { HomeFeedDiskCache.load(it, region) }
            val result = runCatching {
                kotlinx.coroutines.withTimeout(15_000L) {
                    val page = InnerTubeBase.withAnonymousFallbackOnAuthError { innerTubeX.browsePage("FEmusic_home") }
                    withContext(Dispatchers.Default) { InnerTubePageMapper.toHomePage(page) }
                }
            }.getOrNull()
            if (result != null) {
                rememberSections(result.sections)
                context?.let { HomeFeedDiskCache.save(it, region, result.sections, result.moods) }
                result
            } else if (cached != null) {
                HomePage(cached.sections, moods = cached.moods).also { rememberSections(it.sections) }
            } else {
                val response = InnerTubeClient.browse(browseId = "FEmusic_home")
                InnerTubeParser.parseHomePage(response).also { rememberSections(it.sections) }
            }
        }
    }

    /**
     * Load more home page sections.
     */
    suspend fun homeContinuation(continuation: String): Result<HomePage> = withContext(Dispatchers.IO) {
        runCatching {
            kotlinx.coroutines.withTimeout(15_000L) {
                val page = InnerTubeBase.withAnonymousFallbackOnAuthError {
                    innerTubeX.moreSections(InnerTubePageMapper.resolveContinuation(continuation))
                }
                withContext(Dispatchers.Default) { InnerTubePageMapper.toHomePage(page) }
                    .also { rememberSections(it.sections) }
            }
        }
    }

    /**
     * Get the Explore/Charts page.
     */
    suspend fun explore(): Result<HomePage> = withContext(Dispatchers.IO) {
        runCatching {
            kotlinx.coroutines.withTimeout(15_000L) {
                val page = InnerTubeBase.withAnonymousFallbackOnAuthError {
                    runCatching { innerTubeX.browsePage("FEmusic_explore") }.getOrElse { innerTubeX.charts() }
                }
                withContext(Dispatchers.Default) { InnerTubePageMapper.toHomePage(page) }
                    .also { rememberSections(it.sections) }
            }
        }
    }

    // ========== Albums ==========

    /**
     * Get an album's details and songs.
     */
    suspend fun album(browseId: String): Result<AlbumPage> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.browse(browseId = browseId)
            InnerTubeParser.parseAlbumPage(response, browseId)?.also { it.songs.forEach(trackMetadata::remember) }
                ?: throw Exception("Failed to parse album $browseId")
        }
    }

    // ========== Artists ==========

    /**
     * Get an artist's page with songs, albums, etc.
     */
    suspend fun artist(browseId: String): Result<ArtistPage> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.browse(browseId = browseId)

            InnerTubeParser.parseArtistPage(response, browseId).also { rememberSections(it.sections) }
        }
    }

    // ========== Playlists ==========

    /**
     * Get a playlist's details and songs.
     */
    suspend fun playlist(playlistId: String): Result<PlaylistPage> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.browse(browseId = "VL${playlistId.removePrefix("VL")}")

            val header = response.path(
                "contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicResponsiveHeaderRenderer"
            )?.asJsonObject
                ?: response.path(
                    "contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicEditablePlaylistDetailHeaderRenderer.header.musicResponsiveHeaderRenderer"
                )?.asJsonObject
                ?: response.path(
                    "contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicResponsiveHeaderRenderer"
                )?.asJsonObject
                ?: response.path(
                    "contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicEditablePlaylistDetailHeaderRenderer.header.musicResponsiveHeaderRenderer"
                )?.asJsonObject

            val title = header?.path("title.runs.0.text")?.asString ?: "Playlist"
            val authorRun = header?.path("straplineTextOne.runs.0")?.asJsonObject
            val author = authorRun?.let {
                OnlineArtistRef(
                    name = it.get("text")?.asString ?: "",
                    id = it.path("navigationEndpoint.browseEndpoint.browseId")?.asString
                )
            }
            val thumbnail = InnerTubeParser.getHighResThumbnailUrl(
                header?.path("thumbnail.musicThumbnailRenderer.thumbnail.thumbnails")
                    ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
            )
            val songCount = header?.path("secondSubtitle.runs.0.text")?.asString

            val sections = response.path("contents.twoColumnBrowseResultsRenderer.secondaryContents.sectionListRenderer.contents")?.asJsonArray
                ?: response.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents")?.asJsonArray
            val shelf = sections?.firstNotNullOfOrNull { it.path("musicPlaylistShelfRenderer") }
                ?: sections?.firstNotNullOfOrNull { it.path("musicShelfRenderer") }
            val songContents = shelf.path("contents")?.asJsonArray
            val songs = songContents?.mapNotNull { row ->
                row.takeIf { it.isJsonObject }?.let { (InnerTubeParser.parseSearchItem(it.asJsonObject) as? SearchItem.Song)?.song }
            }.orEmpty()
            songs.forEach(trackMetadata::remember)
            val currentContinuation = continuationToken(shelf, songContents)
                ?: InnerTubeParser.extractContinuationItemsAndNextToken(response).second
            PlaylistPage(
                playlist = OnlinePlaylist(
                    playlistId = playlistId,
                    title = title,
                    author = author,
                    songCount = songCount ?: "${songs.size} songs",
                    thumbnailUrl = thumbnail
                ),
                songs = songs,
                continuation = currentContinuation,
                editable = listOf("twoColumnBrowseResultsRenderer", "singleColumnBrowseResultsRenderer").any {
                    response.path("contents.$it.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicEditablePlaylistDetailHeaderRenderer") != null
                }
            )
        }
    }

    // ========== Lyrics ==========

    /**
     * Fetch lyrics for a song by first getting the lyrics browseId from the next endpoint,
     * then fetching the actual lyrics via browse.
     */
    suspend fun lyrics(videoId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val nextResponse = InnerTubeClient.next(videoId)
            val tabs = nextResponse.path("contents.singleColumnMusicWatchNextResultsRenderer.tabbedRenderer.watchNextTabbedResultsRenderer.tabs")?.asJsonArray

            // Lyrics tab is typically the second tab (index 1)
            var lyricsBrowseId: String? = null
            tabs?.forEach { tab ->
                val tabRenderer = tab.asJsonObject?.getAsJsonObject("tabRenderer")
                val endpoint = tabRenderer?.path("endpoint.browseEndpoint")?.asJsonObject
                val browseId = endpoint?.get("browseId")?.asString
                if (browseId != null && browseId.startsWith("MPLYt")) {
                    lyricsBrowseId = browseId
                }
            }

            if (lyricsBrowseId == null) throw IllegalStateException("No lyrics available for $videoId")

            val lyricsResponse = InnerTubeClient.browse(lyricsBrowseId)
            InnerTubeParser.parseLyrics(lyricsResponse)
        }
    }

    // ========== Start Radio ==========

    /**
     * Start a radio (mix) based on a song, returning the full auto-generated playlist.
     */
    suspend fun startRadio(videoId: String): Result<List<OnlineSong>> = startRadio(videoId, "RDAMVM$videoId")

    internal suspend fun startRadio(videoId: String?, playlistId: String): Result<List<OnlineSong>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.next(videoId, playlistId = playlistId)
            InnerTubeParser.parseQueueSongs(response).also { it.forEach(trackMetadata::remember) }
        }
    }

    // ========== Account Channels ==========

    suspend fun accountsList(): Result<List<YouTubeChannelAccount>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = innerTubeX.accountsList(YouTubeClient.WEB_REMIX)
            val list = response.body<AccountsListResponse>().extractAccounts()
                .map(InnerTubePageMapper::toChannelAccount)
            if (list.isEmpty()) {
                val profile = accountProfile().getOrNull()
                if (profile != null) {
                    listOf(
                        YouTubeChannelAccount(
                            name = profile.name,
                            handle = profile.handle,
                            email = profile.email,
                            avatarUrl = profile.avatarUrl,
                            pageId = InnerTubeBase.innerTube.sessionSnapshot().delegatedSessionId,
                            isSelected = true,
                        )
                    )
                } else {
                    emptyList()
                }
            } else {
                list
            }
        }
    }

    // ========== Playlist Management ==========

    /**
     * Create a new playlist on the user's YouTube Music account.
     */
    suspend fun createPlaylist(
        title: String,
        description: String = "",
        privacyStatus: String = "PRIVATE",
        videoIds: List<String> = emptyList()
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.createPlaylist(title, description, privacyStatus, videoIds)
            response.get("playlistId")?.asString ?: throw IllegalStateException("Failed to create playlist")
        }
    }

    /**
     * Delete a playlist from the user's YouTube Music library.
     */
    suspend fun deletePlaylist(playlistId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.deletePlaylist(playlistId)
            !response.has("error") && (response.has("command") || response.has("responseContext"))
        }
    }

    /**
     * Add songs to an existing YouTube Music playlist.
     */
    suspend fun addToPlaylist(playlistId: String, videoIds: List<String>): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.addToPlaylist(playlistId, videoIds)
            playlistEditSucceeded(response)
        }
    }

    internal fun playlistEditSucceeded(response: JsonObject): Boolean =
        !response.has("error") && (response.get("status")?.asString?.let { it == "STATUS_SUCCEEDED" }
            ?: response.has("playlistEditResults"))

    suspend fun playlistContinuation(token: String): Pair<List<OnlineSong>, String?> {
        val response = InnerTubeClient.browse(continuation = token)
        if (response.has("error") || response.entrySet().isEmpty()) throw IOException("Unable to load playlist page")
        val (items, next) = InnerTubeParser.extractContinuationItemsAndNextToken(response)
        val shelf = response.path("continuationContents.musicPlaylistShelfContinuation")
            ?: response.path("continuationContents.musicShelfContinuation")
        val rows = items ?: shelf.path("contents")?.asJsonArray
        val songs = rows?.mapNotNull { element ->
            val row = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            (InnerTubeParser.parseSearchItem(row) as? SearchItem.Song)?.song
        }.orEmpty()
        songs.forEach(trackMetadata::remember)
        return songs to (next ?: rows?.lastOrNull().path("continuationItemRenderer.continuationEndpoint.continuationCommand.token")?.asString
            ?: shelf.path("continuations.0.nextContinuationData.continuation")?.asString)
    }

    internal suspend fun allPlaylistSongs(page: PlaylistPage): List<OnlineSong> =
        loadPlaylistPages(page, ::playlistContinuation).songs

    // ========== Subscriptions ==========

    suspend fun subscribeArtist(channelId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.subscribe(channelId)
            if (response.has("error")) {
                val errorMsg = response.getAsJsonObject("error")?.get("message")?.asString ?: "Subscription failed"
                throw Exception(errorMsg)
            }
            if (response.entrySet().isEmpty()) {
                throw Exception("Empty response from subscribe API")
            }
            true
        }
    }

    /**
     * Unsubscribe from an artist on YouTube Music.
     */
    suspend fun unsubscribeArtist(channelId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.unsubscribe(channelId)
            if (response.has("error")) {
                val errorMsg = response.getAsJsonObject("error")?.get("message")?.asString ?: "Unsubscription failed"
                throw Exception(errorMsg)
            }
            if (response.entrySet().isEmpty()) {
                throw Exception("Empty response from unsubscribe API")
            }
            true
        }
    }

    // ========== Related / Next ==========

    /**
     * Get related songs for a given video.
     */
    suspend fun relatedSongs(videoId: String): Result<List<OnlineSong>> =
        runCatching { radioPage(videoId, null).songs }

    internal suspend fun radioPage(videoId: String, continuation: String?) = withContext(Dispatchers.IO) {
        val isInitial = continuation == null
        val response = InnerTubeClient.next(
            videoId = videoId.takeIf { isInitial },
            playlistId = if (isInitial) "RDAMVM$videoId" else null,
            continuation = continuation
        )
        val page = InnerTubeParser.parseRadioPage(response)
        val completed = if (isInitial && !page.automixPlaylistId.isNullOrBlank()) {
            try {
                val automixResponse = InnerTubeClient.next(
                    videoId = null,
                    playlistId = page.automixPlaylistId,
                    params = page.automixParams
                )
                val automixPage = InnerTubeParser.parseRadioPage(automixResponse)
                val mergedSongs = (page.songs + automixPage.songs).distinctBy { it.videoId }
                page.copy(
                    songs = mergedSongs,
                    continuation = automixPage.continuation ?: page.continuation,
                    automixPlaylistId = null,
                    automixParams = null
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Could not append the automix preview playlist", error)
                page
            }
        } else page
        completed.songs.forEach(trackMetadata::remember)
        completed
    }

    // ========== Library & Account ==========

    /**
     * Browse a specific section using browseId and params.
     * Often returns a list of items similar to a playlist or artist page.
     * For simplicity, we can parse it as a PlaylistPage if it contains items.
     */
    suspend fun section(browseId: String, params: String?): Result<HomeSection> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.browse(browseId = browseId, params = params)
            // A section often has the same structure as a playlist (a list of items)
            InnerTubeParser.parseSectionPage(response)?.also { rememberItems(it.items) } ?: throw Exception("Failed to parse section")
        }
    }

    /**
     * Fetch the current user's profile details (name, avatar)
     */
    suspend fun accountProfile(): Result<UserProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.accountMenu()
            InnerTubeParser.parseAccountProfile(response)
                ?: throw Exception("Failed to parse user profile")
        }
    }

    /**
     * Fetch user's library playlists
     */
    suspend fun libraryPlaylists(): Result<List<OnlinePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.browse(browseId = "FEmusic_liked_playlists")
            val list = InnerTubeParser.parseLibraryPlaylists(response).toMutableList()
            var continuation = InnerTubeParser.extractLibraryContinuation(response)
            var iterations = 0
            while (continuation != null && iterations < 25) {
                iterations++
                try {
                    val nextResponse = InnerTubeClient.browse(continuation = continuation)
                    val (items, nextToken) = InnerTubeParser.extractContinuationItemsAndNextToken(nextResponse)
                    if (items != null && items.size() > 0) {
                        list.addAll(InnerTubeParser.parseLibraryPlaylistsList(items))
                    }
                    continuation = nextToken
                } catch (e: Exception) {
                    Log.e("YouTubeMusic", "Error fetching playlist continuation", e)
                    break
                }
            }
            list
        }
    }

    /**
     * Fetch user's library artists (followed/subscribed artists)
     */
    suspend fun libraryArtists(): Result<List<OnlineArtist>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.browse(browseId = "FEmusic_library_corpus_artists")
            val list = InnerTubeParser.parseLibraryArtists(response).toMutableList()
            var continuation = InnerTubeParser.extractLibraryContinuation(response)
            var iterations = 0
            while (continuation != null && iterations < 25) {
                iterations++
                try {
                    val nextResponse = InnerTubeClient.browse(continuation = continuation)
                    val (items, nextToken) = InnerTubeParser.extractContinuationItemsAndNextToken(nextResponse)
                    if (items != null && items.size() > 0) {
                        list.addAll(InnerTubeParser.parseLibraryArtistsList(items))
                    }
                    continuation = nextToken
                } catch (e: Exception) {
                    Log.e("YouTubeMusic", "Error fetching artist continuation", e)
                    break
                }
            }
            list
        }
    }

    suspend fun libraryAlbums(): Result<List<OnlineAlbum>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.browse(browseId = "FEmusic_library_corpus_albums")
            val list = InnerTubeParser.parseLibraryAlbums(response).toMutableList()
            var continuation = InnerTubeParser.extractLibraryContinuation(response)
            var iterations = 0
            while (continuation != null && iterations < 25) {
                iterations++
                try {
                    val nextResponse = InnerTubeClient.browse(continuation = continuation)
                    val (items, nextToken) = InnerTubeParser.extractContinuationItemsAndNextToken(nextResponse)
                    if (items != null && items.size() > 0) {
                        list.addAll(InnerTubeParser.parseLibraryAlbumsList(items))
                    }
                    continuation = nextToken
                } catch (e: Exception) {
                    Log.e("YouTubeMusic", "Error fetching album continuation", e)
                    break
                }
            }
            list
        }
    }

    /**
     * Fetch user's library podcasts (subscribed podcasts)
     */
    suspend fun libraryPodcasts(): Result<List<OnlinePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.browse(browseId = "FEmusic_library_corpus_podcasts")
            val list = InnerTubeParser.parseLibraryPlaylists(response).toMutableList()
            var continuation = InnerTubeParser.extractLibraryContinuation(response)
            var iterations = 0
            while (continuation != null && iterations < 25) {
                iterations++
                try {
                    val nextResponse = InnerTubeClient.browse(continuation = continuation)
                    val (items, nextToken) = InnerTubeParser.extractContinuationItemsAndNextToken(nextResponse)
                    if (items != null && items.size() > 0) {
                        list.addAll(InnerTubeParser.parseLibraryPlaylistsList(items))
                    }
                    continuation = nextToken
                } catch (e: Exception) {
                    Log.e("YouTubeMusic", "Error fetching podcast continuation", e)
                    break
                }
            }
            list
        }
    }

    /**
     * Prefetch a stream in background to speed up playback switches
     */
    fun prefetchStream(videoId: String?) {
        if (videoId.isNullOrEmpty()) return
        com.lumen.audio.data.innertube.NewPipeStreamExtractor.prefetchBatch(
            listOf(videoId), 
            com.lumen.audio.data.innertube.NewPipeStreamExtractor.PrefetchPriority.LOW
        )
    }

    /**
     * High level convenience to kick off pre-caching for upcoming track
     */
    fun preCacheNextSong(song: com.lumen.audio.model.SongItem) {
        prefetchStream(song.videoId)
    }

    // ========== Auth / Account ==========

    /**
     * Fetch the authenticated user's YouTube Music listening history.
     */
    suspend fun history(): Result<List<OnlineSong>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = InnerTubeClient.browse("FEmusic_history")
            InnerTubeParser.parseHistory(response).also { it.forEach(trackMetadata::remember) }
        }
    }

    /**
     * Set authentication cookie for logged-in features.
     */
    fun setCookie(cookie: String?) {
        InnerTubeClient.cookie = cookie
    }

    // ========== Utility ==========

    enum class LikeStatus {
        LIKE, DISLIKE, INDIFFERENT
    }

    /**
     * Update the like status of a song on YouTube Music.
     */
    suspend fun updateLikeStatus(videoId: String, status: LikeStatus): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val response = when (status) {
                LikeStatus.LIKE -> InnerTubeClient.like(videoId)
                LikeStatus.DISLIKE -> InnerTubeClient.dislike(videoId)
                LikeStatus.INDIFFERENT -> InnerTubeClient.removeLike(videoId)
            }
            response.has("actions") || response.has("responseContext")
        }
    }

    /**
     * Fetch the user's authentic last watched position for a track to sync cross-device resumes.
     */
    suspend fun getPlaybackPosition(videoId: String): Result<Long> = withContext(Dispatchers.IO) {
        if (InnerTubeClient.cookie.isNullOrBlank()) return@withContext Result.success(0L)
        playbackMetadata(videoId).map { it.startSeconds.coerceAtLeast(0) * 1000L }
    }
}
