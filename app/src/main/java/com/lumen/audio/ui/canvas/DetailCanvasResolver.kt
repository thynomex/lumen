package com.lumen.audio.ui.canvas

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.lumen.audio.BuildConfig
import com.lumen.audio.data.spotify.SpotifyRuntime
import com.lumen.audio.ui.theme.observeKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

internal enum class CanvasEntity(val singular: String) { ALBUM("album"), ARTIST("artist"), PLAYLIST("playlist");
    val plural get() = singular + "s"
}

internal data class CanvasDetail(val type: CanvasEntity, val id: String, val name: String, val creator: String) {
    val searchTerm get() = if (type == CanvasEntity.ALBUM) "$name $creator".trim() else name.trim()
    fun accepts(title: String, by: String): Boolean {
        if (normal(name).isBlank() || normal(name) != normal(title)) return false
        return when (type) {
            CanvasEntity.ARTIST -> true
            else -> normal(creator).isNotBlank() && normal(creator) == normal(by)
        }
    }

    private fun normal(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim()
}

internal class DetailCanvasResolver(private val app: Application, private val tracks: TrackCanvasResolver = TrackCanvasResolver(app)) {
    private val cache = CanvasMediaCache.metadata(app)
    private val auth by lazy { SpotifyRuntime.get(app).auth }

