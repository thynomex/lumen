package com.lumen.audio.data.innertube

import com.google.gson.JsonParser
import com.lumen.audio.ui.explore.prioritizeSpotify
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ExploreParityTest {
    private val track = OnlineSong("video", "Track", "Artist")

    @Test fun providerOrderUsesPreferenceOnlyWhenAccountStatusMatches() {
        assertTrue(prioritizeSpotify("yt", false, true))
        assertFalse(prioritizeSpotify("spotify", true, false))
        assertTrue(prioritizeSpotify("spotify", true, true))
        assertFalse(prioritizeSpotify("Favorite albums", false, false))
    }

    @Test fun communityRadioSeedsEntityInsteadOfPlayingItsFirstTrack() {
        assertEquals("video" to "RDAMVMvideo", communityRadio(SearchItem.Song(track)))
        assertEquals(null to "RDAMPRUCabc", communityRadio(SearchItem.Artist(OnlineArtist("UCabc", "Artist"))))
        assertEquals(null to "RDAMPLpl", communityRadio(SearchItem.Playlist(OnlinePlaylist("VLpl", "Playlist"))))
        val album = OnlineAlbum("album", "playlist", "Album", emptyList())
        assertEquals(null to "RDAMPLplaylist", communityRadio(SearchItem.Album(album)))
        assertEquals(null to "RDAMPLalbum", communityRadio(SearchItem.Album(album.copy(playlistId = null))))
    }

    @Test fun localSongSaveRecognizesFavoritesAsTheLikedSongsPlaylist() {
        assertTrue(isLikedSongsPlaylistTitle("Liked Songs"))
        assertTrue(isLikedSongsPlaylistTitle("favorites"))
        assertFalse(isLikedSongsPlaylistTitle("Favorite albums"))
    }

    @Test fun localArtistSaveUsesOnlyTheFirstSongsOrPopularSection() {
        val albumSong = OnlineSong("album", "Album track", "Artist")
        val popularSong = OnlineSong("popular", "Popular track", "Artist")
        val laterSong = OnlineSong("later", "Later song", "Artist")
        val sections = listOf(
            HomeSection("Albums", listOf(SearchItem.Song(albumSong))),
            HomeSection("Popular tracks", listOf(SearchItem.Song(popularSong))),
            HomeSection("Songs", listOf(SearchItem.Song(laterSong)))
        )

        assertEquals(listOf(popularSong), preferredArtistSongs(sections))
        assertEquals(listOf(laterSong), preferredArtistSongs(sections.drop(2)))
    }

    @Test fun homeKeepsNestedShelvesGridsCardsAndMultirowItems() {
        val item = """{"musicMultiRowListItemRenderer":{"title":{"simpleText":"Song"},"onTap":{"watchEndpoint":{"videoId":"id"}}}}"""
        val album = """{"musicTwoRowItemRenderer":{"title":{"simpleText":"Release"},"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb1"}}}}"""
        val json = JsonParser.parseString("""
            {"contents":{"sectionListRenderer":{"contents":[
                {"itemSectionRenderer":{"contents":[
                    {"musicShelfRenderer":{"title":{"simpleText":"Songs"},"contents":[$item]}},
                    {"musicImmersiveCarouselShelfRenderer":{"header":{"musicImmersiveCarouselShelfHeaderRenderer":{"title":{"simpleText":"Latest"}}},"contents":[$album]}}
                ]}},
                {"gridRenderer":{"items":[$item]}},
                {"musicCardShelfRenderer":{"title":{"simpleText":"Artist"},"onTap":{"browseEndpoint":{"browseId":"UC123"}}}}
            ]}}}
        """).asJsonObject
        val sections = InnerTubeParser.parseHomePage(json).sections
        assertEquals(listOf("Songs", "Latest", "Featured", "Artist"), sections.map { it.title })
        assertTrue(sections[0].items.single() is SearchItem.Song)
        assertTrue(sections[1].items.single() is SearchItem.Album)
        assertTrue(sections[3].items.single() is SearchItem.Artist)
    }

    @Test fun categoryFailureFallsBackToSearchOnlyForOpenedCategory() = runTest {
        supervisorScope {
            val pages = GenrePages(this) { _, _ -> throw IOException("unavailable") }
            val queries = mutableListOf<String>()
            val page = pages.openCategory("charts", null, "Charts") { query, filter ->
                queries += query
                Result.success(SearchResult(if (filter == SearchFilter.SONGS) listOf(SearchItem.Song(track)) else emptyList()))
            }
            assertEquals(3, queries.size)
            assertEquals("Charts · Tracks", page.sections.single().title)
        }
    }

    @Test fun pagerRetriesKeepsDuplicatesStopsAtCyclesAndPublishesPages() = runTest {
        val initial = PlaylistPage(OnlinePlaylist("list", "Queue"), listOf(track), "first")
        val calls = mutableListOf<String>()
        val sizes = mutableListOf<Int>()
        val result = loadPlaylistPages(initial, { token ->
            calls += token
            if (calls.size == 1) throw IOException()
            listOf(track) to if (token == "first") "second" else "first"
        }) { sizes += it.songs.size }
        assertEquals(listOf("first", "first", "second"), calls)
        assertEquals(listOf(2, 3), sizes)
        assertEquals(listOf(track, track, track), result.songs)
        assertNull(result.continuation)
    }

    @Test fun alternateContinuationShapesAreRecognized() {
        val root = JsonParser.parseString("""{"continuations":[{},{"reloadContinuationData":{"continuation":"reload"}}]}""")
        assertEquals("reload", continuationToken(root, null))
        val command = JsonParser.parseString("""
            {"onResponseReceivedEndpoints":[{"reloadContinuationItemsCommand":{"continuationItems":[
              {"continuationItemRenderer":{"continuationEndpoint":{"browseContinuationEndpoint":{"continuation":"nested"}}}},{}
            ]}}]}
        """).asJsonObject
        assertEquals("nested", InnerTubeParser.extractContinuationItemsAndNextToken(command).second)
    }
}
