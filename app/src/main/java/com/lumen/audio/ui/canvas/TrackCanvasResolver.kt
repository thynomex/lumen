package com.lumen.audio.ui.canvas

import android.app.Application
import com.lumen.audio.BuildConfig
import com.lumen.audio.data.spotify.SpotifyApiClient
import com.lumen.audio.data.spotify.SpotifyRuntime
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

internal data class CanvasSongQuery(val title: String, val artist: String) {
    fun matches(candidateTitle: String, candidateArtist: String): Boolean =
        title.equals(candidateTitle.trim(), true) && candidateArtist.split(',', '&').any { candidate ->
            candidate.isNotBlank() && artist.split(',', '&').any { it.trim().equals(candidate.trim(), true) }
        }

    companion object {
        private val production = """(?:official\s*)?(?:music\s*)?(?:video|mv|lyrics?|audio|visualizer|live|remaster(?:ed)?|version|edit|mix|remix)"""
        private val decoration = Regex("""(?i)\s*(?:\[[^]]*]|\((?:$production|feat\.?|ft\.?|featuring|with)\b[^)]*\)|[-–—]\s*$production\b.*$)""")
        private val collaboration = Regex("""(?i)\s*(?:[,;&]|\s+x\s+|\b(?:feat|ft|featuring|with)\b\.?)\s*""")
        private val spaces = Regex("""\s+""")

        fun candidates(rawTitle: String, rawArtist: String): List<CanvasSongQuery> {
            val title = rawTitle.trim()
            val artist = rawArtist.trim()
            val cleanTitle = title.replace(decoration, "").replace(spaces, " ").trim(' ', '-')
            val primary = artist.split(collaboration, limit = 2).first().replace(spaces, " ").trim()
            return listOf(CanvasSongQuery(cleanTitle, primary), CanvasSongQuery(title, primary),
                CanvasSongQuery(cleanTitle, artist), CanvasSongQuery(title, artist))
                .distinct().filter { it.title.isNotBlank() && it.artist.isNotBlank() }
        }
    }
}

internal fun trackCanvasCacheKey(song: SongItem, order: String): String =
    listOf(song.videoId ?: song.id, song.title, song.artist, song.albumId, song.albumName?.trim().orEmpty(), order)
        .joinToString("|")

internal class TrackCanvasResolver(private val app: Application) {
    private val cache = CanvasMediaCache.metadata(app)
    private val spotify by lazy { SpotifyRuntime.get(app).auth }

