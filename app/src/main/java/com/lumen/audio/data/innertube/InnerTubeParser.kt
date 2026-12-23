package com.lumen.audio.data.innertube

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.lumen.audio.model.ArtistCredit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Parses InnerTube API JSON responses into our clean data models.
 * Handles the deeply nested, inconsistent response structures from YouTube Music.
 */
object InnerTubeParser {

    private const val TAG = "InnerTubeParser"

    // ========== Search & Explore ==========

    fun parseSectionPage(response: JsonObject): HomeSection? {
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

        val title = header?.path("title.runs.0.text")?.asString ?: "Section"
        
        // Parse items
        var itemContents = response.path(
            "contents.twoColumnBrowseResultsRenderer.secondaryContents.sectionListRenderer.contents.0.musicPlaylistShelfRenderer.contents"
        )?.asJsonArray
        if (itemContents == null) {
            itemContents = response.path(
                "contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicPlaylistShelfRenderer.contents"
            )?.asJsonArray
        }
        if (itemContents == null) {
            itemContents = response.path(
                "contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicShelfRenderer.contents"
            )?.asJsonArray
        }
        if (itemContents == null) {
            itemContents = response.path(
                "contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicShelfRenderer.contents"
            )?.asJsonArray
        }
        if (itemContents == null) {
            itemContents = response.path(
                "contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.gridRenderer.items"
            )?.asJsonArray
        }
        if (itemContents == null) {
            itemContents = response.path(
                "contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.gridRenderer.items"
            )?.asJsonArray
        }

        val items = itemContents?.mapNotNull(::parseFeedItem).orEmpty()
            .ifEmpty { parseHomePage(response).sections.flatMap { it.items } }

        if (items.isEmpty() && header == null) return null

        return HomeSection(
            title = title,
            items = items
        )
    }

    fun parseSearchResponse(json: JsonObject): SearchResult {
        val items = mutableListOf<SearchItem>()
        val deferredRelated = mutableListOf<SearchItem>()
        val videoResultIds = mutableSetOf<String>()
        var continuation: String? = null

        fun parseListEntry(itemObj: JsonObject, target: MutableList<SearchItem>) {
            if (itemObj.has("elementRenderer")) {
                parseAndroidMusicSearchElement(itemObj, target, deferredRelated, videoResultIds)
                return
            }
            itemObj.getAsJsonObject("musicTwoColumnItemRenderer")?.let { twoCol ->
                parseTwoColumnSearchItem(twoCol, videoResultIds)?.let(target::add)
                return
            }
            var parsed = parseSearchItem(itemObj, videoResultIds)
            if (parsed == null) {
                itemObj.getAsJsonObject("musicTwoRowItemRenderer")?.let { twoRow ->
                    parsed = parseTwoRowItem(twoRow)
                }
            }
            parsed?.let(target::add)
        }

        try {
            // Initial search response
            val tabs = json.path("contents.tabbedSearchResultsRenderer.tabs")?.asJsonArray
            val tab = tabs?.firstOrNull()?.asJsonObject
            val sectionList = tab?.path("tabRenderer.content.sectionListRenderer")?.asJsonObject
                ?: json.path("contents.sectionListRenderer")?.asJsonObject
            val contents = sectionList?.getAsJsonArray("contents")

            contents?.forEach { section ->
                val obj = section.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val cardShelf = obj.getAsJsonObject("musicCardShelfRenderer")
                if (cardShelf != null) {
                    val top = parseTopResult(cardShelf, videoResultIds)
                    top?.let(items::add)
                    val cardContents = cardShelf.getAsJsonArray("contents")
                    val hasMoreFromYoutube = cardContents?.any {
                        it.isJsonObject && it.asJsonObject.has("messageRenderer")
                    } == true || top is SearchItem.Song
                    val target = if (hasMoreFromYoutube) deferredRelated else items
                    cardContents?.forEach { child ->
                        child.takeIf { it.isJsonObject }?.asJsonObject?.let { parseListEntry(it, target) }
                    }
                    if (continuation == null) {
                        continuation = cardShelf.path("continuations.0.nextContinuationData.continuation")?.asString
                    }
                    return@forEach
                }

                val shelf = obj.getAsJsonObject("musicShelfRenderer")
                    ?: obj.getAsJsonObject("itemSectionRenderer")
                    ?: obj.getAsJsonObject("gridRenderer")

                if (shelf != null) {
                    val shelfContents = shelf.getAsJsonArray("contents") ?: shelf.getAsJsonArray("items")
                    shelfContents?.forEach { item ->
                        item.takeIf { it.isJsonObject }?.asJsonObject?.let { parseListEntry(it, items) }
                    }
                    if (continuation == null) {
                        continuation = shelf.path("continuations.0.nextContinuationData.continuation")?.asString
                    }
                }
            }

            if (continuation == null) {
                continuation = sectionList?.path("continuations.0.nextContinuationData.continuation")?.asString
            }

            // Continuation response
            if (items.isEmpty() && deferredRelated.isEmpty()) {
                val contRoot = json.path("continuationContents.musicShelfContinuation")?.asJsonObject
                    ?: json.path("continuationContents.itemSectionContinuation")?.asJsonObject
                    ?: json.path("continuationContents.sectionListContinuation")?.asJsonObject
                contRoot?.getAsJsonArray("contents")?.forEach { item ->
                    item.takeIf { it.isJsonObject }?.asJsonObject?.let { parseListEntry(it, items) }
                }
                if (continuation == null) {
                    continuation = contRoot?.path("continuations.0.nextContinuationData.continuation")?.asString
                }
            }

            promoteOfficialTopSong(items, videoResultIds)
            items.addAll(deferredRelated)
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing search response", e)
        }

        return SearchResult(items, continuation)
    }

