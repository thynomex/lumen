package com.lumen.audio.data.sourcepool

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import com.lumen.audio.BuildConfig
import com.lumen.audio.data.deezer.DeezerAudioProvider
import com.lumen.audio.data.deezer.DeezerStreamUri
import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.innertube.InnerTubeHttpException
import com.lumen.audio.data.innertube.StreamData
import com.lumen.audio.data.innertube.awaitResponseText
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import com.lumen.audio.service.dac.DacSettings
import com.lumen.audio.service.dac.UsbDacManager
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import java.io.StringReader

internal enum class HiFiProvider(val id: String, val label: String) {
    QOBUZ("qobuz", "Qobuz"), SAAVN("saavn", "JioSaavn"), TIDAL("tidal", "TIDAL"), DEEZER("deezer", "Deezer"), KOUZU("kouzu", "Kouzu MLS");

    companion object {
        fun ordered(raw: String?): List<HiFiProvider> {
            val saved = raw.orEmpty().split(',').mapNotNull { id ->
                entries.find { it.id == id.trim().lowercase() || id == "mls" && it == KOUZU }
            }
            return (saved + entries).distinct()
        }
    }
}

internal const val PREFER_HIGH_FIDELITY = "prefer_high_fidelity"

internal fun preferHiRes(quality: String?, usb: Boolean, bitPerfect: Boolean): Boolean =
    usb || bitPerfect || quality?.lowercase() in setOf("high", "highest", "hi-res")

internal fun shouldUseLosslessCandidate(isFlac: Boolean, deferLossyFallback: Boolean): Boolean =
    isFlac || !deferLossyFallback

/** Stable ordering preserves the user's priorities inside each capability group. */
internal fun List<HiFiProvider>.playbackOrder(preferHiRes: Boolean): List<HiFiProvider> =
    if (!preferHiRes) this else sortedByDescending { it == HiFiProvider.QOBUZ || it == HiFiProvider.TIDAL }

/** Accept an unprotected progressive audio file only. Do not treat an adaptive stream as a single file. */
internal fun directMpdAudioUrl(text: String): String? {
    if (text.length !in 1..131072 || "<!DOCTYPE" in text || "<!ENTITY" in text) return null
    return runCatching {
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        parser.setEntityResolver { _, _ -> throw org.xml.sax.SAXException("External references are unsupported") }
        val root = parser.parse(InputSource(StringReader(text))).documentElement ?: return null
        if (root.localName != "MPD" || root.getAttribute("type") == "dynamic") return null
        for (name in listOf("ContentProtection", "SegmentTemplate", "SegmentList")) {
            if (root.getElementsByTagNameNS("*", name).length != 0) return null
        }
        val bases = root.getElementsByTagNameNS("*", "BaseURL")
        for (index in 0 until bases.length) {
            val element = bases.item(index)
            var parent = element.parentNode
            var audio = true
            while (parent is org.w3c.dom.Element) {
                if (parent.getAttribute("contentType") == "video" || parent.getAttribute("mimeType").startsWith("video/")) {
                    audio = false
                    break
                }
                parent = parent.parentNode
            }
            if (!audio) continue
            val url = progressiveHttpsUrl(element.textContent.trim()) ?: continue
            if (!url.encodedPath.endsWith("/")) return url.toString()
        }
        null
    }.getOrNull()
}

