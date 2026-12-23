package com.lumen.audio.data.deezer

import android.util.Log
import com.lumen.audio.data.sourcepool.TrackMatching
import com.lumen.audio.data.sourcepool.poolAuthFailureReason
import com.lumen.audio.data.sourcepool.requirePoolAuthorization
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import com.lumen.audio.data.innertube.awaitResponseText

object DeezerAudioProvider {

    private const val TAG = "DeezerAudioProvider"
    private const val SEARCH_LIMIT = 10
    private const val SEARCH_CACHE_MS = 10 * 60 * 1000L
    private const val STREAM_CACHE_MS = 30 * 60 * 1000L
    private const val FAILURE_CACHE_MS = 10 * 60 * 1000L
    private const val SESSION_TTL_MS = 45 * 60 * 1000L

    private const val GATEWAY = "https://www.deezer.com/ajax/gw-light.php"
    private const val MEDIA_ENDPOINT = "https://media.deezer.com/v1/get_url"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private const val MIME_FLAC = "audio/flac"
    private const val MIME_MPEG = "audio/mpeg"

    const val FORMAT_FLAC = "FLAC"
    const val FORMAT_MP3_320 = "MP3_320"
    const val FORMAT_MP3_128 = "MP3_128"

    /** Historical fixed salt from the Deezer web player; used when the CDN serves BF_CBC_STRIPE. */
    const val SALT_FALLBACK = "g4el58wc0zvf9na1"

    private val FORMAT_TIERS = listOf(FORMAT_FLAC, FORMAT_MP3_320, FORMAT_MP3_128)
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaTypeOrNull()

    private val client = com.lumen.audio.data.innertube.SharedHttpClients.api.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .build()

    private suspend fun okhttp3.Call.awaitJson(): JSONObject = JSONObject(awaitResponseText()).requirePoolAuthorization()

    data class Account(
        val arl: String,
        val premium: Boolean = true
    )

    data class AccountInfo(
        val name: String,
        val lossless: Boolean
    )

    private val accounts = AccountContexts(::AccountCache)

    fun setManualArl(arl: String?, premium: Boolean = false) = accounts.configure(arl, premium)

    fun hasAccounts(): Boolean = accounts.hasConfiguredAccount

    @JvmStatic fun verifyArl(arl: String): AccountInfo? = kotlinx.coroutines.runBlocking { verifyArlSuspend(arl) }

