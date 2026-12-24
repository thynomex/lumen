package com.lumen.audio.data.innertube

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale

/**
 * Low-level HTTP client for YouTube Music's InnerTube API.
 * Handles request construction, authentication, and raw HTTP communication.
 */
object InnerTubeClient {

    private const val TAG = "InnerTubeClient"
    private const val BASE_URL = "https://music.youtube.com/youtubei/v1"
    private const val YOUTUBE_BASE_URL = "https://www.youtube.com/youtubei/v1"
    private const val JSON_MEDIA_TYPE = "application/json; charset=utf-8"


    private val gson = com.lumen.audio.util.SharedJson.gson

    val httpClient: OkHttpClient
        get() = SharedHttpClients.api

    /**
     * Kept for callers configuring the application. Networking has no disk-cache initialization.
     */
    @JvmStatic
    fun initialize(@Suppress("UNUSED_PARAMETER") context: android.content.Context) = Unit

    // ========== Client Configurations ==========

    /**
     * WEB_REMIX client — used for search, browse, next (YouTube Music Web)
     */
    private fun webRemixContext(): JsonObject {
        val client = JsonObject().apply {
            addProperty("clientName", "WEB_REMIX")
            addProperty("clientVersion", "1.20260531.05.00")
            addProperty("hl", Locale.getDefault().language)
            addProperty("gl", YtmRegionManager.getRegionCode())
            visitorData?.let { addProperty("visitorData", it) }
        }
        return JsonObject().apply { add("client", client) }
    }

    /**
     * WEB client — used for standard YouTube Web requests (e.g. nextYoutubeWeb)
     */
    private fun webContext(): JsonObject {
        val client = JsonObject().apply {
            addProperty("clientName", "WEB")
            addProperty("clientVersion", "2.20250310.01.00")
            addProperty("hl", Locale.getDefault().language)
            addProperty("gl", Locale.getDefault().country.ifEmpty { "US" })
            visitorData?.let { addProperty("visitorData", it) }
        }
        return JsonObject().apply { add("client", client) }
    }

    /**
     * ANDROID client — Core modern YouTube client for resilient logged-out streaming.
     */
    private fun androidContext(): JsonObject {
        val client = JsonObject().apply {
            addProperty("clientName", "ANDROID")
            addProperty("clientVersion", "20.10.38")
            addProperty("androidSdkVersion", 30)
            addProperty("osName", "Android")
            addProperty("osVersion", "11")
            addProperty("platform", "MOBILE")
            addProperty("hl", Locale.getDefault().language)
            addProperty("gl", Locale.getDefault().country.ifEmpty { "US" })
            visitorData?.let { addProperty("visitorData", it) }
        }
        return JsonObject().apply { add("client", client) }
    }

    /**
     * ANDROID_MUSIC client — used for YouTube Music search because WEB_REMIX search
     * heavily degrades popularity ranking on unauthenticated/web sessions.
     */
    private fun androidMusicContext(): JsonObject {
        val client = JsonObject().apply {
            addProperty("clientName", "ANDROID_MUSIC")
            addProperty("clientVersion", ANDROID_MUSIC_VERSION)
            addProperty("androidSdkVersion", 34)
            addProperty("osName", "Android")
            addProperty("osVersion", "14")
            addProperty("hl", Locale.getDefault().language)
            addProperty("gl", YtmRegionManager.getRegionCode())
        }
        return JsonObject().apply { add("client", client) }
    }

    // ========== User Agents ==========

    // Optimized with Zion's explicit compatibility strings
    private const val WEB_REMIX_UA = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val ANDROID_UA = "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip"
    private const val ANDROID_MUSIC_VERSION = "7.29.52"
    private const val ANDROID_MUSIC_UA = "com.google.android.apps.youtube.music/$ANDROID_MUSIC_VERSION (Linux; U; Android 14) gzip"
    private const val IOS_UA = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    // Restored standard public API key to authorize logged-in requests and bypass Gateway 400 failures
    private const val INNER_TUBE_API_KEY = "AIzaSyAO_JVGg4tq4r2T5Co2t8G3oG1d1dQ"

    // ========== Cookie / Auth ==========

