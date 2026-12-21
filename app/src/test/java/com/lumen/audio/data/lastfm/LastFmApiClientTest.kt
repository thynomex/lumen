package com.lumen.audio.data.lastfm

import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class LastFmApiClientTest {
    private val credentials = LastFmApiCredentials("test-api-key", "test-api-secret")

    private fun client(response: String, status: Int = 200, inspect: (Request) -> Unit = {}): LastFmApiClient = LastFmApiClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            inspect(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("test")
                .body(response.toResponseBody()).build()
        }.build())

    @Test fun batchSerializationUsesIndexedFieldsForAllFiftyItems() {
        val rows = (0 until 50).map { queuedTrack(it) }
        val values = LastFmApiClient.batchParameters(rows)
        assertEquals(300, values.size)
        for (index in rows.indices) {
            assertEquals(rows[index].artist, values["artist[$index]"])
            assertEquals(rows[index].track, values["track[$index]"])
            assertEquals(rows[index].album, values["album[$index]"])
            assertEquals(rows[index].durationSec.toString(), values["duration[$index]"])
            assertEquals(rows[index].timestampSec.toString(), values["timestamp[$index]"])
        }
    }
    @Test fun rejectsEmptyAndOversizedBatches() {
        assertThrows(IllegalArgumentException::class.java) { LastFmApiClient.batchParameters(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { LastFmApiClient.batchParameters((0..50).map(::queuedTrack)) }
    }
    @Test fun authenticationUsesSignedPostAndNeverPlacesSecretsInUrl() = runBlocking {
        val api = client("""{"session":{"name":"listener","key":"test-session"}}""") { request ->
            assertEquals(LastFmApiClient.ENDPOINT, request.url.toString())
            assertEquals("POST", request.method)
            assertEquals("no-store", request.header("Cache-Control"))
            val body = request.body as FormBody
            val values = (0 until body.size).associate { body.name(it) to body.value(it) }
            assertEquals("a & b + 雪", values["password"])
            assertEquals(LastFmSigner.sign(values - "api_sig", credentials.apiSecret), values["api_sig"])
            assertFalse(values.containsValue(credentials.apiSecret))
        }
        assertEquals("listener", api.getMobileSession(credentials, "listener", "a & b + 雪").username)
    }
    @Test fun directSessionIsValidatedWithSignedUserInfo() = runBlocking {
        val api = client("""{"user":{"name":"verified"}}""") { request ->
            val body = request.body as FormBody
            val values = (0 until body.size).associate { body.name(it) to body.value(it) }
            assertEquals("user.getInfo", values["method"])
            assertEquals("test-session", values["sk"])
            assertFalse(values.containsKey("user"))
            assertNotNull(values["api_sig"])
        }
        assertEquals("verified", api.loginWithSessionKey(credentials, "test-session").username)
    }
    @Test fun loveAndUnloveUseSignedTrackActions() = runBlocking {
        val methods = mutableListOf<String>()
        val api = client("{}") { request ->
            assertEquals(LastFmApiClient.ENDPOINT, request.url.toString())
            assertEquals("POST", request.method)
            val body = request.body as FormBody
            val values = (0 until body.size).associate { body.name(it) to body.value(it) }
            methods += values.getValue("method")
            assertEquals("Song", values["track"])
            assertEquals("Artist", values["artist"])
            assertEquals("listener-session", values["sk"])
            assertEquals(LastFmSigner.sign(values - "api_sig", credentials.apiSecret), values["api_sig"])
            assertFalse(request.url.toString().contains("listener-session"))
        }
        val session = LastFmSession("listener", "listener-session")

        api.setLoved(credentials, session, "Song", "Artist", loved = true)
        api.setLoved(credentials, session, "Song", "Artist", loved = false)

        assertEquals(listOf("track.love", "track.unlove"), methods)
    }
    @Test fun errorBodyDoesNotLeakServerMessages() {
        val api = client("""{"error":13,"message":"leaked-test-secret"}""")
        val failure = assertThrows(LastFmApiException::class.java) { runBlocking { api.getUserInfo(credentials, "listener") } }
        assertEquals(13, failure.code)
        assertFalse(failure.message.orEmpty().contains("leaked"))
    }
    @Test fun serviceHttpFailuresAreRetryableAndRedirectsAreRejected() {
        val offline = assertThrows(LastFmApiException::class.java) { runBlocking { client("failure", 503).getUserInfo(credentials, "listener") } }
        assertTrue(offline.isTransient)
        assertEquals(503, offline.httpStatus)
        val redirect = assertThrows(LastFmApiException::class.java) { runBlocking { client("redirect", 302).getUserInfo(credentials, "listener") } }
        assertEquals(302, redirect.httpStatus)
        assertFalse(redirect.isTransient)
    }
    @Test fun allTopPeriodsUseExactApiValues() {
        assertEquals(listOf("7day", "1month", "3month", "6month", "12month", "overall"), LastFmPeriod.entries.map { it.wireValue })
    }
    @Test fun apiCredentialsToStringIsRedacted() {
        assertFalse(credentials.toString().contains(credentials.apiKey))
        assertFalse(credentials.toString().contains(credentials.apiSecret))
    }
}