    suspend fun verifyArlSuspend(arl: String): AccountInfo? = try {
        val json = gateway(arl.trim(), apiToken = "", method = "deezer.getUserData", payload = null) ?: return null
        val user = json.optJSONObject("results")?.optJSONObject("USER") ?: return null
        if (user.optLong("USER_ID", 0L) == 0L) return null
        val options = user.optJSONObject("OPTIONS")
        val name = sequenceOf(
            user.optString("BLOG_NAME"),
            user.optString("FIRSTNAME"),
            user.optString("EMAIL")
        ).firstOrNull { it.isNotBlank() } ?: "Deezer"

        AccountInfo(
            name = name,
            lossless = options?.optBoolean("web_lossless", false) == true ||
                    options?.optBoolean("mobile_lossless", false) == true
        )
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (error: Exception) { Log.w(TAG, "ARL verification failed (${error.javaClass.simpleName})"); null }

    private data class Session(
        val arl: String,
        val apiToken: String,
        val licenseToken: String,
        val lossless: Boolean,
        val establishedAt: Long
    )

    data class Resolved(
        val uri: String,
        val mimeType: String,
        val codecs: String,
        val contentLength: Long?,
        val label: String,
        val matchedTitle: String,
        val matchedArtist: String?,
        val matchedAlbum: String?,
        val matchedDurationMs: Long?,
        val sampleRate: Int?,
        val bitDepth: Int?,
        val key: String? = null,
        val salt: String? = null
    )

    private class CachedStream(
        val stream: Resolved,
        val expiresAt: Long
    )

    private class AccountCache {
        val session = AtomicReference<Session?>()
        val matches = ConcurrentHashMap<String, Pair<TrackMatching.Candidate?, Long>>()
        val streams = ConcurrentHashMap<String, CachedStream>()
        val failures = ConcurrentHashMap<String, Long>()
    }

    internal class AccountContexts<Cache>(private val newCache: () -> Cache) {
        private class Context<Cache>(val account: Account, val cache: Cache)
        @Volatile private var configured: Context<Cache>? = null
        val hasConfiguredAccount: Boolean get() = configured != null

        @Synchronized fun configure(arl: String?, premium: Boolean) {
            val next = arl?.trim()?.takeIf(String::isNotEmpty)?.let { Account(it, premium) }
            if (next != configured?.account) configured = next?.let { Context(it, newCache()) }
        }

        suspend fun <Result> use(explicitArl: String?, resolve: suspend (Account, Cache) -> Result?): Result? {
            val current = configured
            val requested = explicitArl?.trim().orEmpty()
            val selected = if (requested.isEmpty() || requested == current?.account?.arl) {
                current ?: return null
            } else {
                Context(Account(requested), newCache())
            }
            val result = resolve(selected.account, selected.cache)
            return result.takeIf { selected !== current || selected === configured }
        }
    }

    data class Query(
        val mediaId: String,
        val title: String,
        val artists: List<String>,
        val album: String?,
        val durationMs: Long?,
        val isrc: String? = null
    )

    private fun Query.cacheKey(): String =
        listOf(mediaId, title.lowercase(), artists.joinToString(",").lowercase(), album.orEmpty().lowercase())
            .joinToString("|")

    @JvmStatic @JvmOverloads fun resolve(
        title: String,
        artist: String,
        durationSeconds: Long?,
        customArl: String? = null,
        isCurrent: () -> Boolean = { true }
    ): Resolved? = kotlinx.coroutines.runBlocking { resolveSuspend(title, artist, durationSeconds, customArl, isCurrent) }

    @JvmOverloads suspend fun resolveSuspend(
        title: String,
        artist: String,
        durationSeconds: Long?,
        customArl: String? = null,
        isCurrent: () -> Boolean = { true },
        onAuthFailure: (String) -> Unit = {}
    ): Resolved? {
        val query = Query(
            mediaId = "",
            title = title,
            artists = if (artist.isNotBlank()) listOf(artist) else emptyList(),
            album = null,
            durationMs = durationSeconds?.times(1000L)
        )
        return accounts.use(customArl) { account, cache -> resolveSuspend(query, FORMAT_FLAC, account, cache, isCurrent, onAuthFailure) }
            ?.takeIf { isCurrent() }
    }

    @JvmStatic @JvmOverloads fun resolve(query: Query, format: String = FORMAT_FLAC): Resolved? = kotlinx.coroutines.runBlocking { resolveSuspend(query, format) }

    @JvmOverloads suspend fun resolveSuspend(query: Query, format: String = FORMAT_FLAC): Resolved? =
        accounts.use(null) { account, cache -> resolveSuspend(query, format, account, cache) }

    private suspend fun resolveSuspend(
        query: Query,
        format: String,
        account: Account,
        cache: AccountCache,
        isCurrent: () -> Boolean = { true },
        onAuthFailure: (String) -> Unit = {}
    ): Resolved? {
        if (!isCurrent()) return null
        val now = System.currentTimeMillis()
        val cacheKey = query.cacheKey() + ":" + format

        cache.streams[cacheKey]?.let { cached ->
            if (cached.expiresAt > now) return cached.stream
            cache.streams.remove(cacheKey, cached)
        }
        cache.failures[cacheKey]?.let { failedUntil ->
            if (failedUntil > now) return null
            cache.failures.remove(cacheKey, failedUntil)
        }

        val session = try { session(account, cache, isCurrent) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (isCurrent()) poolAuthFailureReason(error)?.let(onAuthFailure)
                Log.w(TAG, "Failed to establish session (${error.javaClass.simpleName})")
                null
            } ?: return null

        val match = try { matchTrack(session, query, cache, isCurrent) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (isCurrent()) poolAuthFailureReason(error)?.let(onAuthFailure)
                Log.w(TAG, "Search match failed (${error.javaClass.simpleName})")
                null
            } ?: return null

        val trackId = match.id
        val media = try { requestUrl(session, trackId, format, isCurrent) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (isCurrent()) poolAuthFailureReason(error)?.let(onAuthFailure)
                Log.w(TAG, "requestUrl failed (${error.javaClass.simpleName})")
                null
            }

        if (media == null) {
            if (!isCurrent()) return null
            cache.session.compareAndSet(session, null)
            cache.failures[cacheKey] = now + FAILURE_CACHE_MS
            return null
        }

        val stream = Resolved(
            uri = media.url,
            mimeType = if (media.flac) MIME_FLAC else MIME_MPEG,
            codecs = if (media.flac) "flac" else "mp3",
            contentLength = media.contentLength,
            label = when (media.format.uppercase()) {
                FORMAT_FLAC -> "Deezer FLAC"
                FORMAT_MP3_320 -> "Deezer MP3 320"
                FORMAT_MP3_128 -> "Deezer MP3 128"
                else -> "Deezer"
            },
            matchedTitle = match.title,
            matchedArtist = match.artists.firstOrNull(),
            matchedAlbum = match.album,
            matchedDurationMs = match.durationMs,
            sampleRate = if (media.flac) 44_100 else null,
            bitDepth = if (media.flac) 16 else null,
            key = if (media.encrypted) trackId else null,
            salt = if (media.encrypted) SALT_FALLBACK else null
        )
        if (!isCurrent()) return null
        cache.streams[cacheKey] = CachedStream(stream, now + STREAM_CACHE_MS)
        return stream
    }

    private suspend fun session(account: Account, cache: AccountCache, isCurrent: () -> Boolean): Session? {
        val now = System.currentTimeMillis()
        val previous = cache.session.get()
        if (previous != null && now - previous.establishedAt < SESSION_TTL_MS) return previous

        val json = gateway(account.arl, apiToken = "", method = "deezer.getUserData", payload = null, isCurrent = isCurrent) ?: return null
        val results = json.optJSONObject("results")
        val user = requireNotNull(results?.optJSONObject("USER")) { "no USER in session payload" }

        if (user.optLong("USER_ID", 0L) == 0L) {
            throw IllegalStateException("ARL rejected by gateway")
        }

        val options = requireNotNull(user.optJSONObject("OPTIONS")) { "no OPTIONS in session payload" }
        val licenseToken = options.optString("license_token")
        require(licenseToken.isNotBlank()) { "no license_token in session" }

        val apiToken = results?.optString("checkForm").orEmpty()
        require(apiToken.isNotBlank()) { "no api token in session" }

        val lossless = options.optBoolean("web_lossless", false) ||
                options.optBoolean("mobile_lossless", false)

        val session = Session(
            arl = account.arl,
            apiToken = apiToken,
            licenseToken = licenseToken,
            lossless = lossless,
            establishedAt = now
        )
        if (!isCurrent()) return null
        return if (cache.session.compareAndSet(previous, session)) session else cache.session.get() ?: session
    }

    private suspend fun gateway(
        arl: String,
        apiToken: String,
        method: String,
        payload: JSONObject?,
        isCurrent: () -> Boolean = { true }
    ): JSONObject? {
        val url = GATEWAY.toHttpUrl()
            .newBuilder()
            .addQueryParameter("method", method)
            .addQueryParameter("input", "3")
            .addQueryParameter("api_version", "1.0")
            .addQueryParameter("api_token", apiToken)
            .build()
        val body = (payload ?: JSONObject()).toString().toRequestBody(JSON_MEDIA)
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Cookie", "arl=$arl")
            .post(body)
            .build()
        if (!isCurrent()) return null
        return client.newCall(request).awaitJson()
    }

    private suspend fun matchTrack(session: Session, query: Query, cache: AccountCache, isCurrent: () -> Boolean): TrackMatching.Candidate? {
        val key = query.cacheKey()
        val now = System.currentTimeMillis()
        cache.matches[key]?.let { cached ->
            val (candidate, expiresAt) = cached
            if (expiresAt > now) return candidate
            cache.matches.remove(key, cached)
        }

        query.isrc?.takeIf { it.isNotBlank() }?.let { isrc ->
            val exact = try { lookupByIsrc(isrc, isCurrent) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            if (!isCurrent()) return null
            if (exact != null) {
                cache.matches[key] = exact to (now + SEARCH_CACHE_MS)
                return exact
            }
        }

        val terms = listOf(query.title) + query.artists.take(1)
        val payload = JSONObject()
            .put("query", terms.joinToString(" ").trim())
            .put("start", 0)
            .put("nb", SEARCH_LIMIT)
        val json = gateway(session.arl, session.apiToken, "search.music", payload, isCurrent) ?: return null
        val data = json.optJSONObject("results")?.optJSONArray("data") ?: JSONArray()

        val candidates = (0 until data.length()).mapNotNull { i ->
            val obj = data.optJSONObject(i) ?: return@mapNotNull null
            val id = obj.optString("SNG_ID").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            TrackMatching.Candidate(
                id = id,
                title = obj.optString("SNG_TITLE"),
                artists = listOfNotNull(obj.optString("ART_NAME").takeIf { it.isNotBlank() }),
                album = obj.optString("ALB_TITLE").takeIf { it.isNotBlank() },
                durationMs = obj.optLong("DURATION", 0L).takeIf { it > 0L }?.times(1000L)
            )
        }

        val best = TrackMatching.best(
            target = TrackMatching.Target(
                title = query.title,
                artists = query.artists,
                album = query.album,
                durationMs = query.durationMs
            ),
            candidates = candidates
        )
        if (!isCurrent()) return null
        cache.matches[key] = best to (now + SEARCH_CACHE_MS)
        return best
    }

    private suspend fun lookupByIsrc(isrc: String, isCurrent: () -> Boolean): TrackMatching.Candidate? {
        val req = Request.Builder()
            .url("https://api.deezer.com/track/isrc:${URLEncoder.encode(isrc, "UTF-8")}")
            .header("Accept", "application/json")
            .build()
        if (!isCurrent()) return null
        val obj = client.newCall(req).awaitJson()
        if (obj.has("error")) return null
        val id = obj.optLong("id", 0L).takeIf { it > 0L }?.toString() ?: return null
        val title = obj.optString("title").takeIf { it.isNotBlank() } ?: return null
        val artist = obj.optJSONObject("artist")?.optString("name")?.takeIf { it.isNotBlank() }
        val album = obj.optJSONObject("album")?.optString("title")?.takeIf { it.isNotBlank() }
        val durationMs = obj.optLong("duration", 0L).takeIf { it > 0L }?.times(1000L)
        return TrackMatching.Candidate(
            id = id,
            title = title,
            artists = listOfNotNull(artist),
            album = album,
            durationMs = durationMs
        )
    }

    private class Media(
        val url: String,
        val flac: Boolean,
        val format: String,
        val contentLength: Long?,
        val encrypted: Boolean
    )

    private suspend fun requestUrl(
        session: Session,
        trackId: String,
        format: String,
        isCurrent: () -> Boolean
    ): Media? {
        val trackJson = gateway(
            session.arl,
            session.apiToken,
            "song.getData",
            JSONObject().put("sng_id", trackId),
            isCurrent
        ) ?: return null
        val trackToken = trackJson.optJSONObject("results")?.optString("TRACK_TOKEN").orEmpty()
        if (trackToken.isBlank()) return null

        val requested = if (format == FORMAT_FLAC && !session.lossless) FORMAT_MP3_320 else format
        val formats = FORMAT_TIERS.dropWhile { it != requested }.ifEmpty { listOf(FORMAT_MP3_320, FORMAT_MP3_128) }
        val formatArray = JSONArray()
        // Encrypted stripes are the tier Deezer serves to web sessions; the playback datasource
        // decrypts them in memory. NONE is requested as a fallback for tiers that stream plain.
        formats.forEach { tier ->
            formatArray.put(JSONObject().put("cipher", "BF_CBC_STRIPE").put("format", tier))
        }
        val mediaArray = JSONArray().put(
            JSONObject()
                .put("type", "FULL")
                .put("formats", formatArray)
        )
        val cipherPayload = JSONObject()
            .put("license_token", session.licenseToken)
            .put("media", mediaArray)
            .put("track_tokens", JSONArray().put(trackToken))

        val request = Request.Builder()
            .url(MEDIA_ENDPOINT)
            .header("User-Agent", USER_AGENT)
            .header("Cookie", "arl=${session.arl}")
            .post(cipherPayload.toString().toRequestBody(JSON_MEDIA))
            .build()

        if (!isCurrent()) return null
        val json = client.newCall(request).awaitJson()

        val first = json.optJSONArray("data")?.optJSONObject(0) ?: return null
        val media = first.optJSONArray("media")?.optJSONObject(0) ?: return null
        val cipher = media.optJSONObject("cipher")?.optString("type") ?: media.optString("cipher")
        val encrypted = cipher.equals("BF_CBC_STRIPE", ignoreCase = true)
        // A gated cipher we cannot decrypt must never surface as a plain URL.
        if (cipher.isNotEmpty() && !encrypted && !cipher.equals("NONE", ignoreCase = true)) return null
        val source = media.optJSONArray("sources")?.optJSONObject(0) ?: return null
        val url = source.optString("url").takeIf { it.isNotBlank() } ?: return null

        val servedFormat = media.optString("format")
        val flac = servedFormat.equals(FORMAT_FLAC, ignoreCase = true)

        val sizeField = "FILESIZE_${servedFormat.uppercase()}"
        val results = trackJson.optJSONObject("results")
        val contentLength = results?.optString(sizeField)?.toLongOrNull()?.takeIf { it > 0L }
            ?: results?.optString("FILESIZE")?.toLongOrNull()?.takeIf { it > 0L }

        return Media(url = url, flac = flac, format = servedFormat, contentLength = contentLength, encrypted = encrypted)
    }
}