    suspend fun resolve(detail: CanvasDetail, order: String, offline: Boolean): String? = withContext(Dispatchers.IO) {
        val key = listOf("detail", detail.type.name, detail.id, detail.name, detail.creator, order).joinToString("|")
        if (offline) return@withContext cache.offline(key)
        cache.get(key)?.let { return@withContext it.canvasUrl }
        for (provider in (order.split(',') + listOf("apple_music", "spotify")).distinct()) {
            val video = try {
                when (provider) {
                    "apple_music" -> apple(detail)
                    "spotify" -> spotify(detail)
                    else -> null
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (CanvasNetworkPolicy.url(video) != null) {
                cache.store(key, video)
                return@withContext video
            }
        }
        cache.store(key, null)
        null
    }

    internal suspend fun apple(detail: CanvasDetail): String? {
        val type = detail.type
        val token = BuildConfig.APPLE_MUSIC_DEVELOPER_TOKEN
        if (token.isNotBlank()) {
            val api = "https://api.music.apple.com/v1/catalog/us"
            val response = get("$api/search", mapOf("term" to detail.searchTerm,
                "types" to type.plural, "limit" to "10", "extend[${type.plural}]" to "editorialVideo"), token)
            val item = response?.optJSONObject("results")?.optJSONObject(type.plural)?.optJSONArray("data")
                .unique { obj -> obj.optJSONObject("attributes")?.let { attrs -> detail.accepts(attrs.optString("name"),
                    attrs.optString(if (type == CanvasEntity.PLAYLIST) "curatorName" else "artistName")) } == true }
            if (item != null) {
                editorial(item.optJSONObject("attributes"))?.let { return it }
                val id = item.optString("id").takeIf { it.matches(Regex("[a-zA-Z0-9.-]{1,100}")) } ?: return null
                val result = get("$api/${type.plural}/$id", mapOf("extend" to "editorialVideo,hero"), token)
                editorial(result?.optJSONArray("data")?.optJSONObject(0)?.optJSONObject("attributes"))?.let { return it }
            }
        }
        if (type == CanvasEntity.PLAYLIST) return null
        val response = get("https://itunes.apple.com/search", mapOf("term" to detail.searchTerm,
            "entity" to if (type == CanvasEntity.ARTIST) "musicArtist" else "album", "country" to "us", "limit" to "10"))
        val item = response?.optJSONArray("results").unique { detail.accepts(
            it.optString(if (type == CanvasEntity.ARTIST) "artistName" else "collectionName"), it.optString("artistName")) } ?: return null
        val publicPage = CanvasNetworkPolicy.url(item.optString(if (type == CanvasEntity.ARTIST) "artistLinkUrl" else "collectionViewUrl"))
            ?.takeIf { it.host == "music.apple.com" } ?: return null
        val html = tracks.fetch(Request.Builder().url(publicPage).build(), 3 * 1024 * 1024)?.decodeToString() ?: return null
        // A page can contain motion covers for recommended releases. Only the page's own video card identifies its subject.
        val pageVideo = Regex("""<meta\s+[^>]*(?:property|name)=["'](?:og:video(?::(?:url|secure_url))?|twitter:player:stream)["'][^>]*content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.replace("&amp;", "&")
        return videoUrl(pageVideo)
    }

    private suspend fun spotify(detail: CanvasDetail): String? {
        auth.restoreSession() ?: return null
        val token = auth.requireAccessToken()
        val type = detail.type
        val endpoint = "https://api.spotify.com/v1"
        val matches = get("$endpoint/search", mapOf("q" to detail.searchTerm, "type" to type.singular, "limit" to "10"), token)
            ?.optJSONObject(type.plural)?.optJSONArray("items")
        val item = matches.unique { obj ->
            val by = if (type == CanvasEntity.PLAYLIST) obj.optJSONObject("owner")?.optString("display_name")
                else obj.optJSONArray("artists")?.optJSONObject(0)?.optString("name")
            detail.accepts(obj.optString("name"), by.orEmpty())
        } ?: return null
        val id = item.optString("id").takeIf { it.matches(Regex("[a-zA-Z0-9]{22}")) } ?: return null
        val candidates = when (type) {
            CanvasEntity.ARTIST -> get("$endpoint/artists/$id/top-tracks", mapOf("market" to "from_token"), token)?.optJSONArray("tracks")
            CanvasEntity.ALBUM -> get("$endpoint/albums/$id/tracks", mapOf("limit" to "3"), token)?.optJSONArray("items")
            CanvasEntity.PLAYLIST -> get("$endpoint/playlists/$id/items", mapOf("limit" to "3"), token)?.optJSONArray("items")
                ?: get("$endpoint/playlists/$id/tracks", mapOf("limit" to "3"), token)?.optJSONArray("items")
        }
        for (index in 0 until minOf(3, candidates?.length() ?: 0)) {
            val row = candidates?.optJSONObject(index) ?: continue
            val track = if (type == CanvasEntity.PLAYLIST) row.optJSONObject("item") ?: row.optJSONObject("track") else row
            tracks.spotifyCanvasByTrack(track?.optString("id").orEmpty())?.let { return it }
        }
        return null
    }

    private suspend fun get(endpoint: String, params: Map<String, String>, bearer: String? = null): JSONObject? {
        val url = endpoint.toHttpUrl().newBuilder().apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        val request = Request.Builder().url(url).apply { if (bearer != null) header("Authorization", "Bearer $bearer") }.build()
        return tracks.fetch(request, 512 * 1024)?.let { JSONObject(it.decodeToString()) }
    }

    private fun JSONArray?.unique(match: (JSONObject) -> Boolean): JSONObject? {
        if (this == null) return null
        return (0 until length()).mapNotNull { optJSONObject(it) }.filter(match)
            .distinctBy { it.optString("id", it.optString("collectionId", it.optString("artistId"))) }.singleOrNull()
    }

    private fun editorial(attributes: JSONObject?): String? {
        fun url(entry: JSONObject?): String? = listOf("video", "videoUrl", "hlsUrl", "url", "hlsPlaylistUrl", "streamUrl")
            .firstNotNullOfOrNull { key -> videoUrl(entry?.optString(key)) }
        for (kind in listOf("editorialVideo", "hero")) {
            val videos = attributes?.optJSONObject(kind) ?: continue
            for (variant in listOf("motionDetailSquare", "motionSquareVideo1x1", "motionTallVideo3x4", "motionDetailTall", "motionDetailRaw", "hero")) {
                url(videos.optJSONObject(variant))?.let { return it }
            }
            url(videos)?.let { return it }
        }
        return null
    }

    private fun videoUrl(url: String?): String? = CanvasNetworkPolicy.url(url)?.takeIf {
        it.encodedPath.endsWith(".m3u8", true) || it.encodedPath.endsWith(".mp4", true) || it.encodedPath.endsWith(".mov", true)
    }?.toString()
}

@Composable
internal fun DetailCanvas(detail: CanvasDetail, modifier: Modifier) {
    val app = LocalContext.current.applicationContext as Application
    val prefs = remember(app) { app.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    val enabled by prefs.observeKey("show_animated_art", true)
    val offline by prefs.observeKey("offline_only_mode", false)
    val dataSaver by prefs.observeKey("data_saver", false)
    val order by prefs.observeKey("canvas_provider_order", "apple_music,spotify")
    if (!enabled || dataSaver && !offline || !rememberCanvasForeground()) return
    val resolver = remember(app) { DetailCanvasResolver(app) }
    var session by remember(detail, order, offline) { mutableStateOf<PlayerCanvas?>(null) }
    LaunchedEffect(detail, order, offline) { session = resolver.resolve(detail, order, offline)?.let { PlayerCanvas(it, offline) } }
    session?.let { CanvasVideo(it, false, modifier) }
}
