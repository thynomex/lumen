package com.lumen.audio.data.innertube

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class ReleaseSearchParserTest {
    @Test fun topResultUsesTheCardEndpointAndItsExplicitRating() {
        val json = JsonParser.parseString("""
            {"contents":{"sectionListRenderer":{"contents":[{"musicCardShelfRenderer":{
              "title":{"runs":[{"text":"Test Song","navigationEndpoint":{"watchEndpoint":{"videoId":"test-video"}}}]},
              "subtitle":{"runs":[{"text":"Song • Artist"}]},
              "badges":[{"musicInlineBadgeRenderer":{"icon":{"iconType":"MUSIC_EXPLICIT_BADGE"}}}]
            }}]}}}
        """).asJsonObject
        val only = InnerTubeParser.parseSearchResponse(json).items.single() as SearchItem.Song
        assertTrue(only.topResult)
        assertTrue(only.song.isExplicit)
        assertEquals("test-video", only.song.videoId)
        assertEquals("Artist", only.song.artist)
    }

    @Test fun playlistOnlyEndpointsKeepTheOccurrenceIdAndFixedColumnDuration() {
        val row = JsonParser.parseString("""
            {"musicResponsiveListItemRenderer":{
                "playlistItemData":{"videoId":"repeated","playlistSetVideoId":"occurrence-two"},
                "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Track"}]}}}],
                "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"3:45"}]}}}]
            }}
        """).asJsonObject
        val song = (InnerTubeParser.parseSearchItem(row) as SearchItem.Song).song
        assertEquals("occurrence-two", song.setVideoId)
        assertEquals(225000L, song.durationMs)
    }

    @Test fun androidMusicAllSearchPromotesOfficialSongDefersUndercardAndFiltersNonMusic() {
        val json = JsonParser.parseString("""
            {"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
              {"itemSectionRenderer":{"contents":[{"elementRenderer":{"newElement":{"type":{"componentType":{"model":{
                "musicTopResultCardShelfModel":{"shelfData":{
                  "undercardHeader":{"content":"MORE FROM YOUTUBE"},
                  "cardItems":[
                    {"headerData":{
                      "title":"Hello (Official Music Video)",
                      "subtitle":"Video • Adele • 6:07",
                      "thumbnail":{"image":{"sources":[{"url":"https://i.ytimg.com/vi/vid-mv/hqdefault.jpg"}]}},
                      "onTap":{"innertubeCommand":{"watchEndpoint":{"videoId":"vid-mv"}}}
                    }},
                    {"listItemData":{
                      "title":"Adele - Hello (Slowed + Reverb)",
                      "subtitle":"Remix Channel • 5:40",
                      "onTap":{"innertubeCommand":{"watchEndpoint":{"videoId":"vid-slowed"}}}
                    }}
                  ]
                }}
              }}}}}}]}},
              {"itemSectionRenderer":{"contents":[{"elementRenderer":{"newElement":{"type":{"componentType":{"model":{
                "musicListItemWrapperModel":{"musicListItemData":{
                  "title":"Hello",
                  "subtitle":"Song • Adele",
                  "musicInlineBadges":[{"iconName":"yt_fill_explicit_vd_theme_24"}],
                  "thumbnail":{"image":{"sources":[{"url":"https://yt3.googleusercontent.com/art=w120-h120-l90-rj"}]}},
                  "onTap":{"innertubeCommand":{"watchEndpoint":{"videoId":"vid-studio"}}},
                  "menuCommand":{"innertubeCommand":{"menuEndpoint":{"menu":{"menuRenderer":{"items":[
                    {"menuNavigationItemRenderer":{"navigationEndpoint":{"browseEndpoint":{
                      "browseId":"UCadele","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}
                    }}}},
                    {"menuNavigationItemRenderer":{"navigationEndpoint":{"browseEndpoint":{
                      "browseId":"MPRE25","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}
                    }}}}
                  ]}}}}}
                }}
              }}}}}}]}},
              {"itemSectionRenderer":{"contents":[{"elementRenderer":{"newElement":{"type":{"componentType":{"model":{
                "musicListItemWrapperModel":{"musicListItemData":{
                  "title":"Hello Podcast Episode",
                  "subtitle":"Episode • Nov 1",
                  "onTap":{"innertubeCommand":{"browseEndpoint":{
                    "browseId":"MPED123","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE"}}
                  }}}
                }}
              }}}}}}]}},
              {"itemSectionRenderer":{"contents":[{"elementRenderer":{"newElement":{"type":{"componentType":{"model":{
                "musicListItemWrapperModel":{"musicListItemData":{
                  "title":"Hello User",
                  "subtitle":"Profile • @hello",
                  "onTap":{"innertubeCommand":{"browseEndpoint":{
                    "browseId":"UCprofile","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_USER_CHANNEL"}}
                  }}}
                }}
              }}}}}}]}}
            ]}}}}]}}}
        """).asJsonObject

        val items = InnerTubeParser.parseSearchResponse(json).items
        assertEquals(3, items.size)

        val top = items[0] as SearchItem.Song
        assertTrue(top.topResult)
        assertEquals("vid-studio", top.song.videoId)
        assertEquals("Adele", top.song.artist)
        assertEquals("UCadele", top.song.artistId)
        assertEquals("MPRE25", top.song.albumId)
        assertTrue(top.song.isExplicit)
        assertFalse(top.song.isVideo)

        val video = items[1] as SearchItem.Song
        assertFalse(video.topResult)
        assertEquals("vid-mv", video.song.videoId)
        assertTrue(video.song.isVideo)

        val undercard = items[2] as SearchItem.Song
        assertEquals("vid-slowed", undercard.song.videoId)
    }

    @Test fun androidMusicArtistTopCardKeepsTopSongsAndInheritsArtistCredit() {
        val json = JsonParser.parseString("""
            {"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
              {"itemSectionRenderer":{"contents":[{"elementRenderer":{"newElement":{"type":{"componentType":{"model":{
                "musicTopResultCardShelfModel":{"shelfData":{
                  "cardItems":[
                    {"headerData":{
                      "title":"The Weeknd",
                      "subtitle":"265M monthly audience",
                      "onTap":{"innertubeCommand":{"browseEndpoint":{
                        "browseId":"UCweeknd","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}
                      }}}
                    }},
                    {"listItemData":{
                      "title":"Blinding Lights",
                      "subtitle":"Song • 3.7B plays",
                      "onTap":{"innertubeCommand":{"watchEndpoint":{"videoId":"vid-bl"}}}
                    }}
                  ]
                }}
              }}}}}}]}}
            ]}}}}]}}}
        """).asJsonObject

        val items = InnerTubeParser.parseSearchResponse(json).items
        assertEquals(2, items.size)
        val artist = items[0] as SearchItem.Artist
        assertTrue(artist.topResult)
        assertEquals("The Weeknd", artist.artist.title)
        assertEquals("265M monthly audience", artist.artist.subscriberCount)

        val song = items[1] as SearchItem.Song
        assertEquals("Blinding Lights", song.song.title)
        assertEquals("The Weeknd", song.song.artist)
        assertEquals("UCweeknd", song.song.artistId)
    }

    @Test fun androidMusicTwoColumnSongsAndContinuationParseMetadataAndExplicitBadge() {
        val json = JsonParser.parseString("""
            {"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
              {"musicShelfRenderer":{
                "contents":[{"musicTwoColumnItemRenderer":{
                  "title":{"runs":[{"text":"FE!N (feat. Playboi Carti)"}]},
                  "subtitle":{"runs":[{"text":"Travis Scott"},{"text":" • "},{"text":"3:12"},{"text":" • "},{"text":"763M plays"}]},
                  "subtitleBadges":[{"musicInlineBadgeRenderer":{"icon":{"iconType":"MUSIC_EXPLICIT_BADGE"}}}],
                  "navigationEndpoint":{"watchEndpoint":{"videoId":"vid-fein"}},
                  "menu":{"menuRenderer":{"items":[
                    {"menuNavigationItemRenderer":{"navigationEndpoint":{"browseEndpoint":{
                      "browseId":"UCtravis","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}
                    }}}},
                    {"menuNavigationItemRenderer":{"navigationEndpoint":{"browseEndpoint":{
                      "browseId":"MPREutopia","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ALBUM"}}
                    }}}}
                  ]}}
                }}],
                "continuations":[{"nextContinuationData":{"continuation":"am-page-2"}}]
              }}
            ]}}}}]}}}
        """).asJsonObject

        val result = InnerTubeParser.parseSearchResponse(json)
        assertEquals("am-page-2", result.continuation)
        val song = (result.items.single() as SearchItem.Song).song
        assertEquals("vid-fein", song.videoId)
        assertEquals("Travis Scott", song.artist)
        assertEquals("UCtravis", song.artistId)
        assertEquals("MPREutopia", song.albumId)
        assertEquals(192_000L, song.durationMs)
        assertTrue(song.isExplicit)
    }

    @Test fun webRemixUnfilteredSearchReadsSectionListContinuationAndSkipsEpisodes() {
        val json = JsonParser.parseString("""
            {"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{
              "contents":[
                {"itemSectionRenderer":{"contents":[{"musicResponsiveListItemRenderer":{
                  "navigationEndpoint":{"watchEndpoint":{"videoId":"ep-1"}},
                  "flexColumns":[
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Some Podcast Episode"}]}}},
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Episode • Host"}]}}}
                  ]
                }}]}},
                {"itemSectionRenderer":{"contents":[{"musicResponsiveListItemRenderer":{
                  "navigationEndpoint":{"watchEndpoint":{"videoId":"song-1"}},
                  "flexColumns":[
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Real Song"}]}}},
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song • Real Artist"}]}}}
                  ]
                }}]}}
              ],
              "continuations":[{"nextContinuationData":{"continuation":"section-next"}}]
            }}}}]}}}
        """).asJsonObject

        val result = InnerTubeParser.parseSearchResponse(json)
        assertEquals("section-next", result.continuation)
        val song = (result.items.single() as SearchItem.Song).song
        assertEquals("song-1", song.videoId)
        assertEquals("Real Artist", song.artist)
    }
}
