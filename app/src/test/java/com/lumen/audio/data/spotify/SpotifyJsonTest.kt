package com.lumen.audio.data.spotify

import org.junit.Assert.*
import org.junit.Test

class SpotifyJsonTest {
    @Test fun resolvesNestedSingularAndFirstArtistCreditsAndFiltersPlaceholders() {
        val cases = mapOf(
            """"artists":{"items":[{"data":{"profile":{"name":" First "}}},{"profile":{"name":"Unknown ARTIST"}},{"name":"Second"}]},"artist":"First"""" to "First, Second",
            """"artists":null,"artist":{"data":{"profile":{"name":"Solo"}}}""" to "Solo",
            """"artist":" Singer """" to "Singer",
            """"artist":" <unknown> ","firstArtist":{"items":[{"profile":{"name":"Lead"}}]}""" to "Lead",
            """"firstArtist":{"name":"Solo"}""" to "Solo",
            """"artists":[null,{"name":" Unknown artist "}],"firstArtist":null""" to "",
        )
        for ((fields, expected) in cases) {
            val track = SpotifyJson.track(SpotifyJson.parse("""{"uri":"spotify:track:one","name":"Song",$fields}"""))
            assertEquals(fields, expected, track?.artist)
        }
        val wrapped = SpotifyJson.track(SpotifyJson.parse("""{"_uri":"spotify:track:one","data":{"name":"Song"},"firstArtist":{"data":{"name":"Outside"}}}"""))
        assertEquals("Outside", wrapped?.artist)
    }

    @Test fun homeMergesDuplicateMetadataByIdWithoutMovingOrDroppingSectionTracks() {
        val rows = listOf(
            """{"uri":"spotify:track:one","name":"Song","firstArtist":"First","durationMs":150000}""",
            """{"uri":"spotify:track:one","artist":" Unknown ARTIST ","name":"Song","albumName":"Album"}""",
            """{"uri":"spotify:track:one","artists":{"items":[{"data":{"profile":{"name":"First"}}},{"name":"Second"}]},"imageUrl":"cover"}""",
        )
        for (duplicates in listOf(rows, rows.reversed())) {
            val home = SpotifyJson.home(SpotifyJson.parse("""
                [
                    {"title":"First section","tracks":[{"uri":"spotify:track:two","name":"Two"},${duplicates.joinToString(",")}]},
                    {"title":"More","tracks":[{"uri":"spotify:track:one","name":"Song"}]}
                ]
            """.trimIndent()))
            assertEquals(listOf("two", "one"), home.first().tracks.map { it.id })
            val merged = SpotifyTrack("one", "Song", "First, Second", 150000, "cover", "Album")
            assertEquals(merged, home.first().tracks.last())
            assertEquals(merged, home.last().tracks.single())
        }
    }

    @Test fun parsesProfileWithMissingDisplayNameAndAvatar() {
        assertEquals(SpotifyProfile("user", "user"), SpotifyJson.profile(SpotifyJson.parse("""{"id":"user"}""")))
        val profile = SpotifyJson.profile(SpotifyJson.parse("""{"id":"user","display_name":"Listener","images":[{"url":"https://image"}]}"""))!!
        assertEquals("Listener", profile.accountName)
        assertEquals("https://image", profile.accountAvatarUrl)
    }

    @Test fun parsesWebTracksWithAlbumArtistsIsrcAndPagination() {
        val page = SpotifyJson.tracks(SpotifyJson.parse("""{"items":[{"track":{"id":"song","name":"Title","artists":[{"name":"First"},{"name":"Second"}],"duration_ms":123000,"external_ids":{"isrc":"USABC1234567"},"album":{"name":"Album","images":[{"url":"https://cover"}]}}}],"next":"https://api.spotify.com/v1/me/tracks?offset=1","total":2}"""))
        assertEquals("First, Second", page.items.single().artist)
        assertEquals(123000L, page.items.single().durationMs)
        assertEquals("USABC1234567", page.items.single().isrc)
        assertEquals("https://cover", page.items.single().imageUrl)
        assertNotNull(page.next)
        assertEquals(2, page.total)
    }

