package com.lumen.audio.data.innertube

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.lumen.audio.data.personalization.ContentFilterState
import com.lumen.audio.data.personalization.ContentFilterStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val MOODS_AND_GENRES = "FEmusic_moods_and_genres"

internal data class GenreCategory(
    val group: String,
    val title: String,
    val id: String,
    val params: String?,
    val stripeColor: Long?,
    val thumbnailUrl: String?
)

internal data class GenrePage(
    val categories: List<GenreCategory> = emptyList(),
    val sections: List<HomeSection> = emptyList()
)

/** Cards and their detail screens share parsed pages, never the raw browse responses. */
internal class GenrePages(
    scope: CoroutineScope,
    private val browse: suspend (String, String?) -> JsonObject = { id, params -> InnerTubeClient.browse(id, params) }
) {
    private val artworkSlots = Semaphore(4)
    private val pages = StreamRequestCache<Pair<String, String?>, GenrePage>(
        scope = scope,
        maxEntries = 48,
        expiresAt = { page, now ->
            if (page.categories.isEmpty() && page.sections.isEmpty()) now else now + 5 * 60_000L
        }
    )

    suspend fun load(id: String, params: String?): GenrePage = checkNotNull(pages.get(id to params) {
        withContext(Dispatchers.IO) {
            val json = browse(id, params)
            if (id == MOODS_AND_GENRES && params == null) {
                GenrePage(categories = parseGenreCategories(json))
            } else {
                val sections = InnerTubeParser.parseHomePage(json).sections
                    .ifEmpty { listOfNotNull(InnerTubeParser.parseSectionPage(json)) }
                GenrePage(sections = sections)
            }
        }
    })

    // Only a user-opened category may issue fallback searches. Thumbnail previews use browse alone.
    suspend fun openCategory(
        id: String, params: String?, title: String,
        search: suspend (String, SearchFilter) -> Result<SearchResult> = { query, filter -> YouTubeMusic.search(query, filter) }
    ): GenrePage {
        if (id == MOODS_AND_GENRES && params == null) return load(id, params)
        val result = try {
            load(id, params)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (result != null && result.sections.any { it.items.isNotEmpty() }) return result
        val queries = when (title.lowercase()) {
            "charts" -> listOf("Top 100 Charts", "Top 50 Trending", "Top Hit Albums")
            "podcasts" -> listOf("Popular Podcasts", "Podcast Episodes", "Top Shows")
            "new releases" -> listOf("New Music Friday", "Latest Singles", "New Album Releases")
            else -> List(3) { title }
        }
        val groups = listOf(SearchFilter.PLAYLISTS to "Playlists", SearchFilter.SONGS to "Tracks", SearchFilter.ALBUMS to "Albums")
        val fallback = coroutineScope {
            groups.mapIndexed { index, (filter, label) ->
                async {
                    val found = try {
                        search(queries[index], filter).getOrThrow().items
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (found.isEmpty()) null else HomeSection("$title · $label", found.take(20))
                }
            }.awaitAll().filterNotNull()
        }
        if (result == null && fallback.isEmpty()) error("Category unavailable")
        return GenrePage(sections = fallback)
    }

    suspend fun artwork(category: GenreCategory, filter: ContentFilterState): String? {
        if (filter.offlineOnlyMode) return null
        return try {
            artworkSlots.withPermit {
                withTimeoutOrNull(15_000L) {
                    val page = load(category.id, category.params)
                    ContentFilterStore.filterHomeSections(page.sections, filter).firstGenreArtwork()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed preview must not replace the button's artwork or fail the grid.
            null
        }
    }

    fun clear() = pages.clear()
}

private val buttonThumbnailPaths = listOf(
    "solidColorBackgroundAndImageRenderer.image.musicThumbnailRenderer.thumbnail.thumbnails",
    "solidColorBackgroundAndImageRenderer.image.thumbnail.thumbnails",
    "solidColorBackgroundAndImageRenderer.thumbnail.musicThumbnailRenderer.thumbnail.thumbnails",
    "thumbnail.musicThumbnailRenderer.thumbnail.thumbnails",
    "thumbnail.thumbnails",
    "icon.thumbnails"
)

private fun JsonElement.buttonArtwork(): String? = buttonThumbnailPaths.firstNotNullOfOrNull { field ->
    path(field)?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { it.path("url").textValue() }?.lastOrNull()
}

internal fun parseGenreCategories(json: JsonObject): List<GenreCategory> = buildList {
    val contents = json.path("contents.singleColumnBrowseResultsRenderer.tabs.0.tabRenderer.content.sectionListRenderer.contents")
    for (section in contents?.takeIf { it.isJsonArray }?.asJsonArray ?: return@buildList) {
        val group = section.path("gridRenderer.header.gridHeaderRenderer.title").textValue()
            ?: section.path("musicCarouselShelfRenderer.header.musicCarouselShelfBasicHeaderRenderer.title").textValue()
            ?: "Categories"
        val items = section.path("gridRenderer.items") ?: section.path("musicCarouselShelfRenderer.contents")
        for (item in items?.takeIf { it.isJsonArray }?.asJsonArray ?: continue) {
            val button = item.path("musicNavigationButtonRenderer") ?: continue
            val title = button.path("buttonText").textValue() ?: continue
            val endpoint = button.path("clickCommand.browseEndpoint")
            val id = endpoint.path("browseId").textValue() ?: continue
            val background = button.path("solidColorBackgroundAndImageRenderer")
            val color = button.path("solid.leftStripeColor") ?: background.path("color.color")
                ?: background.path("solidColor.color") ?: background.path("solidColor")
            add(GenreCategory(
                group, title, id, endpoint.path("params").textValue(),
                color.textValue()?.toLongOrNull(), button.buttonArtwork()
            ))
        }
    }
}.distinctBy { it.id to it.params }

internal fun List<HomeSection>.firstGenreArtwork(): String? = firstNotNullOfOrNull { section ->
    section.items.firstNotNullOfOrNull { it.thumbnailUrlOrNull()?.trim()?.takeIf(String::isNotEmpty) }
}

internal fun SearchItem.thumbnailUrlOrNull(): String? = when (this) {
    is SearchItem.Song -> song.thumbnailUrl
    is SearchItem.Album -> album.thumbnailUrl
    is SearchItem.Artist -> artist.thumbnailUrl
    is SearchItem.Playlist -> playlist.thumbnailUrl
}