    suspend fun resolve(song: SongItem, order: String, offline: Boolean = false): String? = withContext(Dispatchers.IO) {
        val key = trackCanvasCacheKey(song, order)
        if (offline) return@withContext cache.offline(key)
        cache.get(key)?.let { return@withContext it.canvasUrl }
        val providers = (order.split(',') + listOf("spotify", "apple_music")).distinct()
        val queries = CanvasSongQuery.candidates(song.title, song.artist)
        for (query in queries) for (provider in providers) {
            val url = try {
                when (provider) {
                    "spotify" -> spotifyCanvas(query)
                    "apple_music" -> appleCanvas(query)
                    else -> null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (CanvasNetworkPolicy.url(url) != null) {
                cache.store(key, url)
                return@withContext url
            }
        }
        val album = song.albumName?.trim().orEmpty()
        if (album.isNotEmpty() && song.artist.isNotBlank()) {
            val details = DetailCanvasResolver(app, this@TrackCanvasResolver)
            for (creator in (listOf(song.artist) + queries.map { it.artist }).distinct()) {
                val detail = CanvasDetail(CanvasEntity.ALBUM, song.albumId.toString(), album, creator)
                val url = try { details.apple(detail) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
                if (CanvasNetworkPolicy.url(url) != null) {
                    cache.store(key, url)
                    return@withContext url
                }
            }
        }
        cache.store(key, null)
        null
    }

    private suspend fun spotifyCanvas(song: CanvasSongQuery): String? {
        spotify.restoreSession() ?: return null
        val api = SpotifyApiClient(spotify, clientTokenProvider = SpotifyRuntime::peekWebClientToken)
        val track = api.search("${song.title} ${song.artist}").firstOrNull { song.matches(it.title, it.artist) } ?: return null
        return spotifyCanvasByTrack(track.id)
    }

    internal suspend fun spotifyCanvasByTrack(id: String): String? {
        if (!id.matches(Regex("[a-zA-Z0-9]{22}"))) return null
        val uri = "spotify:track:$id".toByteArray()
        // EntityCanvazRequest contains one Entity, whose first field is the track URI.
        val request = byteArrayOf(10, (uri.size + 2).toByte(), 10, uri.size.toByte()) + uri
        val response = fetch(Request.Builder().url("https://spclient.wg.spotify.com/canvaz-cache/v0/canvases")
            .header("Authorization", "Bearer ${spotify.requireAccessToken()}")
            .header("Accept", "application/x-protobuf")
            .post(request.toRequestBody("application/x-protobuf".toMediaType())).build(), 128 * 1024) ?: return null
        return canvasFromProto(response)
    }

    private suspend fun appleCanvas(song: CanvasSongQuery): String? {
        val catalog = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", "${song.artist} ${song.title}")
            .addQueryParameter("entity", "song").addQueryParameter("limit", "8").build()
        val items = fetch(Request.Builder().url(catalog).build(), 128 * 1024)
            ?.let { JSONObject(it.decodeToString()).optJSONArray("results") } ?: return null
        val track = (0 until items.length()).mapNotNull { items.optJSONObject(it) }.firstOrNull {
            song.matches(it.optString("trackName"), it.optString("artistName"))
        } ?: return null
        val album = track.optLong("collectionId").takeIf { it > 0 } ?: return null
        val token = BuildConfig.APPLE_MUSIC_DEVELOPER_TOKEN
        if (token.isNotBlank()) {
            val request = Request.Builder().url("https://api.music.apple.com/v1/catalog/us/albums/$album?extend=editorialVideo")
                .header("Authorization", "Bearer $token").build()
            val videos = fetch(request, 512 * 1024)?.let { JSONObject(it.decodeToString()).optJSONArray("data")
                ?.optJSONObject(0)?.optJSONObject("attributes")?.optJSONObject("editorialVideo") }
            for (variant in listOf("motionDetailTall", "motionTallVideo3x4", "motionDetailSquare", "motionSquareVideo1x1", "motionDetailRaw")) {
                val url = videos?.optJSONObject(variant)?.optString("video")
                if (CanvasNetworkPolicy.url(url) != null) return url
            }
        }
        // Public album pages expose motion artwork as a media.m3u8 asset when available.
        val page = CanvasNetworkPolicy.url(track.optString("collectionViewUrl"))?.takeIf { it.host == "music.apple.com" } ?: return null
        val html = fetch(Request.Builder().url(page).build(), 3 * 1024 * 1024)?.decodeToString() ?: return null
        return appleMotionUrl.find(html.replace("\\/", "/"))?.value?.replace("&amp;", "&")
    }

    internal suspend fun fetch(request: Request, limit: Int): ByteArray? = suspendCancellableCoroutine { cont ->
        val call = CanvasNetworkPolicy.client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWith(Result.failure(e)) }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (!it.isSuccessful || it.body.contentLength() > limit) return@use null
                        val source = it.body.source()
                        if (source.request(limit.toLong() + 1)) null else source.readByteArray()
                    }
                }
                if (cont.isActive) cont.resumeWith(result)
            }
        })
    }

    companion object {
        private val appleMotionUrl = Regex("""https://[a-zA-Z0-9.-]+\.mzstatic\.com/[^\s"'<>\\]+?\.m3u8(?:\?[^\s"'<>\\]+)?""")

        internal fun canvasFromProto(bytes: ByteArray): String? {
            // Canvas.url is a length-delimited field in the repeated response entity. Skip unknown fields.
            fun fields(start: Int, end: Int, inspect: (Int, Int, Int) -> String?): String? {
                var offset = start
                fun varint(): Long? {
                    var value = 0L
                    for (shift in 0..63 step 7) {
                        if (offset >= end) return null
                        val byte = bytes[offset++].toInt() and 255
                        value = value or ((byte and 127).toLong() shl shift)
                        if (byte < 128) return value
                    }
                    return null
                }
                while (offset < end) {
                    val tag = varint() ?: return null
                    when ((tag and 7).toInt()) {
                        0 -> varint() ?: return null
                        1 -> if (end - offset >= 8) offset += 8 else return null
                        2 -> {
                            val size = varint()?.takeIf { it in 0L..(end - offset).toLong() }?.toInt() ?: return null
                            inspect((tag ushr 3).toInt(), offset, offset + size)?.let { return it }
                            offset += size
                        }
                        5 -> if (end - offset >= 4) offset += 4 else return null
                        else -> return null
                    }
                }
                return null
            }
            return fields(0, bytes.size) { field, start, end ->
                if (field != 1) null else fields(start, end) { child, from, to ->
                    if (child != 2 || to - from > 4096) null else
                        CanvasNetworkPolicy.url(bytes.decodeToString(from, to))?.takeIf { url ->
                            url.encodedPath.lowercase(Locale.ROOT).endsWith(".mp4")
                        }?.toString()
                }
            }
        }
    }
}