    @Test fun parsesPlaylistOwnerAndTrackCount() {
        val item = SpotifyJson.playlists(SpotifyJson.parse("""{"items":[{"id":"list","name":"Saved","owner":{"display_name":"Owner"},"tracks":{"total":52},"description":"Description"}]}""")).items.single()
        assertEquals("Owner", item.ownerName)
        assertEquals(52, item.trackCount)
        assertEquals("Description", item.description)
    }

    @Test fun parsesNestedPathfinderSectionsWithoutDependingOnOneSchemaPath() {
        val root = SpotifyJson.parse("""{"data":{"home":{"sectionContainer":{"sections":{"items":[{"uri":"section:a","data":{"title":{"text":"For you"}},"sectionItems":{"items":[{"content":{"data":{"__typename":"Track","uri":"spotify:track:song","name":"Title","artists":{"items":[{"profile":{"name":"Artist"}}]},"duration":{"totalMilliseconds":180000},"albumOfTrack":{"coverArt":{"sources":[{"url":"https://cover"}]}}}}},{"content":{"data":{"__typename":"Playlist","uri":"spotify:playlist:list","name":"Mix"}}}]}}]}}}}}""")
        val section = SpotifyJson.home(root).single()
        assertEquals("For you", section.title)
        assertEquals("song", section.tracks.single().id)
        assertEquals("Artist", section.tracks.single().artist)
        assertEquals("list", section.playlists.single().id)
    }

    @Test fun malformedAndPartialPayloadsNeverCrash() {
        for (text in listOf("{", "null", "[]", "42", "{}", """{"items":[null,{},42,{"track":null},{"name":3,"id":false}]}""", """{"data":{"home":{"sections":null}},"title":[],"items":false}""")) {
            val root = SpotifyJson.parse(text)
            SpotifyJson.home(root)
            SpotifyJson.tracks(root)
            SpotifyJson.playlists(root)
            SpotifyJson.profile(root)
        }
    }

    @Test fun skipsLocalRemovedAndUnavailableTracks() {
        val page = SpotifyJson.tracks(SpotifyJson.parse("""{"items":[{"track":null},{"id":"a","name":"A","is_local":true},{"id":"b","name":"B","is_playable":false},{"id":"ok","name":"OK"}]}"""))
        assertEquals(listOf("ok"), page.items.map { it.id })
    }

    @Test fun serializedModelsRoundTripThroughResilientCacheParser() {
        val track = SpotifyTrack("song", "Title", "Artist", 1000, "https://image", "Album", "ISRC")
        val playlist = SpotifyPlaylist("list", "List", "https://image", "Owner", "Description", 9)
        val section = SpotifyHomeSection("home", "Home", listOf(playlist), listOf(track))
        assertEquals(listOf(section), SpotifyJson.home(com.google.gson.Gson().toJsonTree(listOf(section))))
        assertEquals(listOf(track), SpotifyJson.tracks(com.google.gson.Gson().toJsonTree(listOf(track))).items)
        assertEquals(listOf(playlist), SpotifyJson.playlists(com.google.gson.Gson().toJsonTree(listOf(playlist))).items)
    }

    @Test fun networkAllowlistRejectsForeignAndCredentialBearingUrls() {
        for (url in listOf("http://api.spotify.com/v1/me", "https://evil.test/v1/me", "https://api.spotify.com.evil.test/v1/me", "https://api.spotify.com/v1/admin", "https://user:pass@api.spotify.com/v1/me", "https://api.spotify.com:444/v1/me")) {
            assertThrows(IllegalArgumentException::class.java) { SpotifyHttp.requireAllowedUrl(url) }
        }
        SpotifyHttp.requireAllowedUrl("https://api.spotify.com/v1/playlists/abc/tracks?offset=100")
    }

    @Test fun homePreservesSectionAndTrackDisplayOrder() {
        val first = SpotifyHomeSection("first", "First", tracks = listOf(SpotifyTrack("one", "One", "Artist"), SpotifyTrack("two", "Two", "Artist")))
        val second = SpotifyHomeSection("second", "Second", playlists = listOf(SpotifyPlaylist("list", "List")))
        val sections = SpotifyJson.home(com.google.gson.Gson().toJsonTree(listOf(first, second)))
        assertEquals(listOf("first", "second"), sections.map { it.id })
        assertEquals(listOf("one", "two"), sections.first().tracks.map { it.id })
    }

