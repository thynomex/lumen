package com.lumen.audio.data.innertube

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InnerTubeArtistCreditTest {
    private fun json(value: String) = JsonParser.parseString(value).asJsonObject

    private fun linked(name: String, id: String) =
        """{"text":"$name","navigationEndpoint":{"browseEndpoint":{"browseId":"$id"}}}"""

    private fun runs(vararg values: String) = """{"runs":[${values.joinToString(",")}]}"""

    private fun simple(text: String) = """{"simpleText":"$text"}"""

    private fun columns(vararg values: String) = values.joinToString(",") {
        """{"musicResponsiveListItemFlexColumnRenderer":{"text":$it}}"""
    }

    private fun songRow(vararg creditColumns: String) = """
        {"musicResponsiveListItemRenderer":{
          "playlistItemData":{"videoId":"track"},
          "flexColumns":[${columns(simple("Track"), *creditColumns)}]
        }}
    """.trimIndent()

    private fun song(row: String) = (InnerTubeParser.parseSearchItem(json(row)) as SearchItem.Song).song

    @Test fun artistLinksInLaterColumnsBeatAlbumMetadataAndKeepAllPerformers() {
        val track = song(songRow(
            runs(linked("The Album", "MPRE123")),
            simple("3:54"),
            runs(linked("Lead", "UC1"), """{"text":" & "}""", linked("Guest", "UC2"))
        ))
        assertEquals("Lead, Guest", track.artist)
        assertEquals("UC1", track.artistId)
        assertEquals("The Album", track.albumName)
        assertEquals(234_000L, track.durationMs)
    }

    @Test fun placeholdersLabelsAlbumLinksAndStatisticsNeverBecomeTheTrackArtist() {
        val metadata = listOf(
            simple("Song • 2:22 • 100K views"), simple(" unknown ARTIST • Album title"),
            simple("Album • 2023 • 11 tracks"), runs(linked("Another album", "MPRE12")),
            simple("Compilation • Various Artists • Album title"), runs(linked("Various Artists", "UCcompilation"))
        )
        for (byline in metadata) {
            val track = song(songRow(byline))
            assertEquals("", track.artist)
            assertNull(track.artistId)
        }
        assertEquals("Singer", song(songRow(simple("Song • Singer • 2:22"))).artist)
    }

    @Test fun topResultAndTwoRowCarouselUseTheArtistLinkEvenAfterAnAlbumLink() {
        val subtitle = runs(linked("Album", "MPRE1"), """{"text":" • "}""", linked("Singer", "UC1"))
        val response = json("""
            {"contents":{"sectionListRenderer":{"contents":[
              {"musicCardShelfRenderer":{
                "title":{"runs":[{"text":"Card","navigationEndpoint":{"watchEndpoint":{"videoId":"a"}}}]},
                "subtitle":$subtitle
              }},
              {"musicShelfRenderer":{"contents":[{"musicTwoRowItemRenderer":{
                "title":{"simpleText":"Two row"},"navigationEndpoint":{"watchEndpoint":{"videoId":"b"}},
                "subtitle":$subtitle
              }}]}}
            ]}}}
        """)
        val tracks = InnerTubeParser.parseSearchResponse(response).items.map { (it as SearchItem.Song).song }
        assertEquals(listOf("a", "b"), tracks.map { it.videoId })
        assertEquals(listOf("Singer", "Singer"), tracks.map { it.artist })
        assertEquals(listOf("UC1", "UC1"), tracks.map { it.artistId })
    }

    private fun album(headerCredit: String, vararg rows: String): AlbumPage {
        val response = json("""
            {"contents":{"twoColumnBrowseResultsRenderer":{
              "tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{
                "musicResponsiveHeaderRenderer":{"title":{"simpleText":"Album"},"straplineTextOne":$headerCredit}
              }]}}}}],
              "secondaryContents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[${rows.joinToString(",")}]}}]}}
            }}}
        """)
        return InnerTubeParser.parseAlbumPage(response, "album")!!
    }

    @Test fun onlyMissingTrackArtistsInheritTheSingleAlbumCreditIncludingItsId() {
        val page = album(runs(linked("Album Artist", "UC1")),
            songRow(), songRow(simple(" Unknown ARTIST ")), songRow(runs(linked("Guest", "UC2"))))
        assertEquals(listOf("Album Artist", "Album Artist", "Guest"), page.songs.map { it.artist })
        assertEquals(listOf("UC1", "UC1", "UC2"), page.songs.map { it.artistId })
    }

    @Test fun compilationsAndMultipleHeaderArtistsDoNotGiveEveryTrackTheSameArtist() {
        val credits = listOf(
            runs(linked("A", "UC1"), """{"text":" & "}""", linked("B", "UC2")),
            runs("""{"text":"A"}""", """{"text":" & "}""", """{"text":"B"}"""),
            simple("Various Artists"), simple("First and Second"), simple(" unknown artist ")
        )
        for (header in credits) assertEquals("", album(header, songRow()).songs.single().artist)
        assertEquals("Various Artists", album(simple("Compilation • Various Artists"), songRow()).album.artists.single().name)
    }

    @Test fun anUnlinkedTitleAndCompilationBylineCannotMaskAnActualPerformer() {
        val row = songRow().replace("Track", "Song")
        assertEquals("", song(row).artist)
        val renderer = json(row).getAsJsonObject("musicResponsiveListItemRenderer")
        renderer.add("longBylineText", json(simple("Various Artists")))
        renderer.add("shortBylineText", json(simple("Actual Performer")))
        assertEquals("Actual Performer", MusicByline.from(renderer, track = true).creditText())
    }

    @Test fun libraryAlbumCardsReadCreditsFromResponsiveAndTwoRowLayouts() {
        val laterColumn = columns(simple("First"), simple("2024"), runs(linked("One", "UCone")))
        val items = JsonParser.parseString("""
            [
              {"musicResponsiveListItemRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"MPRE1"}},
                "flexColumns":[$laterColumn]}},
              {"musicTwoRowItemRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"MPRE2"}},
                "title":{"simpleText":"Second"},"subtitle":{"simpleText":"Album • Two • 2023"}}}
            ]
        """).asJsonArray
        val cards = InnerTubeParser.parseLibraryAlbumsList(items)
        assertEquals(listOf(OnlineArtistRef("One", "UCone"), OnlineArtistRef("Two")), cards.map { it.artists.single() })
    }

    @Test fun radioAndRelatedQueueRowsReadLongBylinesAndSimpleText() {
        val linked = runs(linked("Featured", "UCfeat"), """{"text":" • "}""", linked("Album", "MPRE1"))
        val response = json("""
            {"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":{
              "tabs":[{"tabRenderer":{"content":{"musicQueueRenderer":{"content":{"playlistPanelRenderer":{"contents":[
                {"playlistPanelVideoRenderer":{"videoId":"a","title":{"simpleText":"A"},"lengthText":{"simpleText":"3:11"},
                  "shortBylineText":{"simpleText":" Unknown Artist "},"longBylineText":$linked}},
                {"playlistPanelVideoWrapperRenderer":{"primaryRenderer":{"playlistPanelVideoRenderer":{
                  "videoId":"b","title":{"runs":[{"text":"B"}]},"longBylineText":{"simpleText":"Artist Two • Album"}}}}}
              ]}}}}}}]
            }}}}}
        """)
        val songs = InnerTubeParser.parseQueueSongs(response)
        assertEquals(listOf("Featured", "Artist Two"), songs.map { it.artist })
        assertEquals("UCfeat", songs.first().artistId)
        assertEquals(191_000L, songs.first().durationMs)
    }

    @Test fun artistHeadersReadSimpleTextTitlesOrRecoverTheNameFromTheirByline() {
        fun page(header: String) = InnerTubeParser.parseArtistPage(
            json("""{"header":{"musicVisualHeaderRenderer":$header}}"""), "channel")
        val named = page("""{"title":{"simpleText":"Artist Name"},"subtitle":{"simpleText":"2M subscribers"}}""")
        assertEquals("Artist Name", named.artist.title)
        assertEquals("2M subscribers", named.artist.subscriberCount)
        val missing = page("""{"title":null,"longBylineText":{"simpleText":"Recovered"}}""")
        assertEquals("Recovered", missing.artist.title)
    }
}