    @Volatile var cookie: String? = null
        set(value) {
            val previous = field
            if (previous == value) return
            field = value
            visitorData = null // Auto-reset visitor data when cookie changes to prevent session conflicts
            if (previous != null) YouTubeMusic.clearStreamCache()
        }
    var visitorData: String? = null


    internal fun buildHeaders(clientType: ClientType, isYoutube: Boolean = false): Map<String, String> {
        val headers = mutableMapOf<String, String>()
        headers["Content-Type"] = JSON_MEDIA_TYPE
        headers["Accept-Language"] = "${Locale.getDefault().language},en;q=0.9"
        headers["X-Goog-Api-Format-Version"] = "1"
        if (isYoutube) {
            headers["X-Origin"] = "https://www.youtube.com"
            headers["Origin"] = "https://www.youtube.com"
            headers["Referer"] = "https://www.youtube.com/"
        } else {
            headers["X-Origin"] = "https://music.youtube.com"
            headers["Origin"] = "https://music.youtube.com"
            headers["Referer"] = "https://music.youtube.com/"
        }

        // Zion Signature: Explicit Internal Numeric IDs mapped into X-YouTube-Client-Name header!
        when (clientType) {
            ClientType.WEB_REMIX -> {
                headers["User-Agent"] = WEB_REMIX_UA
                headers["X-YouTube-Client-Name"] = "67"
                headers["X-YouTube-Client-Version"] = "1.20260531.05.00"
            }
            ClientType.WEB -> {
                headers["User-Agent"] = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                headers["X-YouTube-Client-Name"] = "1"
                headers["X-YouTube-Client-Version"] = "2.20250310.01.00"
            }
            ClientType.ANDROID -> {
                headers["User-Agent"] = ANDROID_UA
                headers["X-YouTube-Client-Name"] = "3"
                headers["X-YouTube-Client-Version"] = "20.10.38"
            }
            ClientType.ANDROID_MUSIC -> {
                headers["User-Agent"] = ANDROID_MUSIC_UA
                headers["X-YouTube-Client-Name"] = "21"
                headers["X-YouTube-Client-Version"] = ANDROID_MUSIC_VERSION
            }
            ClientType.IOS -> {
                headers["User-Agent"] = IOS_UA
                headers["X-YouTube-Client-Name"] = "5"
                headers["X-YouTube-Client-Version"] = "20.10.4"
            }
        }

        // Only WEB and WEB_REMIX clients support Cookie/SAPISIDHASH authentication.
        // Mobile clients (ANDROID, ANDROID_MUSIC, IOS) expect OAuth Bearer tokens, and reject SAPISIDHASH with HTTP 400.
        if (clientType == ClientType.WEB_REMIX || clientType == ClientType.WEB) {
            cookie?.let { rawCookie ->
                headers["Cookie"] = rawCookie
                // Important: Logged-in InnerTube demands the authorization signature hash
                val cookieMap = parseCookieMap(rawCookie)
                val sapisid = cookieMap["SAPISID"] ?: cookieMap["__Secure-3PAPISID"]
                if (sapisid != null) {
                    val timestamp = System.currentTimeMillis() / 1000
                    val origin = if (isYoutube) "https://www.youtube.com" else "https://music.youtube.com"
                    val hashInput = "$timestamp $sapisid $origin"
                    val hash = sha1(hashInput)
                    headers["Authorization"] = "SAPISIDHASH ${timestamp}_$hash"
                }
            }
        }

        if (clientType != ClientType.ANDROID_MUSIC) {
            visitorData?.let { headers["X-Goog-Visitor-Id"] = it }
        }

        return headers
    }



    // ========== API Endpoints ==========

