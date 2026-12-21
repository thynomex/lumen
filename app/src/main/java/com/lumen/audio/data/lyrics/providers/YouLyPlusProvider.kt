package com.lumen.audio.data.lyrics.providers

import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.data.lyrics.TrackMetadata
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

class YouLyPlusProvider internal constructor(private val request: (HttpUrl) -> MirrorResponse) : LyricsProvider {
    constructor() : this(::fetch)
    internal data class MirrorResponse(val code: Int, val body: String?)
    override fun getName(): String = "YouLyPlus"
    override fun getPriority(): Int = 10
    override fun search(track: TrackMetadata): LyricsResult? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
        val unavailable = mutableSetOf<String>()
        for (path in listOf("v1/ttml/get", "v2/lyrics/get", "v1/lyrics/get")) for (mirror in MIRRORS) {
            if (mirror in unavailable) continue
            if (Thread.currentThread().isInterrupted || System.nanoTime() >= deadline) return null
            val url = (mirror + path).toHttpUrl().newBuilder()
                .addQueryParameter("title", track.cleanedTitle)
                .addQueryParameter("artist", track.cleanedArtist)
                .apply {
                    if (track.album.isNotBlank()) addQueryParameter("album", track.album)
                    if (track.durationMs > 0) addQueryParameter("duration", (track.durationMs / 1000).toString())
                }.build()
            try {
                val response = request(url)
                when (response.code) {
                    404, 405 -> continue
                    in 500..599 -> unavailable.add(mirror)
                    in 200..299 -> response.body?.let { parsePayload(it, track) }?.let { return it }
                    else -> return null
                }
            } catch (_: IOException) {
                if (Thread.currentThread().isInterrupted) return null
                unavailable.add(mirror)
            }
        }
        return null
    }
    fun parsePayload(raw: String, track: TrackMetadata = TrackMetadata()): LyricsResult? = PublicLyricsPayload.parse(raw, getName(), track)
    companion object {
        internal val MIRRORS = listOf("https://lyricsplus.prjktla.workers.dev/", "https://lyricsplus.atomix.one/",
            "https://lyricsplus.binimum.org/", "https://lyricsplus.prjktla.my.id/",
            "https://mlc.kouzu.in/", "https://lyricsplus-seven.vercel.app/")
        private fun fetch(url: HttpUrl): MirrorResponse {
            val call = SharedHttpClients.api.newCall(Request.Builder().url(url).build())
            call.timeout().timeout(900, TimeUnit.MILLISECONDS)
            return call.execute().use { response ->
                if (!response.isSuccessful) MirrorResponse(response.code, null) else {
                    val source = response.body.source()
                    MirrorResponse(response.code, if (source.request(1_048_577L)) null else source.readUtf8())
                }
            }
        }
    }
}