    @Test fun parsesPathfinderProfileLibraryTracksPlaylistsAndTransformedHomeTitle() {
        val profile = SpotifyJson.profile(SpotifyJson.parse("""{"data":{"me":{"profile":{"uri":"spotify:user:felix","name":"Felix","avatar":{"sources":[{"url":"https://avatar"}]}}}}}"""))!!
        assertEquals("felix", profile.id)
        assertEquals("Felix", profile.accountName)
        assertEquals("https://avatar", profile.accountAvatarUrl)

        val playlists = SpotifyJson.playlists(SpotifyJson.parse("""{"data":{"me":{"libraryV3":{"items":[{"item":{"__typename":"PlaylistResponseWrapper","data":{"uri":"spotify:playlist:pl1","name":"Night Drive","images":{"items":[{"sources":[{"url":"https://plcover"}]}]},"ownerV2":{"data":{"name":"Felix"}},"content":{"totalCount":42}}}}]}}}}""")).items
        assertEquals(1, playlists.size)
        assertEquals("pl1", playlists.single().id)
        assertEquals("Night Drive", playlists.single().name)
        assertEquals("Felix", playlists.single().ownerName)
        assertEquals(42, playlists.single().trackCount)

        val liked = SpotifyJson.tracks(SpotifyJson.parse("""{"data":{"me":{"library":{"tracks":{"items":[{"track":{"_uri":"spotify:track:tr1","data":{"name":"Starlight","artists":{"items":[{"profile":{"name":"Muse"}}]},"albumOfTrack":{"name":"Black Holes","coverArt":{"sources":[{"url":"https://trcover"}]}},"duration":{"totalMilliseconds":240000}}}}]}}}}}""")).items
        assertEquals(1, liked.size)
        assertEquals("tr1", liked.single().id)
        assertEquals("Starlight", liked.single().title)
        assertEquals("Muse", liked.single().artist)
        assertEquals(240000L, liked.single().durationMs)

        val home = SpotifyJson.home(SpotifyJson.parse("""{"data":{"home":{"sectionContainer":{"sections":{"items":[{"uri":"spotify:section:1","data":{"title":{"transformedLabel":"Made For Felix"}},"sectionItems":{"items":[{"content":{"data":{"__typename":"Playlist","uri":"spotify:playlist:mix1","name":"Daily Mix 1"}}}]}}]}}}}}"""))
        assertEquals("Made For Felix", home.single().title)
        assertEquals("mix1", home.single().playlists.single().id)
    }

    @Test fun parsesPathfinderTotalCountAndRawCountWhenEntriesAreFiltered() {
        val tracksPage = SpotifyJson.tracks(SpotifyJson.parse("""
            {"data":{"me":{"library":{"tracks":{"totalCount":120,"items":[
                {"track":{"_uri":"spotify:track:t1","data":{"name":"Playable"}}},
                {"track":{"_uri":"spotify:track:t2","data":{"name":"Local","is_local":true}}},
                {"track":{"_uri":"spotify:track:t3","data":{"name":"Unavailable","is_playable":false}}}
            ]}}}}}
        """.trimIndent()))
        assertEquals(listOf("t1"), tracksPage.items.map { it.id })
        assertEquals(120, tracksPage.total)
        assertEquals(3, tracksPage.rawCount)

        val playlistsPage = SpotifyJson.playlists(SpotifyJson.parse("""
            {"data":{"me":{"libraryV3":{"totalCount":80,"items":[
                {"item":{"__typename":"PseudoPlaylist","data":{"uri":"spotify:collection:tracks","name":"Liked Songs"}}},
                {"item":{"__typename":"PlaylistResponseWrapper","data":{"uri":"spotify:playlist:p1","name":"Mix"}}}
            ]}}}}
        """.trimIndent()))
        assertEquals(listOf("p1"), playlistsPage.items.map { it.id })
        assertEquals(80, playlistsPage.total)
        assertEquals(2, playlistsPage.rawCount)
    }
}