    /**
     * Search YouTube Music using the ANDROID_MUSIC mobile client for accurate popularity ranking.
     */
    suspend fun searchAndroidMusic(
        query: String,
        filter: String? = null,
        continuation: String? = null
    ): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", androidMusicContext())
            if (continuation != null) {
                addProperty("continuation", continuation)
            } else {
                addProperty("query", query)
                filter?.let { addProperty("params", it) }
            }
        }
        post("$BASE_URL/search", body, ClientType.ANDROID_MUSIC)
    }

    /**
     * Search YouTube Music (WEB_REMIX fallback)
     */
    suspend fun search(
        query: String,
        filter: String? = null,
        continuation: String? = null
    ): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
            if (continuation != null) {
                addProperty("continuation", continuation)
            } else {
                addProperty("query", query)
                filter?.let { addProperty("params", it) }
            }
        }
        post("$BASE_URL/search", body, ClientType.WEB_REMIX)
    }

    /**
     * Get search suggestions
     */
    suspend fun searchSuggestions(query: String): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
            addProperty("input", query)
        }
        post("$BASE_URL/music/get_search_suggestions", body, ClientType.WEB_REMIX)
    }

    /**
     * Browse endpoint — home feed, artist pages, album pages, playlists
     */
    suspend fun browse(
        browseId: String? = null,
        params: String? = null,
        continuation: String? = null
    ): JsonObject = withContext(Dispatchers.IO) {
        val cleanBrowseId = browseId?.trim()
        val cleanContinuation = continuation?.trim()

        val finalContinuation = cleanContinuation.takeUnless {
            it.isNullOrEmpty() || it == "null" || it == "undefined"
        }
        val finalBrowseId = cleanBrowseId.takeUnless {
            it.isNullOrEmpty() || it == "null" || it == "undefined" || it == "VL" || it == "VLnull" || it == "VLundefined"
        }

        if (finalBrowseId == null && finalContinuation == null) {
            Log.e(TAG, "Aborting browse call: invalid or empty browseId ('$browseId') and continuation ('$continuation').")
            return@withContext JsonObject()
        }

        val body = JsonObject().apply {
            add("context", webRemixContext())
            if (finalContinuation != null) {
                addProperty("continuation", finalContinuation)
            } else {
                finalBrowseId?.let { addProperty("browseId", it) }
                params?.let { addProperty("params", it) }
            }
        }
        post("$BASE_URL/browse", body, ClientType.WEB_REMIX)
    }

    /**
     * Player endpoint specifically for fetching music configuration with WEB_REMIX
     * Used for retrieving authentic playback position (watch history resume).
     */
    suspend fun playerWebRemix(videoId: String): JsonObject = withContext(Dispatchers.IO) {
        // WEB_REMIX rejects even metadata without the current player signature timestamp.
        // The facade coalesces this preparation and POST for tracking, loudness, and resume.
        val signatureTimestamp = try {
            NewPipeDownloader.getInstance().runExtraction(5_000L, background = true) {
                NewPipeStreamExtractor.ensureInitialized()
                org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val body = JsonObject().apply {
            add("context", webRemixContext())
            addProperty("videoId", videoId)
            addProperty("contentCheckOk", true)
            addProperty("racyCheckOk", true)
            signatureTimestamp?.let { timestamp ->
                add("playbackContext", JsonObject().apply {
                    add("contentPlaybackContext", JsonObject().apply { addProperty("signatureTimestamp", timestamp) })
                })
            }
        }
        post("$BASE_URL/player", body, ClientType.WEB_REMIX, background = true)
    }

    /** Try direct mobile audio before paying for a full NewPipe extraction. */
    suspend fun player(videoId: String?, playlistId: String? = null, onMetadata: (PlayerResult) -> Unit = {}): JsonObject = withContext(Dispatchers.IO) {
        if (videoId == null) return@withContext JsonObject()

        suspend fun request(type: ClientType): JsonObject = when (type) {
            ClientType.ANDROID -> playerWithClient(
            videoId, playlistId,
            clientType = ClientType.ANDROID,
            clientName = "ANDROID", clientVersion = "20.10.38",
            userAgent = ANDROID_UA,
            baseUrl = YOUTUBE_BASE_URL,
            extraContext = { ctx ->
                ctx.addProperty("androidSdkVersion", 30)
                ctx.addProperty("osName", "Android")
                ctx.addProperty("osVersion", "11")
                ctx.addProperty("platform", "MOBILE")
            }
            )
            ClientType.IOS -> playerWithClient(
            videoId, playlistId,
            clientType = ClientType.IOS,
            clientName = "IOS", clientVersion = "20.10.4",
            userAgent = IOS_UA,
            baseUrl = YOUTUBE_BASE_URL,
            extraContext = { ctx ->
                ctx.addProperty("deviceMake", "Apple")
                ctx.addProperty("deviceModel", "iPhone16,2")
                ctx.addProperty("osName", "iPhone")
                ctx.addProperty("osVersion", "18.3.2.22D82")
                ctx.addProperty("platform", "MOBILE")
            }
            )
            else -> JsonObject()
        }

        // Keep the common fast Android path cheap, then hedge with IOS if it has not returned.
        coroutineScope {
            val android = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { request(ClientType.ANDROID) }
            val ios = async {
                delay(350L)
                request(ClientType.IOS)
            }
            var androidDone = false
            var iosDone = false
            var androidResult = JsonObject()
            var iosResult = JsonObject()
            while (!androidDone || !iosDone) {
                val (type, response) = select<Pair<ClientType, JsonObject>> {
                    if (!androidDone) android.onAwait { ClientType.ANDROID to it }
                    if (!iosDone) ios.onAwait { ClientType.IOS to it }
                }
                if (type == ClientType.ANDROID) {
                    androidResult = response
                    androidDone = true
                } else {
                    iosResult = response
                    iosDone = true
                }
                InnerTubeParser.parsePlayerMetadata(response)?.takeIf { it.videoId == videoId }?.let(onMetadata)
                if (isPlayerResponseValid(response)) {
                    Log.d(TAG, "Player success with native $type core client")
                    android.cancel()
                    ios.cancel()
                    return@coroutineScope response
                }
                logPlayerFailure(type.name, response)
            }
            Log.w(TAG, "Native player clients returned no usable audio formats")
            if (androidResult.entrySet().isNotEmpty()) androidResult else iosResult
        }
    }

    /**
     * Generic InnerTube player request with configurable client.
     */
    private suspend fun playerWithClient(
        videoId: String,
        playlistId: String?,
        clientType: ClientType,
        clientName: String,
        clientVersion: String,
        userAgent: String,
        baseUrl: String,
        extraContext: (JsonObject) -> Unit = {}
    ): JsonObject = withContext(Dispatchers.IO) {
        val clientContext = JsonObject().apply {
            addProperty("clientName", clientName)
            addProperty("clientVersion", clientVersion)
            addProperty("hl", Locale.getDefault().language)
            addProperty("gl", Locale.getDefault().country.ifEmpty { "US" })
            visitorData?.let { addProperty("visitorData", it) }
            extraContext(this)
        }
        val context = JsonObject().apply { add("client", clientContext) }

        val body = JsonObject().apply {
            add("context", context)
            addProperty("videoId", videoId)
            playlistId?.let { addProperty("playlistId", it) }
            addProperty("contentCheckOk", true)
            addProperty("racyCheckOk", true)
        }

        val mediaType = JSON_MEDIA_TYPE.toMediaType()
        val requestBody = gson.toJson(body).toRequestBody(mediaType)

        val headerMap = buildHeaders(clientType, isYoutube = baseUrl == YOUTUBE_BASE_URL)

        val request = Request.Builder()
            .url("$baseUrl/player?prettyPrint=false")
            .post(requestBody)
            .apply {
                headerMap.forEach { (k, v) -> header(k, v) }
                header("User-Agent", userAgent)
                visitorData?.let { header("X-Goog-Visitor-Id", it) }
            }
            .build()

        return@withContext try {
            val responseBody = httpClient.newCall(request).awaitResponseText()
            JsonParser.parseString(responseBody).asJsonObject
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Player $clientName failed: ${e.message}")
            JsonObject()
        }
    }


    // ========== Validation ==========

    internal fun isPlayerResponseValid(response: JsonObject): Boolean {
        if (response.entrySet().isEmpty()) return false
        val status = response.path("playabilityStatus.status").textValue()
        val streamingData = response.path("streamingData")
        if (status != "OK") return false
        // A muxed-only or empty ANDROID response must not prevent the IOS audio attempt.
        return listOf("adaptiveFormats", "formats").any { key ->
            streamingData.path(key)?.takeIf { it.isJsonArray }?.asJsonArray?.any { item ->
                item.path("mimeType").textValue()?.startsWith("audio/") == true &&
                    listOf("url", "signatureCipher", "cipher").any { field ->
                        item.path(field).textValue() != null
                    }
            } == true
        }
    }

    private fun logPlayerFailure(clientName: String, response: JsonObject) {
        val status = response.path("playabilityStatus.status").textValue()
        val reason = response.path("playabilityStatus.reason").textValue()
        val hasStreamingData = response.has("streamingData")
        val streamKeys = response.path("streamingData")?.takeIf { it.isJsonObject }?.asJsonObject?.keySet()?.joinToString() ?: "none"
        Log.w(TAG, "$clientName player failed — status=$status, reason=$reason, hasStreamingData=$hasStreamingData, streamKeys=[$streamKeys]")
    }

    /**
     * Next endpoint — get queue, related songs, lyrics endpoint
     */
    suspend fun next(
        videoId: String?,
        playlistId: String? = null,
        playlistSetVideoId: String? = null,
        index: Int? = null,
        params: String? = null,
        continuation: String? = null
    ): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
            if (continuation != null) {
                addProperty("continuation", continuation)
            } else {
                videoId?.let { addProperty("videoId", it) }
                playlistId?.let { addProperty("playlistId", it) }
                playlistSetVideoId?.let { addProperty("playlistSetVideoId", it) }
                index?.let { addProperty("index", it) }
                params?.let { addProperty("params", it) }
            }
        }
        post("$BASE_URL/next", body, ClientType.WEB_REMIX)
    }

    /**
     * Next endpoint with standard ANDROID client for robust metadata/engagement parsing.
     */
    suspend fun nextAndroid(videoId: String? = null, continuation: String? = null): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", androidContext())
            if (continuation != null) {
                addProperty("continuation", continuation)
            } else {
                videoId?.let { addProperty("videoId", it) }
            }
        }
        post("$YOUTUBE_BASE_URL/next", body, ClientType.ANDROID)
    }

    /**
     * Next endpoint using standard YouTube Web host for un-obfuscated guest likes count extraction.
     */
    suspend fun nextYoutubeWeb(videoId: String? = null, continuation: String? = null): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webContext())
            if (continuation != null) {
                addProperty("continuation", continuation)
            } else {
                videoId?.let { addProperty("videoId", it) }
            }
        }
        post("$YOUTUBE_BASE_URL/next", body, ClientType.WEB)
    }


    /**
     * Account menu endpoint — used to fetch user's profile data
     */
    suspend fun accountMenu(): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
        }
        post("$BASE_URL/account/account_menu", body, ClientType.WEB_REMIX)
    }

    // ========== HTTP Layer ==========
 
    private suspend fun post(url: String, body: JsonObject, clientType: ClientType, background: Boolean = false): JsonObject = withContext(Dispatchers.IO) {
        val mediaType = JSON_MEDIA_TYPE.toMediaType()
        val requestBody = gson.toJson(body).toRequestBody(mediaType)
 
        val requestBuilder = Request.Builder()
            .url("$url?key=$INNER_TUBE_API_KEY&prettyPrint=false")
            .post(requestBody)
 
        val isYoutube = url.contains("www.youtube.com")
        buildHeaders(clientType, isYoutube).forEach { (key, value) ->
            requestBuilder.header(key, value)
        }
 
        val request = requestBuilder.build()
 
        val responseBody = (if (background) SharedHttpClients.backgroundApi else httpClient).newCall(request).awaitResponseText()
        val parsed = JsonParser.parseString(responseBody).asJsonObject
        if (clientType == ClientType.WEB_REMIX || clientType == ClientType.WEB) {
            parsed.getAsJsonObject("responseContext")
                ?.get("visitorData")?.asString?.let {
                    if (visitorData == null) visitorData = it
                }
        }
        parsed
    }

    /**
     * Like a video/song to influence preferences/recap on YouTube Music
     */
    suspend fun like(videoId: String, playlist: Boolean = false): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
            val target = JsonObject().apply {
                addProperty(if (playlist) "playlistId" else "videoId", videoId)
            }
            add("target", target)
        }
        post("$BASE_URL/like/like", body, ClientType.WEB_REMIX)
    }

    /**
     * Dislike a video/song on YouTube Music
     */
    suspend fun dislike(videoId: String): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
            val target = JsonObject().apply {
                addProperty("videoId", videoId)
            }
            add("target", target)
        }
        post("$BASE_URL/like/dislike", body, ClientType.WEB_REMIX)
    }

    /**
     * Remove a like to sync preference state
     */
    suspend fun removeLike(videoId: String): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
            val target = JsonObject().apply {
                addProperty("videoId", videoId)
            }
            add("target", target)
        }
        post("$BASE_URL/like/removelike", body, ClientType.WEB_REMIX)
    }

    // ========== Playlist Management ==========

    /**
     * Create a new playlist on the user's YouTube Music account.
     */
    suspend fun createPlaylist(
        title: String,
        description: String = "",
        privacyStatus: String = "PRIVATE", // PRIVATE, PUBLIC, UNLISTED
        videoIds: List<String> = emptyList()
    ): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
            addProperty("title", title)
            addProperty("description", description)
            addProperty("privacyStatus", privacyStatus)
            if (videoIds.isNotEmpty()) {
                val arr = com.google.gson.JsonArray()
                videoIds.forEach { arr.add(it) }
                add("videoIds", arr)
            }
        }
        post("$BASE_URL/playlist/create", body, ClientType.WEB_REMIX)
    }

    /**
     * Delete a playlist from the user's YouTube Music library.
     */
    suspend fun deletePlaylist(playlistId: String): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
            addProperty("playlistId", playlistId)
        }
        post("$BASE_URL/playlist/delete", body, ClientType.WEB_REMIX)
    }

    /**
     * Add songs to an existing playlist on YouTube Music.
     */
    suspend fun addToPlaylist(playlistId: String, videoIds: List<String>): JsonObject = withContext(Dispatchers.IO) {
        val actions = com.google.gson.JsonArray()
        videoIds.forEach { videoId ->
            val action = JsonObject().apply {
                addProperty("action", "ACTION_ADD_VIDEO")
                addProperty("addedVideoId", videoId)
            }
            actions.add(action)
        }
        val body = JsonObject().apply {
            add("context", webRemixContext())
            addProperty("playlistId", playlistId)
            add("actions", actions)
        }
        post("$BASE_URL/browse/edit_playlist", body, ClientType.WEB_REMIX)
    }

    suspend fun editPlaylist(playlistId: String, action: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val body = JsonObject().apply {
            add("context", webRemixContext())
            addProperty("playlistId", playlistId.removePrefix("VL"))
            add("actions", com.google.gson.JsonArray().apply { add(action) })
        }
        post("$BASE_URL/browse/edit_playlist", body, ClientType.WEB_REMIX)
    }

    // ========== Subscriptions ==========

    /**
     * Subscribe to a YouTube Music artist channel.
     */
    suspend fun subscribe(channelId: String): JsonObject = withContext(Dispatchers.IO) {
        val channelIds = com.google.gson.JsonArray().apply { add(channelId) }
        val body = JsonObject().apply {
            add("context", webRemixContext())
            add("channelIds", channelIds)
        }
        post("$BASE_URL/subscription/subscribe", body, ClientType.WEB_REMIX)
    }

    /**
     * Unsubscribe from a YouTube Music artist channel.
     */
    suspend fun unsubscribe(channelId: String): JsonObject = withContext(Dispatchers.IO) {
        val channelIds = com.google.gson.JsonArray().apply { add(channelId) }
        val body = JsonObject().apply {
            add("context", webRemixContext())
            add("channelIds", channelIds)
        }
        post("$BASE_URL/subscription/unsubscribe", body, ClientType.WEB_REMIX)
    }

    private fun parseCookieMap(cookie: String): Map<String, String> {
        return cookie.split(";").mapNotNull {
            val parts = it.split("=", limit = 2)
            if (parts.size == 2) parts[0].trim() to parts[1].trim() else null
        }.toMap()
    }

    private fun sha1(input: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-1")
        val bytes = md.digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    enum class ClientType {
        WEB_REMIX,
        WEB,
        IOS,
        ANDROID,
        ANDROID_MUSIC
    }
}
