package com.lumen.audio.data.spotify

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@androidx.annotation.Keep
data class SpotifyApiResult<T>(
    @com.google.gson.annotations.SerializedName("value") val value: T?,
    @com.google.gson.annotations.SerializedName("etag") val etag: String? = null,
    @com.google.gson.annotations.SerializedName("notModified") val notModified: Boolean = false,
)

interface SpotifyDataSource {
    suspend fun profile(): SpotifyProfile
    suspend fun home(etag: String? = null): SpotifyApiResult<List<SpotifyHomeSection>>
    suspend fun playlists(etag: String? = null): SpotifyApiResult<List<SpotifyPlaylist>>
    suspend fun likedTracks(etag: String? = null): SpotifyApiResult<List<SpotifyTrack>>
    suspend fun playlist(id: String): SpotifyPlaylist
    suspend fun playlistTracks(id: String): List<SpotifyTrack>
    suspend fun search(query: String): List<SpotifyTrack>
}

class SpotifyApiClient(
    private val auth: SpotifyAuthManager,
    private val http: SpotifyHttpTransport = SpotifyHttp,
    private val homeQueryHash: () -> String? = { null },
    private val clientTokenProvider: () -> String? = { null },
    private val preferPathfinder: Boolean = false,
) : SpotifyDataSource {
    override suspend fun profile(): SpotifyProfile {
        if (preferPathfinder) {
            try {
                val res = pathfinder("profileAttributes", HASH_PROFILE_ATTRIBUTES, JsonObject())
                SpotifyJson.profile(res.json())?.let { return it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SpotifyException) {
                if (error.statusCode == 401) throw error
            }
        }
        return SpotifyJson.profile(request("$API/me").json())
            ?: throw SpotifyException("Spotify account details are unavailable.")
    }

    override suspend fun playlists(etag: String?): SpotifyApiResult<List<SpotifyPlaylist>> {
        if (preferPathfinder) {
            try {
                return pathfinderPlaylists(etag)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SpotifyException) {
                if (error.statusCode == 401) throw error
            }
        }
        return pages("$API/me/playlists?limit=50", etag, SpotifyJson::playlists)
    }

    override suspend fun likedTracks(etag: String?): SpotifyApiResult<List<SpotifyTrack>> {
        if (preferPathfinder) {
            try {
                return pathfinderLikedTracks(etag)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SpotifyException) {
                if (error.statusCode == 401) throw error
            }
        }
        return pages("$API/me/tracks?limit=50", etag, SpotifyJson::tracks)
    }

    override suspend fun playlist(id: String): SpotifyPlaylist {
        requireId(id)
        if (preferPathfinder) {
            try {
                val res = fetchPlaylistPathfinder(id, offset = 0, limit = 1)
                SpotifyJson.playlist(res.json())?.let { return it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SpotifyException) {
                if (error.statusCode == 401) throw error
            }
        }
        return SpotifyJson.playlist(request("$API/playlists/$id").json())
            ?: throw SpotifyException("This Spotify playlist is unavailable.")
    }

    override suspend fun playlistTracks(id: String): List<SpotifyTrack> {
        requireId(id)
        if (preferPathfinder) {
            try {
                return pathfinderPlaylistTracks(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SpotifyException) {
                if (error.statusCode == 401) throw error
            }
        }
        return pages("$API/playlists/$id/tracks?limit=100", null, SpotifyJson::tracks).value.orEmpty()
    }

    private suspend fun pathfinderPlaylists(etag: String?): SpotifyApiResult<List<SpotifyPlaylist>> = pathfinderPages(
        pageSize = LIBRARY_PAGE_SIZE,
        etag = etag,
        fetchPage = { offset, limit, pageEtag ->
            val vars = JsonObject().apply {
                add("filters", com.google.gson.JsonArray().apply { add("Playlists") })
                add("order", com.google.gson.JsonNull.INSTANCE)
                addProperty("textFilter", "")
                add("features", com.google.gson.JsonArray().apply {
                    add("LIKED_SONGS"); add("YOUR_EPISODES_V2"); add("PRERELEASES"); add("EVENTS")
                })
                addProperty("limit", limit)
                addProperty("offset", offset)
                addProperty("flatten", false)
                add("expandedFolders", com.google.gson.JsonArray())
                add("folderUri", com.google.gson.JsonNull.INSTANCE)
                addProperty("includeFoldersWhenFlattening", true)
            }
            pathfinder("libraryV3", HASH_LIBRARY_V3, vars, pageEtag)
        },
        extractContainer = { root ->
            root?.asObject()?.get("data")?.asObject()?.get("me")?.asObject()?.get("libraryV3")?.asObject()
        },
        parsePage = SpotifyJson::playlists,
    )

    private suspend fun pathfinderLikedTracks(etag: String?): SpotifyApiResult<List<SpotifyTrack>> = pathfinderPages(
        pageSize = LIBRARY_PAGE_SIZE,
        etag = etag,
        fetchPage = { offset, limit, pageEtag ->
            val vars = JsonObject().apply {
                addProperty("offset", offset)
                addProperty("limit", limit)
            }
            pathfinder("fetchLibraryTracks", HASH_LIBRARY_TRACKS, vars, pageEtag)
        },
        extractContainer = { root ->
            root?.asObject()?.get("data")?.asObject()?.get("me")?.asObject()?.get("library")?.asObject()?.get("tracks")?.asObject()
        },
        parsePage = SpotifyJson::tracks,
    )

    private suspend fun pathfinderPlaylistTracks(id: String): List<SpotifyTrack> = pathfinderPages(
        pageSize = PLAYLIST_TRACKS_PAGE_SIZE,
        fetchPage = { offset, limit, _ -> fetchPlaylistPathfinder(id, offset = offset, limit = limit) },
        extractContainer = { root ->
            root?.asObject()?.get("data")?.asObject()?.get("playlistV2")?.asObject()?.get("content")?.asObject()
        },
        parsePage = SpotifyJson::tracks,
    ).value.orEmpty()

    private suspend fun <T> pathfinderPages(
        pageSize: Int,
        etag: String? = null,
        fetchPage: suspend (offset: Int, limit: Int, pageEtag: String?) -> SpotifyHttpResponse,
        extractContainer: (JsonElement?) -> JsonObject?,
        parsePage: (JsonElement?) -> SpotifyPage<T>,
    ): SpotifyApiResult<List<T>> {
        val items = mutableListOf<T>()
        var offset = 0
        var pagesFetched = 0
        var initialEtag: String? = null
        while (pagesFetched < MAX_PAGES) {
            val res = fetchPage(offset, pageSize, if (pagesFetched == 0) etag else null)
            if (pagesFetched == 0 && res.code == 304) {
                return SpotifyApiResult(null, res.etag, true)
            }
            if (pagesFetched == 0) initialEtag = res.etag
            val container = extractContainer(res.json())
                ?: throw SpotifyException("Spotify returned an unexpected response.")
            val page = parsePage(container)
            items.addAll(page.items)
            pagesFetched++
            if (page.rawCount <= 0) break
            offset += page.rawCount
            val explicitTotal = container.longOrNull("totalCount") ?: container.longOrNull("total")
            val hasMore = if (explicitTotal != null) {
                offset.toLong() < explicitTotal
            } else {
                page.rawCount >= pageSize
            }
            if (!hasMore) break
        }
        return SpotifyApiResult(items.toList(), if (pagesFetched == 1) initialEtag else null)
    }

    override suspend fun search(query: String): List<SpotifyTrack> {
        val url = "$API/search".toHttpUrl().newBuilder().addQueryParameter("q", query.take(250))
            .addQueryParameter("type", "track").addQueryParameter("limit", "50").build()
        return SpotifyJson.tracks(request(url.toString()).json()?.asObject()?.get("tracks")).items
    }

    override suspend fun home(etag: String?): SpotifyApiResult<List<SpotifyHomeSection>> {
        try {
            val vars = JsonObject().apply {
                addProperty("timeZone", java.util.TimeZone.getDefault().id)
                addProperty("sp_t", "")
                addProperty("facet", "")
                addProperty("sectionItemsLimit", 12)
                addProperty("homeEndUserIntegration", "INTEGRATION_WEB_PLAYER")
                addProperty("includeEpisodeContentRatingsV2", true)
            }
            val hash = homeQueryHash()?.takeIf { Regex("[a-fA-F0-9]{64}").matches(it) } ?: HASH_HOME
            val response = pathfinder("home", hash, vars, etag)
            if (response.code == 304) return SpotifyApiResult(null, response.etag, true)
            val sections = SpotifyJson.home(response.json())
            if (sections.isNotEmpty()) return SpotifyApiResult(sections, response.etag)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SpotifyException) {
            if (error.statusCode == 401) throw error
        }
        return fallbackHome()
    }

    private suspend fun fetchPlaylistPathfinder(id: String, offset: Int, limit: Int): SpotifyHttpResponse {
        val vars = JsonObject().apply {
            addProperty("uri", "spotify:playlist:$id")
            addProperty("offset", offset)
            addProperty("limit", limit)
            addProperty("enableWatchFeedEntrypoint", false)
        }
        return pathfinder("fetchPlaylist", HASH_FETCH_PLAYLIST, vars)
    }

    private suspend fun pathfinder(
        operationName: String,
        sha256Hash: String,
        variables: JsonObject,
        etag: String? = null,
    ): SpotifyHttpResponse {
        val query = JsonObject().apply {
            addProperty("operationName", operationName)
            add("variables", variables)
            add("extensions", JsonObject().apply {
                add("persistedQuery", JsonObject().apply {
                    addProperty("version", 1)
                    addProperty("sha256Hash", sha256Hash)
                })
            })
        }
        return request(PATHFINDER, etag, query.toString(), isPathfinder = true)
    }

    private suspend fun fallbackHome(): SpotifyApiResult<List<SpotifyHomeSection>> = coroutineScope {
        suspend fun <T> optional(block: suspend () -> T): T? = try { block() } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if ((error as? SpotifyException)?.statusCode == 401) throw error
            null
        }
        val userPlaylists = async { optional { playlists().value.orEmpty() } }
        val liked = async { optional { likedTracks().value.orEmpty() } }
        val featured = async { optional {
            val url = "$API/search".toHttpUrl().newBuilder().addQueryParameter("q", "chill focus")
                .addQueryParameter("type", "playlist").addQueryParameter("limit", "12").build()
            SpotifyJson.playlists(request(url.toString()).json()?.asObject()?.get("playlists")).items
        } }
        val sections = buildList {
            liked.await()?.takeIf { it.isNotEmpty() }?.let { add(SpotifyHomeSection("liked", "Your liked songs", tracks = it.take(20))) }
            userPlaylists.await()?.takeIf { it.isNotEmpty() }?.let { add(SpotifyHomeSection("library", "Your playlists", playlists = it)) }
            featured.await()?.takeIf { it.isNotEmpty() }?.let { add(SpotifyHomeSection("discover", "Focus and unwind", playlists = it)) }
        }
        if (sections.isEmpty() && userPlaylists.await() == null && liked.await() == null) {
            throw SpotifyException("Spotify home is unavailable. Your cached library is still available.")
        }
        SpotifyApiResult(sections)
    }

    private suspend fun <T> pages(url: String, etag: String?, parse: (JsonElement?) -> SpotifyPage<T>): SpotifyApiResult<List<T>> {
        val initial = request(url, etag)
        if (initial.code == 304) return SpotifyApiResult(null, initial.etag, true)
        var page = parse(initial.json())
        val items = page.items.toMutableList()
        val visited = hashSetOf(url)
        val expectedPath = url.toHttpUrl().encodedPath
        while (page.next != null && visited.size < MAX_PAGES) {
            val next = page.next
            val parsed = next.toHttpUrl()
            if (parsed.host != "api.spotify.com" || parsed.encodedPath != expectedPath || !visited.add(next)) break
            SpotifyHttp.requireAllowedUrl(next)
            page = parse(request(next).json())
            items.addAll(page.items)
        }
        return SpotifyApiResult(items.toList(), if (visited.size == 1) initial.etag else null)
    }

    private suspend fun request(
        url: String,
        etag: String? = null,
        body: String? = null,
        isPathfinder: Boolean = false,
    ): SpotifyHttpResponse {
        SpotifyHttp.requireAllowedUrl(url)
        val revision = auth.sessionRevision
        var token = auth.requireAccessToken()
        repeat(2) { attempt ->
            if (revision != auth.sessionRevision) throw CancellationException("Spotify session changed")
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
                .header("Accept", "application/json").apply {
                    if (isPathfinder) {
                        header("app-platform", "WebPlayer")
                        header("Origin", "https://open.spotify.com")
                        header("Referer", "https://open.spotify.com/")
                        header("User-Agent", SpotifyWebTokenExchange.WEB_PLAYER_USER_AGENT)
                        clientTokenProvider()?.takeIf { it.isNotBlank() }?.let { header("client-token", it) }
                    }
                    if (etag != null) header("If-None-Match", etag)
                    if (body != null) post(body.toRequestBody("application/json".toMediaType()))
                }.build()
            val response = http.execute(request)
            if (response.code == 401 && attempt == 0) {
                token = if (auth.peekSession()?.accessToken != token) auth.requireAccessToken() else auth.requireAccessToken(true)
            } else {
                when (response.code) {
                    in 200..299, 304 -> return response
                    401 -> throw SpotifyException("Spotify login expired. Sign in again.", 401)
                    403 -> throw SpotifyException("Spotify denied access to this library. Try a new bearer token with library access.", 403)
                    429 -> throw SpotifyException("Spotify is rate limiting requests. Please try again later.", 429)
                    else -> throw SpotifyException("Spotify is temporarily unavailable. Try again.", response.code)
                }
            }
        }
        throw SpotifyException("Spotify login expired. Sign in again.", 401)
    }

    private fun SpotifyHttpResponse.json(): JsonElement? = SpotifyJson.parse(body)
        ?: throw SpotifyException("Spotify returned an unreadable response.")
    private fun JsonElement.asObject(): JsonObject? = takeIf { isJsonObject }?.asJsonObject
    private fun JsonObject.longOrNull(name: String): Long? = try {
        get(name)?.takeIf { it.isJsonPrimitive }?.asLong
    } catch (_: Exception) { null }
    private fun requireId(id: String) { require(Regex("[A-Za-z0-9]{1,128}").matches(id)) }

    companion object {
        const val API = "https://api.spotify.com/v1"
        const val PATHFINDER = "https://api-partner.spotify.com/pathfinder/v2/query"
        const val HASH_HOME = "23e37f2e58d82d567f27080101d36609009d8c3676457b1086cb0acc55b72a5d"
        const val HASH_LIBRARY_V3 = "973e511ca44261fda7eebac8b653155e7caee3675abb4fb110cc1b8c78b091c3"
        const val HASH_LIBRARY_TRACKS = "087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240"
        const val HASH_FETCH_PLAYLIST = "346811f856fb0b7e4f6c59f8ebea78dd081c6e2fb01b77c954b26259d5fc6763"
        const val HASH_PROFILE_ATTRIBUTES = "53bcb064f6cd18c23f752bc324a791194d20df612d8e1239c735144ab0399ced"
        private const val LIBRARY_PAGE_SIZE = 50
        private const val PLAYLIST_TRACKS_PAGE_SIZE = 100
        private const val MAX_PAGES = 200
    }
}
