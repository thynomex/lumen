package com.lumen.audio.data.lyrics

import com.lumen.audio.data.lyrics.providers.SyncLrcProvider
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class SyncLrcFallbackTest {
    private val requests = mutableListOf<HttpUrl>()
    private val track = TrackMetadata(cleanedTitle = "Song (Live)", cleanedArtist = "Artist feat. Guest",
        durationMs = 180_000, album = "Album")

    private fun provider(status: (HttpUrl) -> Int): SyncLrcProvider {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Fixture")
                .code(status(request.url)).body("""{"synced":"[00:02.00]Hi"}""".toResponseBody()).build()
        }.build()
        fun api(host: String) = Retrofit.Builder().baseUrl("https://$host/").client(http)
            .addConverterFactory(GsonConverterFactory.create()).build().create(SyncLrcApi::class.java)
        return SyncLrcProvider(api("primary.invalid"), api("mirror.invalid"))
    }

    @Test fun requestsKaraokeFirstThenRelaxesMetadata() {
        val result = provider { url ->
            if (url.queryParameter("track") == "Song" && url.queryParameter("artist") == "Artist") 200 else 404
        }.search(track)
        assertTrue(result!!.isSynced)
        assertEquals(4, requests.size)
        assertEquals("karaoke", requests.first().queryParameter("type"))
        assertNull(requests[1].queryParameter("type"))
        assertEquals("180", requests[1].queryParameter("duration"))
        assertNull(requests[2].queryParameter("album"))
        assertNull(requests[2].queryParameter("duration"))
    }

    @Test fun serverErrorUsesSecondaryHostAndRateLimitsStop() {
        assertNotNull(provider { if (it.host == "primary.invalid") 503 else 200 }.search(track))
        assertEquals(listOf("primary.invalid", "mirror.invalid"), requests.map { it.host })
        requests.clear()
        assertNull(provider { 429 }.search(track))
        assertEquals(1, requests.size)
    }
}
