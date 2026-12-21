package com.lumen.audio.data.spotify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SpotifyApiClientTest {
    @Test fun playlistsFollowPaginationWithoutReusingCollectionEtag() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val requests = mutableListOf<okhttp3.Request>()
        val api = SpotifyApiClient(auth, SpotifyHttpTransport { request ->
            requests += request
            if (requests.size == 1) SpotifyHttpResponse(200, """{"items":[{"id":"one","name":"One"}],"next":"https://api.spotify.com/v1/me/playlists?offset=1"}""", "page-tag")
            else SpotifyHttpResponse(200, """{"items":[{"id":"two","name":"Two"}],"next":null}""")
        })
        val response = api.playlists("old")
        assertEquals(listOf("one", "two"), response.value!!.map { it.id })
        assertNull(response.etag)
        assertEquals("old", requests.first().header("If-None-Match"))
        assertNull(requests.last().header("If-None-Match"))
        assertTrue(requests.all { it.header("Authorization") == "Bearer token" })
    }

    @Test fun untrustedAndCyclicPaginationNeverReceivesBearer() = runTest {
        for (next in listOf("https://evil.test/collect", "https://api.spotify.com/v1/me", "https://api.spotify.com/v1/me/playlists?limit=50")) {
            val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
            auth.connectWithDirectToken("token")
            var calls = 0
            val api = SpotifyApiClient(auth, SpotifyHttpTransport {
                calls++
                SpotifyHttpResponse(200, """{"items":[],"next":"$next"}""")
            })
            api.playlists()
            assertEquals(1, calls)
        }
    }

    @Test fun homeFallsBackToPublicLibraryAndSearchWhenQueryChanges() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val paths = mutableSetOf<String>()
        val api = SpotifyApiClient(auth, SpotifyHttpTransport { request ->
            paths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/pathfinder/v2/query" -> SpotifyHttpResponse(200, """{"errors":[{"message":"PersistedQueryNotFound"}]}""")
                "/v1/me/playlists" -> SpotifyHttpResponse(200, """{"items":[{"id":"playlist","name":"Playlist"}]}""")
                "/v1/me/tracks" -> SpotifyHttpResponse(200, """{"items":[{"track":{"id":"song","name":"Song"}}]}""")
                "/v1/search" -> SpotifyHttpResponse(200, """{"playlists":{"items":[{"id":"focus","name":"Focus"}]}}""")
                else -> error("Unexpected endpoint")
            }
        })
        val sections = api.home().value!!
        assertEquals(listOf("liked", "library", "discover"), sections.map { it.id })
        assertEquals(4, paths.size)
    }

    @Test fun notModifiedDoesNotParseEmptyResponse() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val result = SpotifyApiClient(auth, SpotifyHttpTransport { SpotifyHttpResponse(304, "", "tag") }).likedTracks("tag")
        assertTrue(result.notModified)
        assertNull(result.value)
    }

    @Test fun searchEscapesQueryAndParsesOnlyTrackContainer() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val query = "A & B #remix"
        val api = SpotifyApiClient(auth, SpotifyHttpTransport {
            assertEquals(query, it.url.queryParameter("q"))
            assertEquals("track", it.url.queryParameter("type"))
            SpotifyHttpResponse(200, """{"tracks":{"items":[{"id":"song","name":"Song"}]}}""")
        })
        assertEquals("song", api.search(query).single().id)
    }

    @Test fun forbiddenAndRateLimitedRequestsAreNotRetried() = runTest {
        for (code in listOf(403, 429)) {
            val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
            auth.connectWithDirectToken("token")
            var calls = 0
            val api = SpotifyApiClient(auth, SpotifyHttpTransport { calls++; SpotifyHttpResponse(code, "secret") })
            try { api.profile(); fail("Expected HTTP failure") } catch (error: SpotifyException) {
                assertEquals(code, error.statusCode)
                assertFalse(error.message!!.contains("secret"))
            }
            assertEquals(1, calls)
        }
    }

    @Test fun unauthorizedCookieSessionRetriesExactlyOnceWithNewToken() = runTest {
        var exchanges = 0
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), SpotifyTokenExchange {
            SpotifyTransportToken("token${++exchanges}", 100_000)
        }, this, { 0 })
        auth.connectWithCookies("cookie")
        var requests = 0
        val api = SpotifyApiClient(auth, SpotifyHttpTransport {
            requests++
            if (requests == 1) SpotifyHttpResponse(401, "") else {
                assertEquals("Bearer token2", it.header("Authorization"))
                SpotifyHttpResponse(200, """{"id":"user"}""")
            }
        })
        assertEquals("user", api.profile().id)
        assertEquals(2, exchanges)
        assertEquals(2, requests)
    }

    @Test fun cancellationNeverBecomesHomeFallback() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        var requests = 0
        val api = SpotifyApiClient(auth, SpotifyHttpTransport { requests++; throw CancellationException("cancel") })
        try { api.home(); fail("Expected cancellation") } catch (_: CancellationException) { }
        assertEquals(1, requests)
    }

    @Test fun pathfinderLikedTracksPaginatesBeyondFiftyAndAdvancesByRawCount() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val seenOffsets = mutableListOf<Int>()
        val seenEtags = mutableListOf<String?>()
        val api = SpotifyApiClient(auth, SpotifyHttpTransport { request ->
            val vars = requestVariables(request)
            val offset = vars.get("offset").asInt
            val limit = vars.get("limit").asInt
            assertEquals(50, limit)
            seenOffsets += offset
            seenEtags += request.header("If-None-Match")
            val items = when (offset) {
                0 -> (0 until 49).map { i -> pathfinderTrackJson("t$i", "Track $i") } +
                    """{"track":{"_uri":"spotify:track:local0","data":{"name":"Local","is_local":true}}}"""
                50 -> (50 until 100).map { i -> pathfinderTrackJson("t$i", "Track $i") }
                100 -> (100 until 115).map { i -> pathfinderTrackJson("t$i", "Track $i") }
                else -> error("Unexpected offset $offset")
            }
            SpotifyHttpResponse(
                200,
                """{"data":{"me":{"library":{"tracks":{"totalCount":115,"items":[${items.joinToString(",")}]}}}}}""",
                if (offset == 0) "tag-0" else "tag-$offset",
            )
        }, preferPathfinder = true)

        val result = api.likedTracks("cached-tag")
        val tracks = result.value!!
        assertEquals(listOf(0, 50, 100), seenOffsets)
        assertEquals(listOf("cached-tag", null, null), seenEtags)
        assertNull(result.etag)
        assertEquals(114, tracks.size)
        assertEquals("t0", tracks.first().id)
        assertEquals("t114", tracks.last().id)
    }

    @Test fun pathfinderLikedTracksPreservesSinglePageEtagAndHandles304() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val singlePageApi = SpotifyApiClient(auth, SpotifyHttpTransport {
            SpotifyHttpResponse(
                200,
                """{"data":{"me":{"library":{"tracks":{"totalCount":1,"items":[${pathfinderTrackJson("only", "Only")}]}}}}}""",
                "single-tag",
            )
        }, preferPathfinder = true)
        val single = singlePageApi.likedTracks("old-tag")
        assertEquals(listOf("only"), single.value!!.map { it.id })
        assertEquals("single-tag", single.etag)

        val notModifiedApi = SpotifyApiClient(auth, SpotifyHttpTransport {
            SpotifyHttpResponse(304, "", "single-tag")
        }, preferPathfinder = true)
        val notModified = notModifiedApi.likedTracks("single-tag")
        assertTrue(notModified.notModified)
        assertNull(notModified.value)
        assertEquals("single-tag", notModified.etag)
    }

    @Test fun pathfinderPlaylistsPaginatesBeyondFiftyAndCountsFilteredEntries() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val seenOffsets = mutableListOf<Int>()
        val seenEtags = mutableListOf<String?>()
        val api = SpotifyApiClient(auth, SpotifyHttpTransport { request ->
            val vars = requestVariables(request)
            val offset = vars.get("offset").asInt
            assertEquals(50, vars.get("limit").asInt)
            seenOffsets += offset
            seenEtags += request.header("If-None-Match")
            val items = when (offset) {
                0 -> listOf("""{"item":{"__typename":"PseudoPlaylist","data":{"uri":"spotify:collection:tracks","name":"Liked Songs"}}}""") +
                    (1 until 50).map { i -> pathfinderPlaylistJson("p$i", "Playlist $i") }
                50 -> (50 until 62).map { i -> pathfinderPlaylistJson("p$i", "Playlist $i") }
                else -> error("Unexpected offset $offset")
            }
            SpotifyHttpResponse(
                200,
                """{"data":{"me":{"libraryV3":{"totalCount":62,"items":[${items.joinToString(",")}]}}}}""",
                "pl-tag-$offset",
            )
        }, preferPathfinder = true)

        val result = api.playlists("old-pl-tag")
        val playlists = result.value!!
        assertEquals(listOf(0, 50), seenOffsets)
        assertEquals(listOf("old-pl-tag", null), seenEtags)
        assertNull(result.etag)
        assertEquals(61, playlists.size)
        assertEquals("p1", playlists.first().id)
        assertEquals("p61", playlists.last().id)
    }

    @Test fun pathfinderPlaylistTracksPaginatesBeyondOneHundredAndHandlesEmptyPlaylist() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val seenOffsets = mutableListOf<Int>()
        val api = SpotifyApiClient(auth, SpotifyHttpTransport { request ->
            val vars = requestVariables(request)
            val offset = vars.get("offset").asInt
            assertEquals(100, vars.get("limit").asInt)
            seenOffsets += offset
            val items = when (offset) {
                0 -> (0 until 100).map { i -> pathfinderPlaylistTrackJson("pt$i", "Song $i") }
                100 -> (100 until 200).map { i -> pathfinderPlaylistTrackJson("pt$i", "Song $i") }
                200 -> (200 until 230).map { i -> pathfinderPlaylistTrackJson("pt$i", "Song $i") }
                else -> error("Unexpected offset $offset")
            }
            SpotifyHttpResponse(
                200,
                """{"data":{"playlistV2":{"content":{"totalCount":230,"items":[${items.joinToString(",")}]}}}}""",
            )
        }, preferPathfinder = true)

        val tracks = api.playlistTracks("pl123")
        assertEquals(listOf(0, 100, 200), seenOffsets)
        assertEquals(230, tracks.size)
        assertEquals("pt0", tracks.first().id)
        assertEquals("pt229", tracks.last().id)

        var emptyCalls = 0
        val emptyApi = SpotifyApiClient(auth, SpotifyHttpTransport {
            emptyCalls++
            SpotifyHttpResponse(200, """{"data":{"playlistV2":{"content":{"totalCount":0,"items":[]}}}}""")
        }, preferPathfinder = true)
        assertEquals(emptyList<SpotifyTrack>(), emptyApi.playlistTracks("empty1"))
        assertEquals(1, emptyCalls)
    }

    @Test fun pathfinderPaginationStopsOnEmptyPageAndFallsBackToRestOnMissingContainer() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        var pageCalls = 0
        val shortApi = SpotifyApiClient(auth, SpotifyHttpTransport { request ->
            pageCalls++
            val offset = requestVariables(request).get("offset").asInt
            if (offset == 0) {
                SpotifyHttpResponse(200, """{"data":{"me":{"library":{"tracks":{"totalCount":100,"items":[${pathfinderTrackJson("t0", "Zero")}]}}}}}""")
            } else {
                SpotifyHttpResponse(200, """{"data":{"me":{"library":{"tracks":{"totalCount":100,"items":[]}}}}}""")
            }
        }, preferPathfinder = true)
        assertEquals(listOf("t0"), shortApi.likedTracks().value!!.map { it.id })
        assertEquals(2, pageCalls)

        val paths = mutableListOf<String>()
        val fallbackApi = SpotifyApiClient(auth, SpotifyHttpTransport { request ->
            paths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/pathfinder/v2/query" -> SpotifyHttpResponse(200, """{"errors":[{"message":"PersistedQueryNotFound"}]}""")
                "/v1/me/tracks" -> SpotifyHttpResponse(200, """{"items":[{"track":{"id":"rest1","name":"Rest Song"}}],"next":null}""")
                else -> error("Unexpected endpoint ${request.url.encodedPath}")
            }
        }, preferPathfinder = true)
        assertEquals(listOf("rest1"), fallbackApi.likedTracks().value!!.map { it.id })
        assertEquals(listOf("/pathfinder/v2/query", "/v1/me/tracks"), paths)
    }

    private fun requestVariables(request: okhttp3.Request): com.google.gson.JsonObject {
        val buffer = okio.Buffer()
        request.body!!.writeTo(buffer)
        return SpotifyJson.parse(buffer.readUtf8())!!.asJsonObject.getAsJsonObject("variables")
    }

    private fun pathfinderTrackJson(id: String, name: String): String =
        """{"track":{"_uri":"spotify:track:$id","data":{"name":"$name","artists":{"items":[{"profile":{"name":"Artist"}}]},"duration":{"totalMilliseconds":180000}}}}"""

    private fun pathfinderPlaylistTrackJson(id: String, name: String): String =
        """{"itemV2":{"data":{"uri":"spotify:track:$id","name":"$name","artists":{"items":[{"profile":{"name":"Artist"}}]},"trackDuration":{"totalMilliseconds":180000}}}}"""

    private fun pathfinderPlaylistJson(id: String, name: String): String =
        """{"item":{"__typename":"PlaylistResponseWrapper","data":{"uri":"spotify:playlist:$id","name":"$name","ownerV2":{"data":{"name":"User"}},"content":{"totalCount":10}}}}"""
}