    private val videoTitleSuffix = Regex(
        """\s*[\(\[]\s*(?:official\s+)?(?:music\s+|lyric\s+|audio\s+)?video\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )

    private fun normalizeTrackTitleForMatch(title: String): String =
        title.replace(videoTitleSuffix, "")
            .lowercase(java.util.Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun artistsOverlap(first: String, second: String): Boolean {
        if (first.isBlank() || second.isBlank()) return true
        val a = first.lowercase(java.util.Locale.ROOT)
        val b = second.lowercase(java.util.Locale.ROOT)
        if (a == b || a.contains(b) || b.contains(a)) return true
        val tokensA = a.split(',', '&', '•').map(String::trim).filter(String::isNotEmpty).toSet()
        val tokensB = b.split(',', '&', '•').map(String::trim).filter(String::isNotEmpty).toSet()
        return tokensA.any { it in tokensB }
    }

    /**
     * When YouTube Music puts a Music Video as the top result card while the official studio audio track
     * appears immediately below it, promote the studio Song so playback uses clean audio & album art.
     */
    private fun promoteOfficialTopSong(items: MutableList<SearchItem>, videoResultIds: Set<String>) {
        val top = items.firstOrNull() as? SearchItem.Song ?: return
        if (!top.topResult || top.song.videoId !in videoResultIds) return
        val topNormTitle = normalizeTrackTitleForMatch(top.song.title)
        if (topNormTitle.isBlank()) return
        val matchIndex = items.indices.drop(1).take(5).firstOrNull { index ->
            val candidate = items[index] as? SearchItem.Song ?: return@firstOrNull false
            candidate.song.videoId !in videoResultIds &&
                normalizeTrackTitleForMatch(candidate.song.title) == topNormTitle &&
                artistsOverlap(top.song.artist, candidate.song.artist)
        } ?: return
        val studioSong = items.removeAt(matchIndex) as SearchItem.Song
        items[0] = top.copy(topResult = false)
        items.add(0, studioSong.copy(topResult = true))
    }

    private fun isVideoSubtitle(subtitle: String?): Boolean {
        val head = subtitle?.split('•', '·')?.firstOrNull()?.trim()?.lowercase(java.util.Locale.ROOT)
        return head == "video" || head == "music video"
    }

    private fun isNonMusicSubtitle(subtitle: String?): Boolean {
        val head = subtitle?.split('•', '·')?.firstOrNull()?.trim()?.lowercase(java.util.Locale.ROOT)
        return head == "episode" || head == "podcast" || head == "profile"
    }

    private fun isNonMusicPageType(pageType: String?): Boolean =
        pageType == "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE" ||
            pageType == "MUSIC_PAGE_TYPE_PODCAST_SHOW" ||
            pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL"

    private fun extractMenuBrowseId(menuItems: JsonArray?, targetPageType: String): String? {
        if (menuItems == null) return null
        for (entry in menuItems) {
            val endpoint = entry.path("menuNavigationItemRenderer.navigationEndpoint.browseEndpoint") ?: continue
            val pageType = endpoint.path("browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType")?.asString
            if (pageType == targetPageType) {
                return endpoint.path("browseId")?.asString
            }
        }
        return null
    }

    private fun parseAndroidMusicThumbnail(data: JsonObject): String? {
        val url = data.path("thumbnail.image.sources")?.asJsonArray
            ?.lastOrNull()?.asJsonObject?.get("url")?.asString
        return getHighResThumbnailUrl(url)
    }

    private fun parseAndroidMusicSearchElement(
        itemObj: JsonObject,
        items: MutableList<SearchItem>,
        deferredRelated: MutableList<SearchItem>,
        videoResultIds: MutableSet<String>
    ) {
        val model = itemObj.path("elementRenderer.newElement.type.componentType.model")
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return

        model.getAsJsonObject("musicTopResultCardShelfModel")?.getAsJsonObject("shelfData")?.let { shelfData ->
            val cardItems = shelfData.getAsJsonArray("cardItems") ?: return
            val hasUndercard = shelfData.has("undercardHeader")
            var topItem: SearchItem? = null
            cardItems.forEachIndexed { index, element ->
                val cardObj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEachIndexed
                if (index == 0) {
                    val headerData = cardObj.getAsJsonObject("headerData") ?: return@forEachIndexed
                    topItem = parseAndroidMusicListItem(headerData, topResult = true, videoResultIds = videoResultIds)
                    topItem?.let(items::add)
                } else {
                    val listData = cardObj.getAsJsonObject("listItemData") ?: return@forEachIndexed
                    val fallbackArtist = (topItem as? SearchItem.Artist)?.artist?.let {
                        OnlineArtistRef(it.title, it.browseId)
                    }
                    val parsed = parseAndroidMusicListItem(
                        listData,
                        topResult = false,
                        fallbackArtist = fallbackArtist,
                        videoResultIds = videoResultIds
                    ) ?: return@forEachIndexed
                    if (hasUndercard) deferredRelated.add(parsed) else items.add(parsed)
                }
            }
            return
        }

        model.getAsJsonObject("musicListItemWrapperModel")?.getAsJsonObject("musicListItemData")?.let { data ->
            parseAndroidMusicListItem(data, topResult = false, videoResultIds = videoResultIds)?.let(items::add)
            return
        }

        model.getAsJsonObject("musicListItemShelfModel")?.path("data.items")?.asJsonArray?.let { shelfItems ->
            val canPromoteFirst = items.isEmpty()
            shelfItems.forEachIndexed { index, element ->
                val entry = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEachIndexed
                parseAndroidMusicListItem(
                    entry,
                    topResult = canPromoteFirst && index == 0,
                    videoResultIds = videoResultIds
                )?.let(items::add)
            }
        }
    }

    private fun parseAndroidMusicListItem(
        data: JsonObject,
        topResult: Boolean,
        fallbackArtist: OnlineArtistRef? = null,
        videoResultIds: MutableSet<String> = mutableSetOf()
    ): SearchItem? {
        val title = data.path("title").textValue() ?: return null
        val subtitle = data.path("subtitle").textValue().orEmpty()
        if (isNonMusicSubtitle(subtitle)) return null

        val subtitleParts = subtitle.split('•', '·').map(String::trim).filter(String::isNotEmpty)
        val command = data.path("onTap.innertubeCommand") ?: data.path("onTap")
        val watchEndpoint = command.path("watchEndpoint")?.takeIf { it.isJsonObject }?.asJsonObject
        val browseEndpoint = command.path("browseEndpoint")?.takeIf { it.isJsonObject }?.asJsonObject
        val thumb = parseAndroidMusicThumbnail(data) ?: parseThumbnail(data)
        val menuItems = data.path("menuCommand.innertubeCommand.menuEndpoint.menu.menuRenderer.items")?.asJsonArray
            ?: data.path("menu.menuRenderer.items")?.asJsonArray

        if (watchEndpoint != null) {
            val videoId = watchEndpoint.get("videoId")?.asString ?: return null
            val videoType = watchEndpoint
                .path("watchEndpointMusicSupportedConfigs.watchEndpointMusicConfig.musicVideoType")
                ?.asString
            val isVideo = isVideoSubtitle(subtitle) ||
                videoType == "MUSIC_VIDEO_TYPE_OMV" ||
                videoType == "MUSIC_VIDEO_TYPE_UGC"
            if (isVideo) videoResultIds.add(videoId)
            val artists = MusicByline.from(data, track = true).ifEmpty { listOfNotNull(fallbackArtist) }
            val artistId = artists.firstOrNull()?.id
                ?: extractMenuBrowseId(menuItems, "MUSIC_PAGE_TYPE_ARTIST")
                ?: fallbackArtist?.id
            val albumId = extractMenuBrowseId(menuItems, "MUSIC_PAGE_TYPE_ALBUM")
            val durationText = subtitleParts.firstOrNull { parseDuration(it) > 0 }
            return SearchItem.Song(
                OnlineSong(
                    videoId = videoId,
                    title = title,
                    artist = artists.creditText(),
                    albumId = albumId,
                    artistId = artistId,
                    duration = durationText,
                    durationMs = parseDuration(durationText),
                    thumbnailUrl = thumb,
                    isExplicit = hasExplicitBadge(data),
                    isVideo = isVideo,
                    musicVideoType = videoType
                ),
                topResult = topResult
            )
        }

        if (browseEndpoint != null) {
            val browseId = browseEndpoint.get("browseId")?.asString ?: return null
            val pageType = browseEndpoint.path("browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType")?.asString
            if (isNonMusicPageType(pageType)) return null

            return when {
                pageType == "MUSIC_PAGE_TYPE_ARTIST" || (pageType == null && browseId.startsWith("UC")) -> {
                    val subscriberCount = subtitleParts.firstOrNull { !it.equals("artist", true) }
                    SearchItem.Artist(
                        OnlineArtist(browseId, title, thumb, subscriberCount = subscriberCount),
                        topResult = topResult
                    )
                }
                pageType == "MUSIC_PAGE_TYPE_ALBUM" || browseId.startsWith("MPRE") -> {
                    val artists = MusicByline.from(data).ifEmpty { listOfNotNull(fallbackArtist) }
                    val year = subtitleParts.lastOrNull()?.toIntOrNull()
                    SearchItem.Album(
                        OnlineAlbum(browseId, title = title, artists = artists, year = year, thumbnailUrl = thumb),
                        topResult = topResult
                    )
                }
                pageType == "MUSIC_PAGE_TYPE_PLAYLIST" || browseId.startsWith("VL") || browseId.startsWith("PL") -> {
                    val author = subtitleParts.firstOrNull {
                        !it.equals("playlist", true) && !it.contains("views", true) && !it.contains("songs", true)
                    }?.let { OnlineArtistRef(it) }
                    val songCount = subtitleParts.firstOrNull { it.contains("song", true) || it.contains("track", true) }
                        ?: subtitleParts.lastOrNull()?.takeIf { it != author?.name }
                    SearchItem.Playlist(
                        OnlinePlaylist(browseId.removePrefix("VL"), title, author = author, songCount = songCount, thumbnailUrl = thumb),
                        topResult = topResult
                    )
                }
                else -> null
            }
        }
        return null
    }

    private fun parseTwoColumnSearchItem(
        renderer: JsonObject,
        videoResultIds: MutableSet<String> = mutableSetOf()
    ): SearchItem? {
        val title = renderer.path("title").textValue() ?: return null
        val subtitle = renderer.path("subtitle").textValue().orEmpty()
        if (isNonMusicSubtitle(subtitle)) return null

        val subtitleParts = subtitle.split('•', '·').map(String::trim).filter(String::isNotEmpty)
        val nav = renderer.path("navigationEndpoint")
        val watchEndpoint = nav.path("watchEndpoint")?.takeIf { it.isJsonObject }?.asJsonObject
        val browseEndpoint = nav.path("browseEndpoint")?.takeIf { it.isJsonObject }?.asJsonObject
        val thumb = parseThumbnail(renderer)
        val menuItems = renderer.path("menu.menuRenderer.items")?.asJsonArray

        if (watchEndpoint != null) {
            val videoId = watchEndpoint.get("videoId")?.asString ?: return null
            if (isVideoSubtitle(subtitle)) videoResultIds.add(videoId)
            val artists = MusicByline.from(renderer, track = true)
            val artistId = artists.firstOrNull()?.id ?: extractMenuBrowseId(menuItems, "MUSIC_PAGE_TYPE_ARTIST")
            val albumId = extractMenuBrowseId(menuItems, "MUSIC_PAGE_TYPE_ALBUM")
            val durationText = subtitleParts.firstOrNull { parseDuration(it) > 0 }
            return SearchItem.Song(
                OnlineSong(
                    videoId = videoId,
                    title = title,
                    artist = artists.creditText(),
                    albumId = albumId,
                    artistId = artistId,
                    duration = durationText,
                    durationMs = parseDuration(durationText),
                    thumbnailUrl = thumb,
                    isExplicit = hasExplicitBadge(renderer)
                )
            )
        }

        if (browseEndpoint != null) {
            val browseId = browseEndpoint.get("browseId")?.asString ?: return null
            val pageType = browseEndpoint.path("browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType")?.asString
            if (isNonMusicPageType(pageType)) return null

            return when {
                pageType == "MUSIC_PAGE_TYPE_ARTIST" || (pageType == null && browseId.startsWith("UC")) -> {
                    val subscriberCount = subtitleParts.firstOrNull { !it.equals("artist", true) }
                    SearchItem.Artist(OnlineArtist(browseId, title, thumb, subscriberCount = subscriberCount))
                }
                pageType == "MUSIC_PAGE_TYPE_ALBUM" || browseId.startsWith("MPRE") -> {
                    val artists = MusicByline.from(renderer)
                    val year = subtitleParts.lastOrNull()?.toIntOrNull()
                    SearchItem.Album(OnlineAlbum(browseId, title = title, artists = artists, year = year, thumbnailUrl = thumb))
                }
                pageType == "MUSIC_PAGE_TYPE_PLAYLIST" || browseId.startsWith("VL") || browseId.startsWith("PL") -> {
                    val author = subtitleParts.firstOrNull {
                        !it.equals("playlist", true) && !it.contains("views", true) && !it.contains("songs", true)
                    }?.let { OnlineArtistRef(it) }
                    val songCount = subtitleParts.firstOrNull { it.contains("song", true) || it.contains("track", true) }
                        ?: subtitleParts.lastOrNull()?.takeIf { it != author?.name }
                    SearchItem.Playlist(
                        OnlinePlaylist(browseId.removePrefix("VL"), title, author = author, songCount = songCount, thumbnailUrl = thumb)
                    )
                }
                else -> null
            }
        }
        return null
    }

    private fun parseTopResult(card: JsonObject, videoResultIds: MutableSet<String> = mutableSetOf()): SearchItem? {
        val title = card.path("title").textValue() ?: return null
        val subtitleText = card.path("subtitle").textValue()
        if (isNonMusicSubtitle(subtitleText)) return null
        val thumb = parseThumbnail(card)
        val commands = listOfNotNull(card.path("title.runs.0.navigationEndpoint"), card.path("onTap.navigationEndpoint"),
            card.path("onTap"), card.path("buttons.0.musicPlayButtonRenderer.playNavigationEndpoint"),
            card.path("buttons.0.buttonRenderer.command"),
            card.path("thumbnail.musicThumbnailRenderer.thumbnailOverlay.musicItemThumbnailOverlayRenderer.content.musicPlayButtonRenderer.playNavigationEndpoint"))
        val browse = commands.firstNotNullOfOrNull { it.path("browseEndpoint") }
        val id = browse.path("browseId")?.asString.orEmpty()
        val pageType = browse.path("browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType")?.asString
        if (isNonMusicPageType(pageType)) return null
        return when {
            id.startsWith("UC") || pageType == "MUSIC_PAGE_TYPE_ARTIST" -> SearchItem.Artist(OnlineArtist(id, title, thumb), true)
            id.startsWith("MPRE") || pageType == "MUSIC_PAGE_TYPE_ALBUM" ->
                SearchItem.Album(OnlineAlbum(id, title = title, artists = MusicByline.from(card), thumbnailUrl = thumb), true)
            id.isNotBlank() && (id.startsWith("VL") || pageType == "MUSIC_PAGE_TYPE_PLAYLIST") ->
                SearchItem.Playlist(OnlinePlaylist(id.removePrefix("VL"), title, thumbnailUrl = thumb), true)
            else -> {
                val video = commands.firstNotNullOfOrNull { it.path("watchEndpoint.videoId")?.asString } ?: return null
                if (isVideoSubtitle(subtitleText)) videoResultIds.add(video)
                val artists = MusicByline.from(card, track = true)
                val duration = subtitleText?.split('•', '·')?.map(String::trim)
                    ?.firstOrNull { parseDuration(it) > 0 }
                SearchItem.Song(OnlineSong(video, title, artists.creditText(), artistId = artists.firstOrNull()?.id,
                    thumbnailUrl = thumb, duration = duration, durationMs = parseDuration(duration), isExplicit = hasExplicitBadge(card)), true)
            }
        }
    }

    internal fun parseSearchItem(item: JsonObject, videoResultIds: MutableSet<String> = mutableSetOf()): SearchItem? {
        val renderer = item.getAsJsonObject("musicResponsiveListItemRenderer") ?: return null

        return try {
            val columns = renderer.flexColumnTexts()
            val firstColumn = columns.firstOrNull()
            val title = firstColumn.path("runs.0.text").textValue() ?: firstColumn.textValue() ?: return null
            val secondColumnText = columns.getOrNull(1).textValue()
            if (isNonMusicSubtitle(secondColumnText)) return null

            // Determine type from overlay/navigation
            val overlay = renderer.path("overlay.musicItemThumbnailOverlayRenderer.content.musicPlayButtonRenderer.playNavigationEndpoint")?.asJsonObject

            val watchEndpoint = overlay?.getAsJsonObject("watchEndpoint")
                ?: renderer.path("navigationEndpoint.watchEndpoint")?.asJsonObject
                ?: firstColumn.path("runs.0.navigationEndpoint.watchEndpoint")?.asJsonObject
            val listVideoId = renderer.path("playlistItemData.videoId")?.asString
            val browseEndpoint = renderer.path("navigationEndpoint.browseEndpoint")?.asJsonObject
                ?: firstColumn.path("runs.0.navigationEndpoint.browseEndpoint")?.asJsonObject

            when {
                // Song (has watchEndpoint)
                watchEndpoint != null || listVideoId != null -> {
                    val videoId = watchEndpoint?.get("videoId")?.asString ?: listVideoId ?: return null
                    if (isVideoSubtitle(secondColumnText)) videoResultIds.add(videoId)
                    val artists = MusicByline.from(renderer, track = true)
                    val album = columns.firstNotNullOfOrNull { column ->
                        column.path("runs")?.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull { run ->
                            val endpoint = run.path("navigationEndpoint.browseEndpoint")
                            endpoint.path("browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType").textValue() == "MUSIC_PAGE_TYPE_ALBUM" ||
                                endpoint.path("browseId").textValue()?.startsWith("MPRE") == true
                        }
                    }
                    val durationText = renderer.path("fixedColumns.0.musicResponsiveListItemFixedColumnRenderer.text").textValue()
                        ?: columns.drop(1).flatMap { it.textValue().orEmpty().split('•', '·') }
                            .map(String::trim).firstOrNull { parseDuration(it) > 0 }
                    val thumbnail = parseThumbnail(renderer)

                    SearchItem.Song(OnlineSong(
                        videoId = videoId,
                        title = title,
                        artist = artists.creditText(),
                        artistId = artists.firstOrNull()?.id,
                        albumName = album.path("text").textValue(),
                        albumId = album.path("navigationEndpoint.browseEndpoint.browseId").textValue(),
                        duration = durationText,
                        durationMs = parseDuration(durationText),
                        thumbnailUrl = thumbnail,
                        isExplicit = hasExplicitBadge(renderer),
                        setVideoId = renderer.path("playlistItemData.playlistSetVideoId")?.asString
                    ))
                }
                // Album or Artist (has browseEndpoint)
                browseEndpoint != null -> {
                    val browseId = browseEndpoint.get("browseId")?.asString ?: return null
                    val pageType = browseEndpoint.path("browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType")?.asString
                    if (isNonMusicPageType(pageType)) return null

                    val subtitle = columns.drop(1).mapNotNull { it.textValue() }.joinToString(" • ")
                    val thumbnail = parseThumbnail(renderer)

                    when (pageType) {
                        "MUSIC_PAGE_TYPE_ALBUM" -> {
                            SearchItem.Album(OnlineAlbum(
                                browseId = browseId,
                                title = title,
                                artists = MusicByline.from(renderer),
                                thumbnailUrl = thumbnail,
                                year = subtitle.split(" • ").lastOrNull()?.toIntOrNull()
                            ))
                        }
                        "MUSIC_PAGE_TYPE_ARTIST" -> {
                            SearchItem.Artist(OnlineArtist(
                                browseId = browseId,
                                title = title,
                                thumbnailUrl = thumbnail,
                                subscriberCount = subtitle.takeIf { it.isNotBlank() }
                            ))
                        }
                        "MUSIC_PAGE_TYPE_PLAYLIST" -> {
                            SearchItem.Playlist(OnlinePlaylist(
                                playlistId = browseId.removePrefix("VL"),
                                title = title,
                                thumbnailUrl = thumbnail,
                                songCount = subtitle.split(" • ").lastOrNull()
                            ))
                        }
                        else -> {
                            // Try to infer from browseId prefix
                            when {
                                browseId.startsWith("UC") -> {
                                    SearchItem.Artist(OnlineArtist(
                                        browseId = browseId,
                                        title = title,
                                        thumbnailUrl = thumbnail,
                                        subscriberCount = subtitle
                                    ))
                                }
                                browseId.startsWith("VL") || browseId.startsWith("PL") -> {
                                    SearchItem.Playlist(OnlinePlaylist(
                                        playlistId = browseId.removePrefix("VL"),
                                        title = title,
                                        thumbnailUrl = thumbnail,
                                        songCount = subtitle.split(" • ").lastOrNull()
                                    ))
                                }
                                browseId.startsWith("MPREb") -> {
                                    SearchItem.Album(OnlineAlbum(
                                        browseId = browseId,
                                        title = title,
                                        artists = MusicByline.from(renderer),
                                        thumbnailUrl = thumbnail,
                                        year = subtitle.split(" • ").lastOrNull()?.toIntOrNull()
                                    ))
                                }
                                else -> null
                            }
                        }
                    }
                }
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse search item: ${e.message}")
            null
        }
    }

    // ========== Player Parsing ==========

    private val codecPattern = Regex("""codecs=["']([^"']+)["']""")

    /** Metadata-only view for diagnostics. URLs still need selection before playback. */
    fun parsePlayerResponse(json: JsonObject): PlayerResult? = parsePlayerCandidates(json)?.player

    internal fun parsePlayerMetadata(json: JsonObject): PlayerResult? {
        val details = json.path("videoDetails") ?: return null
        val videoId = details.path("videoId").textValue() ?: return null
        val microformat = json.path("microformat.playerMicroformatRenderer")
        val artistList = details.path("artists")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
            MusicByline.performer(it.path("name").textValue() ?: it.textValue())
        }.orEmpty()
        val artistTag = listOf("artist", "artistName", "musicArtist").firstNotNullOfOrNull { field ->
            val tag = details.path(field)
            MusicByline.performer(tag.path("name").textValue() ?: tag.textValue())
        }
        val bylines = listOf(
            details.path("longBylineText"), details.path("shortBylineText"), details.path("bylineText"), details.path("byline"),
            microformat.path("artist"), microformat.path("longBylineText"), microformat.path("shortBylineText"),
            json.path("longBylineText"), json.path("shortBylineText"), json.path("bylineText")
        )
        val musicArtist = if (artistList.isNotEmpty()) artistList.joinToString(", ")
            else artistTag ?: ArtistCredit.known(MusicByline.parse(bylines, track = true).creditText())
        val owner = listOf(
            microformat.path("ownerChannelName"), details.path("ownerChannelName"), details.path("ownerName"),
            details.path("ownerText"), json.path("ownerText"), details.path("owner"), details.path("author"), microformat.path("author")
        ).firstNotNullOfOrNull { ArtistCredit.known(it.path("name").textValue() ?: it.textValue()) }
        val uploader = listOf(details.path("uploader"), details.path("uploaderName")).firstNotNullOfOrNull {
            ArtistCredit.known(it.path("name").textValue() ?: it.textValue())
        }
        return PlayerResult(
            videoId = videoId,
            title = details.path("title").textValue() ?: microformat.path("title").textValue().orEmpty(),
            artist = musicArtist ?: owner ?: uploader.orEmpty(),
            artistSource = when {
                musicArtist != null -> PlayerArtistSource.MUSIC
                owner != null -> PlayerArtistSource.OWNER
                else -> PlayerArtistSource.UPLOADER
            },
            thumbnailUrl = details.path("thumbnail.thumbnails")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.lastOrNull()?.path("url").textValue(),
            durationMs = (details.path("lengthSeconds").textValue()?.toLongOrNull() ?: 0L)
                .coerceIn(0L, Long.MAX_VALUE / 1000L) * 1000L,
            streams = emptyList(),
            playbackUrl = json.path("playbackTracking.videostatsPlaybackUrl.baseUrl").textValue(),
            watchtimeUrl = json.path("playbackTracking.videostatsWatchtimeUrl.baseUrl").textValue()
        )
    }

    internal fun parsePlayerCandidates(json: JsonObject): ParsedPlayerCandidates? {
        try {
            val metadata = parsePlayerMetadata(json) ?: return null
            if (json.path("playabilityStatus.status").textValue() != "OK") return ParsedPlayerCandidates(metadata, emptyList())
            val streaming = json.path("streamingData")
            val isLive = json.path("videoDetails.isLiveContent")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
            val formats = listOf("adaptiveFormats", "formats").flatMap { key ->
                streaming.path(key)?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
            }.mapNotNull { format ->
                try {
                    val obj = format.asJsonObject
                    val mimeType = obj.path("mimeType").textValue().orEmpty()
                    if (!mimeType.startsWith("audio/", ignoreCase = true)) return@mapNotNull null
                    val cipher = obj.path("signatureCipher").textValue() ?: obj.path("cipher").textValue()
                    val parameters = cipher?.let(::parseQueryString).orEmpty()
                    val directUrl = obj.get("url")?.takeUnless { it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
                    val url = directUrl ?: parameters["url"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val stream = StreamData(
                        url = url,
                        mimeType = mimeType,
                        bitrate = obj.path("bitrate").textValue()?.toIntOrNull() ?: 0,
                        contentLength = obj.path("contentLength").textValue()?.toLongOrNull(),
                        audioQuality = obj.path("audioQuality").textValue(),
                        itag = obj.path("itag").textValue()?.toIntOrNull(),
                        codec = codecPattern.find(mimeType)?.groupValues?.get(1),
                        lastModified = obj.path("lastModified").textValue()?.toLongOrNull(),
                        audioTrackId = obj.path("audioTrack.id").textValue(),
                        isDrc = obj.path("isDrc")?.takeIf { it.isJsonPrimitive }?.asBoolean,
                        xtags = obj.path("xtags").textValue(),
                        isProgressive = !isLive && obj.path("targetDurationSec") == null &&
                            obj.path("type").textValue()?.equals("FORMAT_STREAM_TYPE_OTF", ignoreCase = true) != true
                    )
                    PlayerFormatCandidate(stream, parameters["s"].takeIf { directUrl == null }, parameters["sp"] ?: "sig")
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // One malformed format must not discard the other audio representations.
                    null
                }
            }
            return ParsedPlayerCandidates(metadata.copy(streams = formats.map { it.stream }), formats)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
    }

    internal suspend fun parseSelectedPlayerResponse(
        json: JsonObject,
        quality: StreamQuality,
        preferOpus: Boolean = false,
        decipher: suspend (String, PlayerFormatCandidate) -> String = { videoId, candidate ->
            if (needsDecipher(candidate)) {
                NewPipeDownloader.getInstance().runExtraction(1_500L) { decipherPlayerFormat(videoId, candidate) }
            } else candidate.stream.url
        }
    ): PlayerResult? {
        currentCoroutineContext().ensureActive()
        val parsed = parsePlayerCandidates(json) ?: return null
        val candidates = parsed.formats.filter { PlayerStreamSelection.isNativeEligible(parsed.player.videoId, it.stream) }
        val ranked = PlayerStreamSelection.ranked(candidates, quality) { it.stream }
        val preferred = if (preferOpus) ranked.sortedByDescending { it.stream.codec?.contains("opus", true) == true } else ranked
        for (candidate in preferred) {
            currentCoroutineContext().ensureActive()
            if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("Player selection cancelled")
            try {
                val selected = candidate.stream.copy(url = decipher(parsed.player.videoId, candidate))
                if (PlayerStreamSelection.isNativeEligible(parsed.player.videoId, selected)) {
                    return parsed.player.copy(streams = listOf(selected))
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Only a failed winner pays for the next candidate's signature/n transform.
            }
        }
        return parsed.player.copy(streams = emptyList())
    }

    private fun needsDecipher(candidate: PlayerFormatCandidate): Boolean = candidate.signature != null ||
        parseQueryString(java.net.URI(candidate.stream.url).rawQuery.orEmpty()).containsKey("n")

    private fun decipherPlayerFormat(videoId: String, candidate: PlayerFormatCandidate): String {
        var url = candidate.stream.url
        val hasThrottlingParameter = parseQueryString(java.net.URI(url).rawQuery.orEmpty()).containsKey("n")
        if (candidate.signature == null && !hasThrottlingParameter) return url
        NewPipeStreamExtractor.ensureInitialized()
        candidate.signature?.let { signature ->
            val decoded = org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
                .deobfuscateSignature(videoId, signature)
            require(decoded.isNotBlank()) { "Empty player signature" }
            val encoded = java.net.URLEncoder.encode(decoded, "UTF-8")
            val parameter = java.net.URLEncoder.encode(candidate.signatureParameter, "UTF-8")
            val separator = if (url.contains('?')) "&" else "?"
            url = "$url$separator$parameter=$encoded"
        }
        return if (hasThrottlingParameter) {
            org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
                .getUrlWithThrottlingParameterDeobfuscated(videoId, url)
        } else url
    }

    // ========== Browse / Home Feed Parsing ==========

    fun parseHomePage(json: JsonObject): HomePage {
        val lists = listOfNotNull(
            json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer"),
            json.path("contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer"),
            json.path("contents.twoColumnBrowseResultsRenderer.secondaryContents.sectionListRenderer"),
            json.path("contents.sectionListRenderer"),
            json.path("continuationContents.sectionListContinuation")
        )
        val sections = mutableListOf<HomeSection>()
        val moods = linkedSetOf<String>()
        var continuation: String? = null
        lists.forEach { list ->
            val rows = list.path("contents")?.takeIf { it.isJsonArray }?.asJsonArray
            rows?.forEach { parseFeedSection(it, sections) }
            if (continuation == null) continuation = continuationToken(list, rows)
            list.path("header.chipCloudRenderer.chips")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { chip ->
                chip.path("chipCloudChipRenderer.text").textValue()?.let(moods::add)
            }
        }
        if (lists.isEmpty()) {
            val (rows, token) = extractContinuationItemsAndNextToken(json)
            rows?.forEach { parseFeedSection(it, sections) }
            continuation = token
        }
        return HomePage(sections, continuation, moods.toList())
    }

    private val feedContainers = listOf(
        "musicCarouselShelfRenderer", "musicImmersiveCarouselShelfRenderer", "musicShelfRenderer",
        "gridRenderer", "musicGridRenderer", "musicCardShelfRenderer", "itemSectionRenderer", "musicPlaylistShelfRenderer"
    )
    private val feedHeaders = listOf(
        "musicCarouselShelfBasicHeaderRenderer", "musicImmersiveCarouselShelfHeaderRenderer",
        "musicShelfHeaderBasicRenderer", "gridHeaderRenderer", "musicCardShelfHeaderBasicRenderer",
        "itemSectionHeaderRenderer"
    )

    private fun parseFeedSection(section: JsonElement, target: MutableList<HomeSection>, depth: Int = 0) {
        if (depth > 5) return
        val shelf = feedContainers.firstNotNullOfOrNull { section.path(it) } ?: return
        val header = feedHeaders.firstNotNullOfOrNull { shelf.path("header").path(it) }
        val title = header.path("title").textValue() ?: shelf.path("title").textValue() ?: "Featured"
        val rows = (shelf.path("contents") ?: shelf.path("items"))?.takeIf { it.isJsonArray }?.asJsonArray
        val items = mutableListOf<SearchItem>()
        rows?.forEach { row ->
            if (feedContainers.any { row.path(it) != null }) parseFeedSection(row, target, depth + 1)
            else parseFeedItem(row)?.let(items::add)
        }
        if (items.isEmpty()) parseFeedItem(section)?.let(items::add)
        if (items.isEmpty()) return
        val endpoint = header.path("moreContentButton.buttonRenderer.navigationEndpoint.browseEndpoint")
            ?: header.path("title.runs.0.navigationEndpoint.browseEndpoint") ?: shelf.path("bottomEndpoint.browseEndpoint")
        target.add(HomeSection(title, items, endpoint.path("browseId").textValue(), endpoint.path("params").textValue()))
    }

    private fun parseFeedItem(row: JsonElement): SearchItem? {
        if (!row.isJsonObject) return null
        val card = row.path("musicCardShelfRenderer")
        if (card?.isJsonObject == true) return parseTopResult(card.asJsonObject)
        val renderer = row.path("musicTwoRowItemRenderer") ?: row.path("musicMultiRowListItemRenderer")
        return if (renderer?.isJsonObject == true) parseTwoRowItem(renderer.asJsonObject)
            else if (row.path("musicResponsiveListItemRenderer")?.isJsonObject == true) parseSearchItem(row.asJsonObject)
            else null
    }

    private fun parseTwoRowItem(renderer: JsonObject): SearchItem? {
        try {
            val title = renderer.path("title").textValue() ?: return null
            val subtitle = renderer.path("subtitle").textValue().orEmpty()
            val thumbnail = renderer.path("thumbnailRenderer.musicThumbnailRenderer.thumbnail.thumbnails")
                ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
                ?: parseThumbnail(renderer)
                ?: renderer.path("thumbnail.thumbnail.thumbnails")?.asJsonArray?.lastOrNull()?.path("url").textValue()
            val navEndpoint = (renderer.path("navigationEndpoint") ?: renderer.path("onTap")
                ?: renderer.path("clickCommand"))?.asJsonObject
            val browseEndpoint = navEndpoint?.getAsJsonObject("browseEndpoint")
            val watchEndpoint = navEndpoint?.getAsJsonObject("watchEndpoint")
                ?: navEndpoint?.getAsJsonObject("watchPlaylistEndpoint")

            return when {
                watchEndpoint != null -> {
                    val videoId = watchEndpoint.get("videoId")?.asString ?: return null
                    val artists = MusicByline.from(renderer, track = true)
                    SearchItem.Song(OnlineSong(
                        videoId = videoId,
                        title = title,
                        artist = artists.creditText(),
                        artistId = artists.firstOrNull()?.id,
                        thumbnailUrl = thumbnail,
                        isExplicit = hasExplicitBadge(renderer),
                        setVideoId = renderer.path("playlistItemData.playlistSetVideoId")?.asString
                    ))
                }
                browseEndpoint != null -> {
                    val browseId = browseEndpoint.get("browseId")?.asString ?: return null
                    val pageType = browseEndpoint.path(
                        "browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType"
                    )?.asString

                    when (pageType) {
                        "MUSIC_PAGE_TYPE_ALBUM" -> {
                            SearchItem.Album(OnlineAlbum(
                                browseId = browseId,
                                title = title,
                                artists = MusicByline.from(renderer),
                                thumbnailUrl = thumbnail,
                                year = subtitle.split(" • ").lastOrNull()?.toIntOrNull()
                            ))
                        }
                        "MUSIC_PAGE_TYPE_ARTIST" -> {
                            SearchItem.Artist(OnlineArtist(
                                browseId = browseId,
                                title = title,
                                thumbnailUrl = thumbnail,
                                subscriberCount = subtitle
                            ))
                        }
                        "MUSIC_PAGE_TYPE_PLAYLIST" -> {
                            SearchItem.Playlist(OnlinePlaylist(
                                playlistId = browseId.removePrefix("VL"),
                                title = title,
                                thumbnailUrl = thumbnail,
                                songCount = subtitle.split(" • ").lastOrNull()
                            ))
                        }
                        else -> {
                            // Try to infer from browseId prefix
                            when {
                                browseId.startsWith("UC") -> {
                                    SearchItem.Artist(OnlineArtist(
                                        browseId = browseId,
                                        title = title,
                                        thumbnailUrl = thumbnail,
                                        subscriberCount = subtitle
                                    ))
                                }
                                browseId.startsWith("VL") || browseId.startsWith("PL") -> {
                                    SearchItem.Playlist(OnlinePlaylist(
                                        playlistId = browseId.removePrefix("VL"),
                                        title = title,
                                        thumbnailUrl = thumbnail,
                                        songCount = subtitle.split(" • ").lastOrNull()
                                    ))
                                }
                                browseId.startsWith("MPREb") -> {
                                    SearchItem.Album(OnlineAlbum(
                                        browseId = browseId,
                                        title = title,
                                        artists = MusicByline.from(renderer),
                                        thumbnailUrl = thumbnail,
                                        year = subtitle.split(" • ").lastOrNull()?.toIntOrNull()
                                    ))
                                }
                                else -> null
                            }
                        }
                    }
                }
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse two-row item: ${e.message}")
            return null
        }
    }

    internal data class RadioPage(
        val songs: List<OnlineSong>,
        val continuation: String?,
        val automixPlaylistId: String? = null,
        val automixParams: String? = null
    )

    internal fun parseQueueSongs(response: JsonObject): List<OnlineSong> = parseRadioPage(response).songs

    internal fun parseRadioPage(response: JsonObject): RadioPage {
        val panel = response.path("continuationContents.playlistPanelContinuation")
            ?: response.path("contents.singleColumnMusicWatchNextResultsRenderer.tabbedRenderer.watchNextTabbedResultsRenderer.tabs.0.tabRenderer.content.musicQueueRenderer.content.playlistPanelRenderer")
            ?: findJsonObjectRecursively(response, "playlistPanelRenderer")
        val items = panel.path("contents")
        val songs = items?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { item ->
            val renderer = item.path("playlistPanelVideoRenderer")
                ?: item.path("playlistPanelVideoWrapperRenderer.primaryRenderer.playlistPanelVideoRenderer")
                ?: return@mapNotNull null
            val id = renderer.path("videoId").textValue() ?: return@mapNotNull null
            val title = renderer.path("title").textValue() ?: return@mapNotNull null
            val artists = MusicByline.from(renderer, track = true)
            val duration = renderer.path("lengthText").textValue()
            OnlineSong(
                videoId = id,
                title = title,
                artist = artists.creditText(),
                artistId = artists.firstOrNull()?.id,
                duration = duration,
                durationMs = parseDuration(duration),
                thumbnailUrl = getHighResThumbnailUrl(renderer.path("thumbnail.thumbnails")?.asJsonArray?.lastOrNull()?.path("url").textValue()),
                isExplicit = hasExplicitBadge(renderer.asJsonObject)
            )
        }.orEmpty()
        val token = panel.path("continuations.0.nextRadioContinuationData.continuation")
            ?: panel.path("continuations.0.nextContinuationData.continuation")
            ?: items?.takeIf { it.isJsonArray }?.asJsonArray?.lastOrNull()
                .path("continuationItemRenderer.continuationEndpoint.continuationCommand.token")
        val automix = findJsonObjectRecursively(response, "automixPreviewVideoRenderer")
        val endpoint = findJsonObjectRecursively(automix, "watchPlaylistEndpoint")
        return RadioPage(
            songs = songs,
            continuation = token?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() },
            automixPlaylistId = endpoint?.path("playlistId")?.textValue()?.takeIf { it.isNotBlank() },
            automixParams = endpoint?.path("params")?.textValue()?.takeIf { it.isNotBlank() }
        )
    }

    private fun findJsonObjectRecursively(element: JsonElement?, targetKey: String): JsonObject? {
        if (element == null || !element.isJsonObject) return null
        val obj = element.asJsonObject
        obj.get(targetKey)?.takeIf { it.isJsonObject }?.let { return it.asJsonObject }
        for ((_, child) in obj.entrySet()) {
            if (child.isJsonObject) {
                findJsonObjectRecursively(child, targetKey)?.let { return it }
            } else if (child.isJsonArray) {
                child.asJsonArray.forEach { item ->
                    findJsonObjectRecursively(item, targetKey)?.let { return it }
                }
            }
        }
        return null
    }

    internal fun parseArtistPage(response: JsonObject, browseId: String): ArtistPage {
        // Parse artist header
        val header = response.path("header.musicImmersiveHeaderRenderer")?.asJsonObject
            ?: response.path("header.musicVisualHeaderRenderer")?.asJsonObject
            ?: response.path("header.musicHeaderRenderer")?.asJsonObject

        val title = ArtistCredit.display(ArtistCredit.known(header.path("title").textValue())
            ?: header?.let { MusicByline.from(it).creditText() })
        val thumbnail = header?.path("thumbnail.musicThumbnailRenderer.thumbnail.thumbnails")
            ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
            ?: header?.path("foregroundThumbnail.musicThumbnailRenderer.thumbnail.thumbnails")
                ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
            ?: header?.path("avatar.musicThumbnailRenderer.thumbnail.thumbnails")
                ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
            ?: response.path("header.musicHeaderRenderer.thumbnail.musicThumbnailRenderer.thumbnail.thumbnails")
                ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
            ?: response.path("header.musicHeaderRenderer.avatar.musicThumbnailRenderer.thumbnail.thumbnails")
                ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
        val finalThumbnail = getHighResThumbnailUrl(thumbnail)
        val description = header.path("description").textValue()

        val subCount = header.path("subtitle").textValue()
            ?: header.path("subscriptionButton.subscribeButtonRenderer.subscriberCountWithConfirm").textValue()
            ?: header.path("subscriptionButton.subscribeButtonRenderer.subscriberCountText").textValue()
        val additionalInfo = header.path("additionalInfo").textValue()

        var combinedSubCount = subCount ?: ""
        if (!additionalInfo.isNullOrEmpty()) {
            if (combinedSubCount.isNotEmpty() && !combinedSubCount.contains(additionalInfo)) {
                combinedSubCount = "$combinedSubCount • $additionalInfo"
            } else if (combinedSubCount.isEmpty()) {
                combinedSubCount = additionalInfo
            }
        }

        // Regex extraction from description as a solid fallback
        if (description != null && !combinedSubCount.lowercase().contains("monthly")) {
            val regex = Regex("([0-9a-zA-Z.,]+)\\s*(monthly listeners|monthly audience|listeners|audience)", RegexOption.IGNORE_CASE)
            val match = regex.find(description)
            if (match != null) {
                val count = match.groupValues[1]
                val label = match.groupValues[2]
                val suffix = if (label.lowercase().contains("listener")) "Monthly Listeners" else "Monthly Audience"
                combinedSubCount = if (combinedSubCount.isNotEmpty()) {
                    "$combinedSubCount • $count $suffix"
                } else {
                    "$count $suffix"
                }
            }
        }

        // Extract subscription status
        val isSubscribed = header?.path("subscriptionButton.subscribeButtonRenderer.subscribed")?.asBoolean ?: false

        // Parse content sections (reuse home section parser)
        val homePage = parseHomePage(response)

        return ArtistPage(
            artist = OnlineArtist(
                browseId = browseId,
                title = title,
                thumbnailUrl = finalThumbnail,
                subscriberCount = combinedSubCount.takeIf { it.isNotBlank() },
                isSubscribed = isSubscribed
            ),
            sections = homePage.sections,
            description = description
        )
    }

    // ========== Album Page Parsing ==========

    fun parseAlbumPage(json: JsonObject, browseId: String): AlbumPage? {
        try {
            val columns = json.path("contents.twoColumnBrowseResultsRenderer")
                ?: json.path("contents.singleColumnBrowseResultsRenderer")
            val sections = columns.path("tabs.0.tabRenderer.content.sectionListRenderer.contents")?.asJsonArray
            val header = sections?.firstNotNullOfOrNull { it.path("musicResponsiveHeaderRenderer") }
                ?: json.path("header.musicDetailHeaderRenderer") ?: return null

            val title = header.path("title").textValue() ?: return null
            val artists = MusicByline.from(header)
            val albumArtist = MusicByline.singleAlbumPerformer(artists)
            val year = header.path("subtitle").textValue()?.substringAfterLast('•')?.trim()?.toIntOrNull()

            val thumbnail = header.path("thumbnail.musicThumbnailRenderer.thumbnail.thumbnails")
                ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString

            val playlistId = json.path("microformat.microformatDataRenderer.urlCanonical")
                ?.asString?.substringAfterLast("=") ?: ""

            // Parse songs
            val trackSections = columns.path("secondaryContents.sectionListRenderer.contents")?.asJsonArray ?: sections
            val songContents = trackSections?.firstNotNullOfOrNull {
                it.path("musicShelfRenderer.contents") ?: it.path("musicPlaylistShelfRenderer.contents")
            }?.asJsonArray

            val songs = songContents?.mapNotNull { item ->
                val row = item.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val song = (parseSearchItem(row) as? SearchItem.Song)?.song ?: return@mapNotNull null
                val trackArtist = ArtistCredit.known(song.artist)
                song.copy(
                    artist = trackArtist ?: albumArtist?.name.orEmpty(),
                    artistId = if (trackArtist == null) albumArtist?.id else song.artistId,
                    thumbnailUrl = song.thumbnailUrl ?: thumbnail
                )
            } ?: emptyList()

            return AlbumPage(
                album = OnlineAlbum(
                    browseId = browseId,
                    playlistId = playlistId,
                    title = title,
                    artists = artists,
                    year = year,
                    thumbnailUrl = thumbnail
                ),
                songs = songs
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing album page", e)
            return null
        }
    }

    // ========== Account & Library Parsing ==========

    fun parseAccountProfile(json: JsonObject): UserProfile? {
        try {
            val header = json.path("actions.0.openPopupAction.popup.multiPageMenuRenderer.header.activeAccountHeaderRenderer")?.asJsonObject
                ?: return null

            val name = header.path("accountName.runs.0.text")?.asString 
                ?: header.path("accountName.simpleText")?.asString
                ?: "Unknown User"
            val handle = header.path("channelHandle.runs.0.text")?.asString
                ?: header.path("channelHandle.simpleText")?.asString
            val email = header.path("email.runs.0.text")?.asString
                ?: header.path("email.simpleText")?.asString
            val avatarUrl = header.path("accountPhoto.thumbnails")?.asJsonArray
                ?.lastOrNull()?.asJsonObject?.get("url")?.asString

            return UserProfile(
                name = name,
                handle = handle,
                email = email,
                avatarUrl = getHighResThumbnailUrl(avatarUrl)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing account profile", e)
            return null
        }
    }

    fun parseHistory(json: JsonObject): List<OnlineSong> {
        val songs = mutableListOf<OnlineSong>()
        try {
            val sections = json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents")?.asJsonArray
            sections?.forEach { section ->
                val shelf = section.asJsonObject.getAsJsonObject("musicShelfRenderer")
                shelf?.getAsJsonArray("contents")?.forEach { item ->
                    val searchItem = parseSearchItem(item.asJsonObject)
                    if (searchItem is SearchItem.Song) {
                        songs.add(searchItem.song)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing history", e)
        }
        return songs
    }

    /**
     * Parse lyrics from a browse response for a lyrics browseId (MPLYt...).
     * Returns the plain text lyrics string.
     */
    fun parseLyrics(json: JsonObject): String {
        try {
            // Primary path: musicDescriptionShelfRenderer
            val description = json.path("contents.sectionListRenderer.contents.0.musicDescriptionShelfRenderer.description.runs")?.asJsonArray
            if (description != null && description.size() > 0) {
                return description.joinToString("") { run ->
                    run.takeIf { it.isJsonObject }?.asJsonObject?.get("text")?.asString ?: ""
                }
            }

            // Fallback: Try plain text description
            val plainText = json.path("contents.sectionListRenderer.contents.0.musicDescriptionShelfRenderer.description.simpleText")?.asString
            if (!plainText.isNullOrEmpty()) return plainText

            // Ultimate fallback: Search for any text content
            val sections = json.path("contents.sectionListRenderer.contents")?.asJsonArray
            sections?.forEach { section ->
                val renderer = section.asJsonObject
                val messageRenderer = renderer.getAsJsonObject("messageRenderer")
                if (messageRenderer != null) {
                    val text = messageRenderer.path("text.runs.0.text")?.asString
                        ?: messageRenderer.path("text.simpleText")?.asString
                    if (!text.isNullOrEmpty()) return text
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing lyrics", e)
        }
        throw IllegalStateException("No lyrics content found in response")
    }



    fun parseLibraryPlaylists(json: JsonObject): List<OnlinePlaylist> {
        val playlists = mutableListOf<OnlinePlaylist>()
        try {
            val items = json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.gridRenderer.items")?.asJsonArray
                ?: json.path("contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.gridRenderer.items")?.asJsonArray
                ?: json.path("contents.sectionListRenderer.contents.0.gridRenderer.items")?.asJsonArray
                ?: json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.musicGridRenderer.items")?.asJsonArray
                ?: json.path("contents.sectionListRenderer.contents.0.musicGridRenderer.items")?.asJsonArray
                ?: json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicShelfRenderer.contents")?.asJsonArray
                ?: json.path("contents.sectionListRenderer.contents.0.musicShelfRenderer.contents")?.asJsonArray

            if (items != null) {
                return parseLibraryPlaylistsList(items)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing library playlists", e)
        }
        return playlists
    }

    fun parseLibraryPlaylistsList(items: JsonArray): List<OnlinePlaylist> {
        val playlists = mutableListOf<OnlinePlaylist>()
        items.forEach { itemObj ->
            val item = itemObj.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            if (item.has("musicTwoRowItemRenderer")) {
                val twoRow = item.getAsJsonObject("musicTwoRowItemRenderer")
                try {
                    val title = twoRow.path("title.runs.0.text")?.asString ?: return@forEach
                    val thumbnail = twoRow.path("thumbnailRenderer.musicThumbnailRenderer.thumbnail.thumbnails")
                        ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
                    val browseId = twoRow.path("navigationEndpoint.browseEndpoint.browseId")?.asString ?: return@forEach
                    val subtitle = twoRow.path("subtitle.runs")?.asJsonArray
                        ?.joinToString("") { run ->
                            run.takeIf { run.isJsonObject }?.asJsonObject?.get("text")?.asString ?: ""
                        } ?: ""
                    playlists.add(OnlinePlaylist(
                        playlistId = browseId.removePrefix("VL"),
                        title = title,
                        thumbnailUrl = thumbnail,
                        songCount = subtitle.split(" • ").lastOrNull()
                    ))
                } catch (_: Exception) {}
            } else if (item.has("musicResponsiveListItemRenderer")) {
                val listItem = item.getAsJsonObject("musicResponsiveListItemRenderer")
                try {
                    val title = listItem.path("flexColumns.0.musicResponsiveListItemFlexColumnRenderer.text.runs.0.text")?.asString ?: return@forEach
                    val browseId = listItem.path("navigationEndpoint.browseEndpoint.browseId")?.asString
                        ?: listItem.path("flexColumns.0.musicResponsiveListItemFlexColumnRenderer.text.runs.0.navigationEndpoint.browseEndpoint.browseId")?.asString ?: return@forEach
                    val thumbnail = listItem.path("thumbnail.musicThumbnailRenderer.thumbnail.thumbnails")
                        ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
                    playlists.add(OnlinePlaylist(
                        playlistId = browseId.removePrefix("VL"),
                        title = title,
                        thumbnailUrl = thumbnail,
                        songCount = ""
                    ))
                } catch (_: Exception) {}
            }
        }
        return playlists
    }

    fun parseLibraryArtists(json: JsonObject): List<OnlineArtist> {
        val artists = mutableListOf<OnlineArtist>()
        try {
            val items = json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.gridRenderer.items")?.asJsonArray
                ?: json.path("contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.gridRenderer.items")?.asJsonArray
                ?: json.path("contents.sectionListRenderer.contents.0.gridRenderer.items")?.asJsonArray
                ?: json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.musicGridRenderer.items")?.asJsonArray
                ?: json.path("contents.sectionListRenderer.contents.0.musicGridRenderer.items")?.asJsonArray
                ?: json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicShelfRenderer.contents")?.asJsonArray
                ?: json.path("contents.sectionListRenderer.contents.0.musicShelfRenderer.contents")?.asJsonArray

            if (items != null) {
                return parseLibraryArtistsList(items)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing library artists", e)
        }
        return artists
    }

    fun parseLibraryArtistsList(items: JsonArray): List<OnlineArtist> {
        val artists = mutableListOf<OnlineArtist>()
        items.forEach { itemObj ->
            val item = itemObj.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            if (item.has("musicTwoRowItemRenderer")) {
                val twoRow = item.getAsJsonObject("musicTwoRowItemRenderer")
                try {
                    val title = twoRow.path("title.runs.0.text")?.asString ?: return@forEach
                    val thumbnail = twoRow.path("thumbnailRenderer.musicThumbnailRenderer.thumbnail.thumbnails")
                        ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
                    val browseId = twoRow.path("navigationEndpoint.browseEndpoint.browseId")?.asString ?: return@forEach
                    val subtitle = twoRow.path("subtitle.runs")?.asJsonArray
                        ?.joinToString("") { run ->
                            run.takeIf { run.isJsonObject }?.asJsonObject?.get("text")?.asString ?: ""
                        } ?: ""
                    artists.add(OnlineArtist(
                        browseId = browseId,
                        title = title,
                        thumbnailUrl = thumbnail,
                        subscriberCount = subtitle
                    ))
                } catch (_: Exception) {}
            } else if (item.has("musicResponsiveListItemRenderer")) {
                val listItem = item.getAsJsonObject("musicResponsiveListItemRenderer")
                try {
                    val title = listItem.path("flexColumns.0.musicResponsiveListItemFlexColumnRenderer.text.runs.0.text")?.asString ?: return@forEach
                    val browseId = listItem.path("navigationEndpoint.browseEndpoint.browseId")?.asString
                        ?: listItem.path("flexColumns.0.musicResponsiveListItemFlexColumnRenderer.text.runs.0.navigationEndpoint.browseEndpoint.browseId")?.asString ?: return@forEach
                    val thumbnail = listItem.path("thumbnail.musicThumbnailRenderer.thumbnail.thumbnails")
                        ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
                    artists.add(OnlineArtist(
                        browseId = browseId,
                        title = title,
                        thumbnailUrl = thumbnail,
                        subscriberCount = ""
                    ))
                } catch (_: Exception) {}
            }
        }
        return artists
    }

    fun parseLibraryAlbums(json: JsonObject): List<OnlineAlbum> {
        val albums = mutableListOf<OnlineAlbum>()
        try {
            val items = json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.gridRenderer.items")?.asJsonArray
                ?: json.path("contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.gridRenderer.items")?.asJsonArray
                ?: json.path("contents.sectionListRenderer.contents.0.gridRenderer.items")?.asJsonArray
                ?: json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.musicGridRenderer.items")?.asJsonArray
                ?: json.path("contents.sectionListRenderer.contents.0.musicGridRenderer.items")?.asJsonArray
                ?: json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.musicShelfRenderer.contents")?.asJsonArray
                ?: json.path("contents.sectionListRenderer.contents.0.musicShelfRenderer.contents")?.asJsonArray

            if (items != null) {
                return parseLibraryAlbumsList(items)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing library albums", e)
        }
        return albums
    }

    fun parseLibraryAlbumsList(items: JsonArray): List<OnlineAlbum> {
        val albums = mutableListOf<OnlineAlbum>()
        items.forEach { itemObj ->
            val item = itemObj.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            if (item.has("musicTwoRowItemRenderer")) {
                val twoRow = item.getAsJsonObject("musicTwoRowItemRenderer")
                try {
                    val title = twoRow.path("title").textValue() ?: return@forEach
                    val thumbnail = twoRow.path("thumbnailRenderer.musicThumbnailRenderer.thumbnail.thumbnails")
                        ?.asJsonArray?.lastOrNull()?.path("url").textValue()
                    val browseId = twoRow.path("navigationEndpoint.browseEndpoint.browseId").textValue() ?: return@forEach
                    val subtitle = twoRow.path("subtitle").textValue().orEmpty()
                    albums.add(OnlineAlbum(
                        browseId = browseId,
                        title = title,
                        artists = MusicByline.from(twoRow),
                        thumbnailUrl = thumbnail,
                        year = subtitle.split(" • ").lastOrNull()?.toIntOrNull()
                    ))
                } catch (_: Exception) {}
            } else if (item.has("musicResponsiveListItemRenderer")) {
                val listItem = item.getAsJsonObject("musicResponsiveListItemRenderer")
                try {
                    val title = listItem.path("flexColumns.0.musicResponsiveListItemFlexColumnRenderer.text").textValue() ?: return@forEach
                    val browseId = listItem.path("navigationEndpoint.browseEndpoint.browseId")?.asString
                        ?: listItem.path("flexColumns.0.musicResponsiveListItemFlexColumnRenderer.text.runs.0.navigationEndpoint.browseEndpoint.browseId")?.asString ?: return@forEach
                    val thumbnail = listItem.path("thumbnail.musicThumbnailRenderer.thumbnail.thumbnails")
                        ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
                    albums.add(OnlineAlbum(
                        browseId = browseId,
                        title = title,
                        artists = MusicByline.from(listItem),
                        thumbnailUrl = thumbnail,
                        year = null
                    ))
                } catch (_: Exception) {}
            }
        }
        return albums
    }

    fun extractLibraryContinuation(json: JsonObject): String? {
        val prefix = "contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0."
        val prefix2 = "contents.sectionListRenderer.contents.0."
        
        return json.path(prefix + "gridRenderer.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path(prefix + "musicGridRenderer.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path(prefix + "musicShelfRenderer.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path(prefix2 + "gridRenderer.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path(prefix2 + "musicGridRenderer.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path(prefix2 + "musicShelfRenderer.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path("contents.twoColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents.0.gridRenderer.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path("contents.twoColumnBrowseResultsRenderer.secondaryContents.sectionListRenderer.contents.0.musicPlaylistShelfRenderer.continuations.0.nextContinuationData.continuation")?.asString
    }

    fun extractContinuationItemsAndNextToken(json: JsonObject): Pair<JsonArray?, String?> {
        val commands = json.getAsJsonArray("onResponseReceivedActions") ?: json.getAsJsonArray("onResponseReceivedEndpoints")
        val commandRows = commands?.firstNotNullOfOrNull { action ->
            (action.path("appendContinuationItemsAction.continuationItems")
                ?: action.path("reloadContinuationItemsCommand.continuationItems"))?.asJsonArray
        }
        val gridItems = commandRows ?: json.path("continuationContents.gridContinuation.items")?.asJsonArray
            ?: json.path("continuationContents.musicGridContinuation.items")?.asJsonArray
            ?: json.path("continuationContents.musicShelfContinuation.contents")?.asJsonArray
            ?: json.path("continuationContents.musicPlaylistShelfContinuation.contents")?.asJsonArray
            ?: json.path("continuationContents.musicPlaylistShelfContinuation.items")?.asJsonArray
            ?: json.path("continuationContents.sectionListContinuation.contents")?.asJsonArray
            
        val nextToken = gridItems?.lastOrNull().path("continuationItemRenderer.continuationEndpoint.continuationCommand.token")?.asString
            ?: json.path("continuationContents.gridContinuation.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path("continuationContents.musicGridContinuation.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path("continuationContents.musicShelfContinuation.continuations.0.nextContinuationData.continuation")?.asString
            ?: json.path("continuationContents.musicPlaylistShelfContinuation.continuations.0.nextContinuationData.continuation")?.asString
            
        val shelf = json.path("continuationContents.musicPlaylistShelfContinuation")
            ?: json.path("continuationContents.musicShelfContinuation")
            ?: json.path("continuationContents.sectionListContinuation")
        return Pair(gridItems, nextToken ?: continuationToken(shelf, gridItems))
    }

    // ========== Utility ==========

    private fun parseThumbnail(renderer: JsonObject): String? {
        val url = renderer.path("thumbnail.musicThumbnailRenderer.thumbnail.thumbnails")
            ?.asJsonArray?.lastOrNull()?.asJsonObject?.get("url")?.asString
        return getHighResThumbnailUrl(url)
    }

    /**
     * Replaces YouTube's low-resolution url parameters with high-resolution parameters (1080p)
     */
    fun getHighResThumbnailUrl(url: String?): String? {
        if (url == null) return null

        var finalUrl = url
        if (finalUrl.startsWith("//")) {
            finalUrl = "https:$finalUrl"
        }

        val prefs = try {
            com.lumen.audio.LumenApplication.instance.getSharedPreferences("AppSettings", android.content.Context.MODE_PRIVATE)
        } catch (e: Exception) { null }
        val dataSaver = prefs?.getBoolean("data_saver", false) ?: false

        val targetRes = if (dataSaver) "=w540-h540" else "=w1080-h1080"

        // YouTube music album covers usually have a pattern like: =w120-h120-l90-rj
        // We replace any =w... block with =w1080-h1080 or =w540-h540
        if (finalUrl.contains("=w") && finalUrl.contains("-h")) {
            return finalUrl.replace(Regex("=w\\d+-h\\d+"), targetRes)
        }
        
        // Account avatars usually have a pattern like: =s88-c-k-c0x00...
        // We replace any =s88 or =s\d+ with =s1080
        if (finalUrl.contains("=s")) {
            val targetSquareRes = if (dataSaver) "=s540" else "=s1080"
            return finalUrl.replace(Regex("=s\\d+"), targetSquareRes)
        }

        // For ytimg.com video thumbnails, maxresdefault.jpg often 404s if the video isn't 720p+.
        // hqdefault.jpg (480x360) is guaranteed to exist.
        val targetHqRes = "hqdefault.jpg"

        if (finalUrl.contains("sqdefault.jpg")) return finalUrl.replace("sqdefault.jpg", targetHqRes)
        if (finalUrl.contains("mqdefault.jpg")) return finalUrl.replace("mqdefault.jpg", targetHqRes)

        return finalUrl
    }

    /** Parse duration string like "3:45" to milliseconds */
    private fun parseDuration(duration: String?): Long {
        if (duration == null) return 0
        return try {
            val parts = duration.split(":")
            when (parts.size) {
                2 -> (parts[0].toLong() * 60 + parts[1].toLong()) * 1000
                3 -> (parts[0].toLong() * 3600 + parts[1].toLong() * 60 + parts[2].toLong()) * 1000
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }

    private fun parseQueryString(query: String): Map<String, String> {
        return try {
            query.split("&").mapNotNull { pairStr ->
                val pair = pairStr.split("=", limit = 2)
                if (pair.size == 2) {
                    val key = java.net.URLDecoder.decode(pair[0], "UTF-8")
                    val value = java.net.URLDecoder.decode(pair[1], "UTF-8")
                    key to value
                } else null
            }.toMap()
        } catch (_: Exception) { emptyMap() }
    }
}

// ========== JSON Navigation Extension ==========

// High-performance statically allocated cache to eliminate thousands of string splits and GC sweeps per parse cycle
private val jsonPathCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

fun JsonElement?.path(path: String): JsonElement? {
    if (this == null) return null
    var current: JsonElement? = this
    
    // Atomically fetch pre-digested path fragments (Instant retrieval, 0 garbage generated)
    val keys = jsonPathCache.computeIfAbsent(path) { it.split(".") }
    
    for (key in keys) {
        if (current == null) return null
        current = when {
            current.isJsonObject -> current.asJsonObject.get(key)
            current.isJsonArray -> {
                val index = key.toIntOrNull()
                if (index != null) current.asJsonArray.getOrNull(index)
                else null
            }
            else -> null
        }
    }
    return current?.takeUnless { it.isJsonNull }
}

/** Safe getOrNull for JsonArray */
fun JsonArray.getOrNull(index: Int): JsonElement? {
    return if (index in 0 until size()) get(index) else null
}

internal fun hasExplicitBadge(renderer: JsonObject): Boolean {
    val standardBadges = listOf("badges", "subtitleBadges").any { key ->
        val badges = renderer.get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return@any false
        badges.any { badge ->
            val content = badge.path("musicInlineBadgeRenderer") ?: badge.path("metadataBadgeRenderer")
            content.path("icon.iconType")?.asString?.contains("EXPLICIT", ignoreCase = true) == true ||
                content.path("accessibility.accessibilityData.label")?.asString?.equals("Explicit", ignoreCase = true) == true ||
                content.path("accessibilityData.label")?.asString?.equals("Explicit", ignoreCase = true) == true
        }
    }
    if (standardBadges) return true
    val inlineBadges = renderer.get("musicInlineBadges")?.takeIf { it.isJsonArray }?.asJsonArray ?: return false
    return inlineBadges.any { badge ->
        badge.path("iconName")?.asString?.contains("explicit", ignoreCase = true) == true ||
            badge.path("accessibilityData.label")?.asString?.equals("Explicit", ignoreCase = true) == true
    }
}