internal object HiFiStreams {
    private val cooldown = PlaybackHostCooldown { android.os.SystemClock.elapsedRealtime() }
    private const val CHROME_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
    private val client = SharedHttpClients.api.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(4, TimeUnit.SECONDS).build()
    private val backgroundScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val streamUrls = object : LinkedHashMap<String, Pair<StreamData, Long>>(48, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<StreamData, Long>>?) = size > 96
    }
    private val streamAliases = object : LinkedHashMap<String, String>(48, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 96
    }
    private val recent = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 64
    }
    private val mlsRequests = object : LinkedHashMap<String, Long>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 256
    }
    @Synchronized fun providerFor(url: String): String? = recent[url]
    @Synchronized fun rejectIfResolved(url: String): Boolean {
        if (recent.remove(url) == null) return false
        cooldown.reject(url)
        // Expire cached copies as well, so a failed address cannot return after cooldown.
        val entries = streamUrls.entries.iterator()
        while (entries.hasNext()) {
            if (!usable(entries.next().value.first.url)) entries.remove()
        }
        streamAliases.entries.removeAll { it.value !in streamUrls }
        return true
    }

    private fun usable(url: String) = cooldown.usable(url)

    internal fun cacheKey(song: SongItem, stream: StreamData): String? {
        val mime = stream.mimeType.substringBefore(';').trim().lowercase(java.util.Locale.ROOT)
        if (song.videoId.isNullOrBlank() || !stream.isProgressive || !mime.startsWith("audio/") ||
            stream.audioQuality.isNullOrBlank()) return null
        val host = runCatching { java.net.URI(stream.url).host?.lowercase(java.util.Locale.ROOT) }.getOrNull() ?: return null
        if (host.isBlank()) return null
        val identity = listOf(song.videoId, stream.audioQuality, mime, stream.codec,
            stream.bitrate.toString(), stream.contentLength?.toString().orEmpty())
            .joinToString("|").toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(identity).joinToString("") { "%02x".format(it) }
        return "lumen:hifi:v1:$digest"
    }

    @Synchronized private fun cached(key: String): StreamData? {
        val stableKey = streamAliases[key] ?: return null
        val value = streamUrls[stableKey] ?: run { streamAliases.remove(key); return null }
        if (value.second <= System.currentTimeMillis()) { streamUrls.remove(stableKey); streamAliases.remove(key); return null }
        return value.first.takeIf { usable(it.url) }
    }

    private fun cacheLookupKey(prefs: SharedPreferences, song: SongItem, prefer: Boolean, forLosslessDownload: Boolean): String =
        listOf(song.videoId, prefer, forLosslessDownload, prefs.getString("audio_quality", "High"),
            prefs.getBoolean("force_opus", false), prefs.getBoolean("source_pool_lossless_streaming", true),
            prefs.getBoolean(PREFER_HIGH_FIDELITY, true), prefs.getString("lossless_priority_order", ""),
            prefs.getStringSet("lossless_disabled_providers", emptySet()).orEmpty().sorted().joinToString(",")).joinToString("|")

    internal fun cachedStream(context: Context, song: SongItem, forLosslessDownload: Boolean = false): StreamData? {
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (prefs.getBoolean("offline_only_mode", false) || prefs.getBoolean("data_saver", false) ||
            !forLosslessDownload && (!prefs.getBoolean("source_pool_lossless_streaming", true) || prefs.getBoolean("force_opus", false))) return null
        val prefer = prefs.getBoolean(PREFER_HIGH_FIDELITY, true) && preferHiRes(
            prefs.getString("audio_quality", "High"), UsbDacManager.state.value.usb, DacSettings.read(prefs).bitPerfect)
        val key = cacheLookupKey(prefs, song, prefer, forLosslessDownload)
        return cached(key)
    }

    /** Each provider checks the user's own entitlement. Only complete, directly playable media URLs leave this layer. */
    suspend fun resolve(context: Context, song: SongItem, forLosslessDownload: Boolean = false): StreamData? = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (prefs.getBoolean("offline_only_mode", false) || prefs.getBoolean("data_saver", false) ||
            !forLosslessDownload && (!prefs.getBoolean("source_pool_lossless_streaming", true) || prefs.getBoolean("force_opus", false))) return@withContext null
        val preferHiRes = prefs.getBoolean(PREFER_HIGH_FIDELITY, true) && preferHiRes(
            prefs.getString("audio_quality", "High"), UsbDacManager.state.value.usb, DacSettings.read(prefs).bitPerfect
        )
        val deferLossyFallback = prefs.getBoolean(PREFER_HIGH_FIDELITY, true)
        val cacheLookupKey = cacheLookupKey(prefs, song, preferHiRes, forLosslessDownload)
        val disabled = prefs.getStringSet("lossless_disabled_providers", emptySet()).orEmpty()
        val order = HiFiProvider.ordered(prefs.getString("lossless_priority_order", null))
            .filter { it.id !in disabled && !(forLosslessDownload && it == HiFiProvider.SAAVN) }
            .playbackOrder(preferHiRes)
        cached(cacheLookupKey)?.let { return@withContext it }
        whileOnline(prefs) {
            val poolRefresh = async(start = CoroutineStart.LAZY) { SourcePoolAccounts.refresh(context) }
            val forcedPoolRefresh = async(start = CoroutineStart.LAZY) { SourcePoolAccounts.refresh(context, force = true) }
            val jobs = order.map { provider -> async {
                try {
                    when (provider) {
                        HiFiProvider.KOUZU -> withTimeoutOrNull(4_000L) { mls(song)?.let(::StreamChoice) }
                        HiFiProvider.SAAVN -> withTimeoutOrNull(4_000L) { saavn(song)?.let(::StreamChoice) }
                        HiFiProvider.TIDAL -> tidal(context, song, poolRefresh, forcedPoolRefresh)
                        HiFiProvider.QOBUZ -> qobuz(context, song, poolRefresh, forcedPoolRefresh)
                        HiFiProvider.DEEZER -> deezer(context, song, poolRefresh, forcedPoolRefresh, forLosslessDownload)
                    }
                } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            } }
            try {
                fun StreamChoice.available() = current()?.takeIf { stream ->
                    !prefs.getBoolean("offline_only_mode", false) && usable(stream.url) &&
                        (!forLosslessDownload || isLosslessDownloadStream(stream))
                }
                val completion = kotlinx.coroutines.channels.Channel<Pair<Int, StreamChoice?>>(jobs.size)
                val watchers = jobs.mapIndexed { index, job ->
                    launch {
                        try {
                            val choice = job.await()
                            completion.send(index to choice)
                        }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { }
                    }
                }
                var fallback: StreamChoice? = null
                var pending = jobs.size
                var losslessGrace: kotlinx.coroutines.Job? = null
                val lossyDeadline = CompletableDeferred<Unit>()
                while (pending > 0) {
                    val result = select<Pair<Int, StreamChoice?>?> {
                        completion.onReceiveCatching { it.getOrNull() }
                        if (fallback != null) lossyDeadline.onAwait { null }
                    }
                    if (result == null) break
                    pending--
                    val choice = result.second
                    val candidate = choice?.available() ?: continue
                    if (candidate.mimeType.contains("flac", true) || !deferLossyFallback) {
                        val key = cacheKey(song, candidate)
                        val expiry = minOf(System.currentTimeMillis() + 10 * 60_000L,
                            com.lumen.audio.data.innertube.StreamCachePolicy.expiresAt(candidate.url, System.currentTimeMillis()))
                        synchronized(this@HiFiStreams) {
                            recent[candidate.url] = candidate.audioQuality.orEmpty()
                            if (key != null && expiry > System.currentTimeMillis()) {
                                streamUrls[key] = candidate to expiry
                                streamAliases[cacheLookupKey] = key
                            }
                        }
                        losslessGrace?.cancel()
                        watchers.forEach { it.cancel() }
                        completion.close()
                        return@whileOnline candidate
                    }
                    if (fallback == null) {
                        fallback = choice
                        losslessGrace = backgroundScope.launch { delay(450L); lossyDeadline.complete(Unit) }
                    }
                }
                losslessGrace?.cancel()
                watchers.forEach { it.cancel() }
                completion.close()
                val selected = fallback?.available()
                selected?.also {
                    val key = cacheKey(song, it)
                    val expiry = minOf(System.currentTimeMillis() + 10 * 60_000L,
                        com.lumen.audio.data.innertube.StreamCachePolicy.expiresAt(it.url, System.currentTimeMillis()))
                    synchronized(this@HiFiStreams) {
                        recent[it.url] = it.audioQuality.orEmpty()
                        if (key != null && expiry > System.currentTimeMillis()) {
                            streamUrls[key] = it to expiry
                            streamAliases[cacheLookupKey] = key
                        }
                    }
                }
            } finally {
                poolRefresh.cancel()
                forcedPoolRefresh.cancel()
                jobs.forEach { it.cancel() }
            }
        }
    }

    internal fun isLosslessDownloadStream(stream: StreamData): Boolean =
        stream.mimeType == "audio/flac" && progressiveHttpsUrl(stream.url) != null

    private class OfflineResolution : CancellationException()

    internal suspend fun <T> whileOnline(prefs: SharedPreferences, block: suspend CoroutineScope.() -> T?): T? = try {
        coroutineScope {
            val resolver = coroutineContext.job
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { settings, key ->
                if ((key == "offline_only_mode" || key == null) && settings.getBoolean("offline_only_mode", false)) {
                    resolver.cancel(OfflineResolution())
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            try {
                if (prefs.getBoolean("offline_only_mode", false)) null else block()
            } finally {
                prefs.unregisterOnSharedPreferenceChangeListener(listener)
            }
        }
    } catch (_: OfflineResolution) {
        currentCoroutineContext().ensureActive()
        null
    }

    private class StreamChoice(val stream: StreamData, val accounts: SourcePoolAccounts.Snapshot? = null) {
        fun current(): StreamData? = stream.takeIf { accounts == null || SourcePoolAccounts.isCurrent(accounts) }
    }

    private suspend fun <T> fromPool(
        poolRefresh: Deferred<Boolean>,
        forcedPoolRefresh: Deferred<Boolean>,
        accounts: (SourcePoolAccounts.Snapshot) -> List<T>,
        resolve: suspend (T, () -> Boolean, SourcePoolAccounts.Snapshot) -> StreamData?
    ): StreamChoice? {
        suspend fun pass(): StreamChoice? {
            val attempted = mutableSetOf<T>()
            repeat(128) {
                val snapshot = SourcePoolAccounts.snapshot
                val account = accounts(snapshot).firstOrNull { it !in attempted } ?: return null
                attempted.add(account)
                val choice = SourcePoolAccounts.withSnapshot(snapshot) { isCurrent ->
                    try {
                        resolve(account, isCurrent, snapshot)?.let { StreamChoice(it, snapshot) }
                    } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                }
                if (choice != null) return choice
            }
            return null
        }
        pass()?.let { return it }
        val exhausted = SourcePoolAccounts.snapshot
        poolRefresh.await()
        if (SourcePoolAccounts.snapshot !== exhausted) pass()?.let { return it }
        forcedPoolRefresh.await()
        return pass()
    }

    private suspend fun reportFailure(
        service: String, id: Long?, error: Throwable, isCurrent: () -> Boolean, snapshot: SourcePoolAccounts.Snapshot?
    ) {
        val reason = poolAuthFailureReason(error) ?: return
        if (id != null && snapshot != null && isCurrent()) SourcePoolAccounts.report(service, id, reason, snapshot)
    }

    private suspend fun accountAttempt(
        service: String, id: Long?, isCurrent: () -> Boolean, snapshot: SourcePoolAccounts.Snapshot?,
        resolve: suspend () -> StreamData?
    ): StreamData? = try {
        resolve()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        reportFailure(service, id, error, isCurrent, snapshot)
        null
    }

    private fun personalAccount(context: Context, service: String): JSONObject? = try {
        AudioProviderAccounts.read(context, service)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun json(endpoint: String, params: Map<String, String>, headers: Map<String, String> = emptyMap()): JSONObject {
        val url = endpoint.toHttpUrl().newBuilder().apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        val request = Request.Builder().url(url).header("Accept", "application/json").apply { headers.forEach { (key, value) -> header(key, value) } }
        return JSONObject(client.newCall(request.build()).awaitResponseText())
    }

    private fun stream(value: String?, mime: String, codec: String, provider: String, rate: Int = 0, size: Long? = null): StreamData? {
        val url = progressiveHttpsUrl(value) ?: return null
        // Some providers report FLAC sample rate in Hz. The encoded rate comes from the container.
        val bitrate = if (mime.equals("audio/flac", true)) 0 else rate
        return StreamData(url.toString(), mime, bitrate, size, provider, codec = codec, isProgressive = true)
    }

    internal fun deezerStream(match: DeezerAudioProvider.Resolved): StreamData? {
        val direct = stream(match.uri, match.mimeType, match.codecs, "Deezer", size = match.contentLength) ?: return null
        val key = match.key ?: return direct
        val wrapped = DeezerStreamUri.wrap(direct.url, key, match.salt) ?: return null
        return direct.copy(url = wrapped.toString())
    }

    private data class Candidate(val json: JSONObject, val title: String, val artist: String, val durationSec: Long)
    private fun best(song: SongItem, items: JSONArray?, candidate: (JSONObject) -> Candidate?): JSONObject? {
        var bestScore = TrackMatching.MIN_MATCH_SCORE - 1
        var winner: JSONObject? = null
        for (index in 0 until minOf(items?.length() ?: 0, 30)) {
            val item = items?.optJSONObject(index)?.let(candidate) ?: continue
            val score = TrackMatching.score(song.title, listOf(song.artist), item.title, item.artist,
                song.duration.takeIf { it > 0 }, item.durationSec.takeIf { it > 0 }?.times(1000))
            if (score > bestScore) { winner = item.json; bestScore = score }
        }
        return winner
    }

    private suspend fun mls(song: SongItem): StreamData? {
        val id = song.videoId?.takeIf { it.isNotBlank() } ?: return null
        val response = try { json("https://mls.kouzu.in/api/stream", mapOf("id" to id)) }
        catch (e: InnerTubeHttpException) { if (e.statusCode == 404) null else throw e }
        stream(response?.optString("lossless"), "audio/flac", "flac", "Kouzu MLS")?.let { return it }
        val now = System.currentTimeMillis()
        val enqueue = synchronized(mlsRequests) {
            val eligible = (mlsRequests[id] ?: 0L) <= now
            if (eligible) mlsRequests[id] = now + 30 * 60_000L
            eligible
        }
        if (enqueue) {
            val url = "https://mls.kouzu.in/api/stream/add".toHttpUrl().newBuilder().addQueryParameter("id", id).build()
            backgroundScope.launch {
                try { client.newCall(Request.Builder().url(url).build()).awaitResponseText() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { }
            }
        }
        return null
    }

    private suspend fun saavn(song: SongItem): StreamData? {
        val endpoint = "https://www.jiosaavn.com/api.php"
        val base = mapOf("_format" to "json", "_marker" to "0", "api_version" to "4", "ctx" to "android")
        val results = json(endpoint, base + mapOf("__call" to "search.getResults", "q" to "${song.title} ${song.artist}", "n" to "10"))
        val track = best(song, results.optJSONArray("results")) { item ->
            val info = item.optJSONObject("more_info") ?: return@best null
            val rights = info.optJSONObject("rights")
            if (info.optString("drm") == "1" || info.optString("is_pro_only") == "1" ||
                rights?.optString("code") == "1" || rights?.optString("reason")?.contains("pro only", true) == true ||
                info.optString("encrypted_media_url").isBlank()) return@best null
            val artist = info.optJSONObject("artistMap")?.optJSONArray("primary_artists")?.optJSONObject(0)?.optString("name")
                ?: info.optString("singers").ifBlank { item.optString("subtitle") }
            Candidate(item, item.optString("title"), artist, info.optLong("duration"))
        }?.optJSONObject("more_info") ?: return null
        // Ask Saavn for a playback URL in the user's region and the bitrate it advertises.
        val rate = if (track.optString("320kbps") == "true" || track.optString("320kbps") == "1") 320 else 160
        val auth = json(endpoint, base + mapOf("__call" to "song.generateAuthToken",
            "url" to track.optString("encrypted_media_url"), "bitrate" to rate.toString()))
        return stream(auth.optString("auth_url"), "audio/mp4", "aac", "JioSaavn", rate * 1000)
    }

    private suspend fun tidal(
        context: Context, song: SongItem, poolRefresh: Deferred<Boolean>, forcedPoolRefresh: Deferred<Boolean>
    ): StreamChoice? {
        // The user's own account resolves first; leased community accounts only fill the gap.
        val own = try { TidalDeviceAuth.current(context) }
            catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
        own?.let { account ->
            tidalStream(song, account.optString("access_token"), account.optString("country", "US"), "TIDAL")?.let { return StreamChoice(it) }
        }
        return fromPool(poolRefresh, forcedPoolRefresh, { it.tidal }) { lease, isCurrent, snapshot ->
            tidalStream(song, lease.token, lease.countryCode, "TIDAL", isCurrent, lease.poolId, snapshot)
        }
    }

    private suspend fun tidalStream(
        song: SongItem, accessToken: String, country: String, label: String,
        isCurrent: () -> Boolean = { true }, poolId: Long? = null, snapshot: SourcePoolAccounts.Snapshot? = null
    ): StreamData? = accountAttempt("tidal", poolId, isCurrent, snapshot) {
        if (accessToken.isBlank() || !isCurrent()) return@accountAttempt null
        val api = "https://api.tidal.com/v1"
        val headers = mapOf("Authorization" to "Bearer " + accessToken)
        val matches = json("$api/search/tracks", mapOf("countryCode" to country.ifBlank { "US" },
            "query" to "${song.title} ${song.artist}", "limit" to "10"), headers).requirePoolAuthorization()
        val track = best(song, matches.optJSONArray("items")) { Candidate(it, it.optString("title"),
            it.optJSONObject("artist")?.optString("name").orEmpty(), it.optLong("duration")) } ?: return@accountAttempt null
        for (quality in listOf("HI_RES_LOSSLESS", "HI_RES", "LOSSLESS")) {
            if (!isCurrent()) return@accountAttempt null
            val response = try { json("$api/tracks/${track.getLong("id")}/playbackinfopostpaywall",
                mapOf("audioquality" to quality, "playbackmode" to "STREAM", "assetpresentation" to "FULL"), headers).requirePoolAuthorization()
            } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) {
                if (poolAuthFailureReason(error) != null) throw error
                continue
            }
            val raw = response.optString("manifest").trim()
            if (raw.length > 131072) continue
            val text = when {
                raw.isBlank() || raw.startsWith("<") || raw.startsWith("{") -> raw
                else -> runCatching { String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8).trim() }.getOrNull() ?: continue
            }
            val manifest = if (text.startsWith("{")) runCatching { JSONObject(text) }.getOrNull() ?: continue else null
            if (manifest != null && !manifest.optString("encryptionType", "NONE").equals("NONE", true)) continue
            val value = if (text.startsWith("<")) directMpdAudioUrl(text) ?: continue
                else manifest?.optJSONArray("urls")?.optString(0) ?: response.optString("url")
            val actualQuality = response.optString("audioQuality", quality)
            val flac = manifest?.let { it.optString("codecs").contains("flac", true) || it.optString("mimeType").contains("flac", true) }
                ?: (actualQuality.contains("LOSSLESS") || actualQuality == "HI_RES")
            stream(value, if (flac) "audio/flac" else "audio/mp4", if (flac) "flac" else "aac", label)?.let { return@accountAttempt it }
        }
        null
    }

    private suspend fun qobuz(
        context: Context, song: SongItem, poolRefresh: Deferred<Boolean>, forcedPoolRefresh: Deferred<Boolean>
    ): StreamChoice? {
        // The user's own account resolves first; leased community accounts only fill the gap.
        val ownToken = personalAccount(context, "qobuz")?.optString("token")
        if (!ownToken.isNullOrBlank()) {
            qobuzStream(song, ownToken, BuildConfig.QOBUZ_APP_ID, BuildConfig.QOBUZ_APP_SECRET)?.let { return StreamChoice(it) }
        }
        fromPool(poolRefresh, forcedPoolRefresh, { it.qobuz }) { lease, isCurrent, snapshot ->
            qobuzStream(song, lease.token, lease.appId, lease.appSecret, isCurrent, lease.poolId, snapshot)
        }?.let { return it }
        // Last resort, matching the release: resolve through the gateway's shared API mirrors.
        return workerQobuz(song)?.let { StreamChoice(it) }
    }

    /** Mirrors the release's LosslessStreamResolver: search via /api/get-music, download via /api/download-music. */
    private suspend fun workerQobuz(song: SongItem): StreamData? {
        val cleanedTitle = cleanTitle(song.title)
        val cleanedArtist = cleanArtist(song.artist)
        val match = workerSearch("$cleanedTitle $cleanedArtist", cleanedTitle, listOf(cleanedArtist), song.duration)
            ?: workerSearch(cleanedTitle, cleanedTitle, listOf(cleanedArtist), song.duration)
            ?: return null
        val id = match.id
        val tiers = if (cleanedArtist.isNotBlank()) listOf(27, 7, 6) else listOf(6, 7, 27)
        for (tier in tiers) {
            val url = SourcePoolAccounts.gatewayBase() + "/api/download-music?track_id=$id&quality=$tier"
            val payload = try {
                JSONObject(getText(url, userAgent = CHROME_UA, extraHeaders = mapOf("Token-Country" to "JP")))
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { continue }
            val served = payload.optString("url").takeIf(String::isNotBlank) ?: continue
            if (payload.optBoolean("sample", false) || payload.optBoolean("preview", false)) continue
            if (!served.startsWith("http")) continue
            if (served.contains("range=") || served.contains("preview")) continue
            val rate = when (tier) { 27 -> 192_000; 7 -> 96_000; else -> 44_100 }
            val depth = if (tier >= 7) 24 else 16
            stream(served, "audio/flac", "flac", "Qobuz Studio", rate, payload.optLong("filesize").takeIf { it > 0 })
                ?.let { return it }
        }
        return null
    }

    /** Shared gateway search mirror; parses the flexible tracks/items shapes the release accepts. */
    private suspend fun workerSearch(query: String, title: String, artists: List<String>, durationSec: Long?): WorkerMatch? {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val raw = try {
            getText(SourcePoolAccounts.gatewayBase() + "/api/get-music?q=$encoded&offset=0",
                userAgent = CHROME_UA, extraHeaders = mapOf("Token-Country" to "JP"))
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { return null }
        if (raw.isBlank()) return null
        val items = runCatching {
            val trimmed = raw.trim()
            val root = if (trimmed.startsWith("[")) JSONObject().put("items", JSONArray(trimmed)) else JSONObject(trimmed)
            val nested = root.optJSONObject("data") ?: root
            nested.optJSONObject("tracks")?.let { it.optJSONArray("items") ?: it.optJSONArray("tracks") }
                ?: nested.optJSONArray("tracks") ?: nested.optJSONArray("items") ?: nested.optJSONArray("data")
        }.getOrNull() ?: return null

        var bestScore = TrackMatching.MIN_MATCH_SCORE - 1
        var winner: WorkerMatch? = null
        for (index in 0 until minOf(items.length(), 30)) {
            val item = items.optJSONObject(index) ?: continue
            val content = item.optJSONObject("content") ?: item
            val id = content.optString("id").takeIf(String::isNotBlank)
                ?: content.optLong("id", 0L).takeIf { it > 0 }?.toString() ?: continue
            val itemTitle = content.optString("title").takeIf(String::isNotBlank) ?: continue
            val artist = content.optJSONObject("performer")?.optString("name")?.takeIf(String::isNotBlank)
                ?: content.optString("artist").takeIf(String::isNotBlank)
                ?: content.optJSONObject("album")?.optJSONObject("artist")?.optString("name") ?: ""
            val itemDuration = content.optLong("duration", -1L).takeIf { it > 0 }
            val score = TrackMatching.score(title, artists, itemTitle, artist,
                durationSec?.takeIf { it > 0 }, itemDuration?.times(1000))
            if (score > bestScore) { winner = WorkerMatch(id, itemTitle, artist); bestScore = score }
        }
        return winner
    }

    private data class WorkerMatch(val id: String, val title: String, val artist: String)

    private suspend fun getText(url: String, userAgent: String, extraHeaders: Map<String, String> = emptyMap()): String {
        val builder = Request.Builder().url(url).header("Accept", "application/json").header("User-Agent", userAgent)
        extraHeaders.forEach { (name, value) -> builder.header(name, value) }
        return client.newCall(builder.build()).awaitResponseText()
    }

    private fun cleanArtist(raw: String): String =
        Regex("(?i)\\s*-\\s*topic$").replace(raw, "").let { Regex("(?i)\\s*vevo$").replace(it, "") }.trim()

    private fun cleanTitle(raw: String): String {
        var text = Regex("(?i)\\s*\\(official\\s*(music)?\\s*video\\)").replace(raw, "")
        listOf("(?i)\\s*\\[official\\s*(music)?\\s*video\\]", "(?i)\\s*\\(official\\s*audio\\)", "(?i)\\s*\\[official\\s*audio\\]",
            "(?i)\\s*\\(lyrics?\\s*video\\)", "(?i)\\s*\\[lyrics?\\s*video\\]", "(?i)\\s*\\(visualizer\\)", "(?i)\\s*\\[visualizer\\]",
            "(?i)\\s*\\(audio\\)", "(?i)\\s*\\[audio\\]", "(?i)\\s*\\(hd\\)", "(?i)\\s*\\(4k\\)", "(?i)\\s*\\[4k\\]")
            .forEach { pattern -> text = Regex(pattern).replace(text, "") }
        return Regex("(?i)\\s+by\\s+.*$").replace(text, "").trim()
    }

    private suspend fun qobuzStream(
        song: SongItem, token: String, appId: String, appSecret: String,
        isCurrent: () -> Boolean = { true }, poolId: Long? = null, snapshot: SourcePoolAccounts.Snapshot? = null
    ): StreamData? = accountAttempt("qobuz", poolId, isCurrent, snapshot) {
        if (appId.isBlank() || appSecret.isBlank() || !isCurrent()) return@accountAttempt null
        val headers = mapOf("X-App-Id" to appId, "X-User-Auth-Token" to token)
        val api = "https://www.qobuz.com/api.json/0.2"
        val matches = json("$api/track/search", mapOf("query" to "${song.title} ${song.artist}", "limit" to "10"), headers).requirePoolAuthorization()
        val track = best(song, matches.optJSONObject("tracks")?.optJSONArray("items")) {
            if (!it.optBoolean("streamable", true)) null else Candidate(it, it.optString("title"),
                it.optJSONObject("performer")?.optString("name").orEmpty(), it.optLong("duration"))
        } ?: return@accountAttempt null
        val id = track.getLong("id").toString()
        for (tier in listOf("27", "7", "6")) {
            val timestamp = (System.currentTimeMillis() / 1000).toString()
            val source = "trackgetFileUrlformat_id${tier}intentstreamtrack_id$id$timestamp$appSecret"
            val signature = MessageDigest.getInstance("MD5").digest(source.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
            if (!isCurrent()) return@accountAttempt null
            val response = try { json("$api/track/getFileUrl", mapOf("format_id" to tier, "track_id" to id,
                "intent" to "stream", "request_ts" to timestamp, "request_sig" to signature), headers).requirePoolAuthorization()
            } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) {
                if (poolAuthFailureReason(error) != null) throw error
                continue
            }
            if (response.optBoolean("sample", false) || !response.optString("mime_type", "audio/flac").contains("flac", true)) continue
            stream(response.optString("url"), "audio/flac", "flac", "Qobuz")?.let { return@accountAttempt it }
        }
        null
    }

    private suspend fun deezer(
        context: Context, song: SongItem, poolRefresh: Deferred<Boolean>, forcedPoolRefresh: Deferred<Boolean>, forDownload: Boolean
    ): StreamChoice? {
        val seconds = song.duration.takeIf { it > 0 }?.div(1000)
        val operation = currentCoroutineContext()
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        fun online() = operation.isActive && !prefs.getBoolean("offline_only_mode", false)
        suspend fun resolve(
            arl: String, allowWrapped: Boolean, poolId: Long? = null, snapshot: SourcePoolAccounts.Snapshot? = null,
            isCurrent: () -> Boolean
        ): StreamData? {
            var authFailure: String? = null
            val match = DeezerAudioProvider.resolveSuspend(song.title, song.artist, seconds, arl, isCurrent) { authFailure = it }
            authFailure?.let {
                if (poolId != null && snapshot != null && isCurrent()) SourcePoolAccounts.report("deezer", poolId, it, snapshot)
            }
            if (match == null) return null
            if (!allowWrapped && match.key != null) return null
            return deezerStream(match)
        }
        val own = personalAccount(context, "deezer")?.optString("token")
        if (!own.isNullOrBlank()) {
            resolve(own, allowWrapped = !forDownload) {
                online() && personalAccount(context, "deezer")?.optString("token") == own
            }?.let { return StreamChoice(it) }
        }
        return fromPool(poolRefresh, forcedPoolRefresh, { snapshot ->
            snapshot.deezerArls.map { it to snapshot.deezerPoolIds[it] }
        }) { (arl, poolId), isCurrent, snapshot ->
            resolve(arl, allowWrapped = false, poolId = poolId, snapshot = snapshot) { online() && isCurrent() }
        }
    }
}
