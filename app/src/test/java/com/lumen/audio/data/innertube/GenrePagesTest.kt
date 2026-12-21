package com.lumen.audio.data.innertube

import com.google.gson.JsonParser
import com.lumen.audio.data.personalization.ContentFilterState
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class GenrePagesTest {
    private val filter = ContentFilterState()
    private val category = GenreCategory("Moods", "Détente", "FEmusic_category", "relax", null, null)

    private fun response(sections: String) = JsonParser.parseString("""
        {"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{
            "sectionListRenderer":{"contents":[$sections]}
        }}}]}}}
    """).asJsonObject

    private fun playlist(url: String) = """
        {"musicTwoRowItemRenderer":{
            "title":{"runs":[{"text":"Playlist"}]},
            "navigationEndpoint":{"browseEndpoint":{"browseId":"VLplaylist"}},
            "thumbnailRenderer":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"$url"}]}}}
        }}
    """

    @Test fun keepsGridAndCarouselImagesAndDistinguishesCategoriesByParams() {
        val categories = parseGenreCategories(response("""
            {"gridRenderer":{"header":{"gridHeaderRenderer":{"title":{"simpleText":"Moods"}}},
                "items":[{"musicNavigationButtonRenderer":{
                    "buttonText":{"runs":[{"text":"Détente"}]},
                    "clickCommand":{"browseEndpoint":{"browseId":"FEmusic_category","params":"relax"}},
                    "solid":{"leftStripeColor":4294901760},
                    "solidColorBackgroundAndImageRenderer":{"image":{"musicThumbnailRenderer":{
                        "thumbnail":{"thumbnails":[{"url":"small"},{"url":"large"},{"url":" "}]}
                    }}}
                }}]}},
            {"musicCarouselShelfRenderer":{"contents":[{"musicNavigationButtonRenderer":{
                "buttonText":{"simpleText":"Focus"},
                "clickCommand":{"browseEndpoint":{"browseId":"FEmusic_category","params":"focus"}},
                "solidColorBackgroundAndImageRenderer":{"solidColor":{"color":255}},
                "icon":{"thumbnails":[{"url":"focus-cover"}]}
            }},{"musicNavigationButtonRenderer":{
                "buttonText":{"simpleText":"Duplicate"},
                "clickCommand":{"browseEndpoint":{"browseId":"FEmusic_category","params":"relax"}}
            }}]}}
        """))
        assertEquals(2, categories.size)
        assertEquals(category.copy(stripeColor = 4294901760L, thumbnailUrl = "large"), categories.first())
        assertEquals("focus-cover", categories.last().thumbnailUrl)
        assertEquals(255L, categories.last().stripeColor)
    }

    @Test fun sharesTheFirstUsableCoverWithTheDetailPageAndResetsOnAccountChange() = runBlocking {
        val requests = mutableListOf<Pair<String, String?>>()
        val pages = GenrePages(this) { id, params ->
            requests.add(id to params)
            response("""
                {"musicCarouselShelfRenderer":{
                    "header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Featured"}]}}},
                    "contents":[${playlist(" ")}, ${playlist("https://images/$params")}, ${playlist("later")}]
                }}
            """)
        }
        val preview = async { pages.artwork(category, filter) }
        val detail = async { pages.load(category.id, category.params) }
        assertEquals("https://images/relax", preview.await())
        assertEquals(preview.await(), detail.await().sections.firstGenreArtwork())
        assertEquals("https://images/focus", pages.artwork(category.copy(params = "focus"), filter))
        assertEquals(preview.await(), pages.artwork(category, filter))
        assertEquals(listOf("relax", "focus"), requests.map { it.second })
        pages.clear()
        pages.artwork(category, filter)
        assertEquals(3, requests.size)
    }

    @Test fun offlineAndFailedLookupsLeaveFallbackIntactAndCanRetryWithAGrid() = runBlocking {
        supervisorScope {
            var calls = 0
            val pages = GenrePages(this) { _, _ ->
                if (++calls == 1) throw IOException("offline")
                response("""{"gridRenderer":{"items":[${playlist("https://images/cover")}]}}""")
            }
            assertNull(pages.artwork(category, filter.copy(offlineOnlyMode = true)))
            assertEquals(0, calls)
            assertNull(pages.artwork(category, filter))
            assertEquals("https://images/cover", pages.artwork(category, filter))
            assertEquals(2, calls)
        }
    }
}
