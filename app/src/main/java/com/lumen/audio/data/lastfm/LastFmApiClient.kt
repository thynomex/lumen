package com.lumen.audio.data.lastfm

import com.lumen.audio.data.db.PendingScrobbleEntity
import com.lumen.audio.data.innertube.SharedHttpClients
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

class LastFmApiClient(client: OkHttpClient = SharedHttpClients.api) : LastFmGateway {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).cache(null).build()

    override suspend fun getMobileSession(credentials: LastFmApiCredentials, username: String, password: String): LastFmSession {
        require(username.isNotBlank() && password.isNotBlank()) { "Enter your Last.fm username and password." }
        return LastFmJsonParser.session(request(credentials, "auth.getMobileSession", mapOf("username" to username, "password" to password), signed = true))
    }

    override suspend fun getSession(credentials: LastFmApiCredentials, token: String): LastFmSession {
        require(token.isNotBlank()) { "Enter the web authentication token." }
        return LastFmJsonParser.session(request(credentials, "auth.getSession", mapOf("token" to token), signed = true))
    }

    override suspend fun loginWithSessionKey(credentials: LastFmApiCredentials, sessionKey: String): LastFmSession {
        require(sessionKey.isNotBlank()) { "Enter your Last.fm session key." }
        val user = LastFmJsonParser.user(request(credentials, "user.getInfo", mapOf("sk" to sessionKey), signed = true))
        return LastFmSession(user.name, sessionKey)
    }

    override suspend fun updateNowPlaying(credentials: LastFmApiCredentials, session: LastFmSession, track: PendingScrobbleEntity) {
        request(credentials, "track.updateNowPlaying", mapOf("artist" to track.artist, "track" to track.track,
            "album" to track.album, "albumArtist" to track.albumArtist, "duration" to track.durationSec.toString()), session)
    }

    override suspend fun scrobble(credentials: LastFmApiCredentials, session: LastFmSession, tracks: List<PendingScrobbleEntity>): LastFmBatchResult =
        LastFmJsonParser.batch(request(credentials, "track.scrobble", batchParameters(tracks), session), tracks)

    override suspend fun setLoved(credentials: LastFmApiCredentials, session: LastFmSession, title: String, artist: String, loved: Boolean) {
        request(credentials, if (loved) "track.love" else "track.unlove", mapOf("track" to title, "artist" to artist), session)
    }

    override suspend fun getUserInfo(credentials: LastFmApiCredentials, username: String): LastFmUser =
        LastFmJsonParser.user(request(credentials, "user.getInfo", mapOf("user" to username)))

    override suspend fun getRecentTracks(credentials: LastFmApiCredentials, username: String): List<LastFmTrack> =
        LastFmJsonParser.recentTracks(request(credentials, "user.getRecentTracks", mapOf("user" to username, "limit" to "50", "extended" to "1")))

    override suspend fun getLovedTracks(credentials: LastFmApiCredentials, username: String): List<LastFmTrack> =
        LastFmJsonParser.lovedTracks(request(credentials, "user.getLovedTracks", mapOf("user" to username, "limit" to "50")))

    override suspend fun getTopTracks(credentials: LastFmApiCredentials, username: String, period: LastFmPeriod): List<LastFmTrack> =
        LastFmJsonParser.topTracks(request(credentials, "user.getTopTracks", mapOf("user" to username, "period" to period.wireValue, "limit" to "50")))

    private suspend fun request(credentials: LastFmApiCredentials, method: String, parameters: Map<String, String>, session: LastFmSession? = null, signed: Boolean = false): String {
        val values = parameters.toMutableMap().apply {
            put("method", method)
            put("api_key", credentials.apiKey)
            if (session != null) put("sk", session.sessionKey)
            if (session != null || signed) put("api_sig", LastFmSigner.sign(this, credentials.apiSecret))
            put("format", "json")
        }
        val body = FormBody.Builder().apply { values.forEach { (key, value) -> add(key, value) } }.build()
        val request = Request.Builder().url(ENDPOINT).header("Cache-Control", "no-store").post(body).build()
        val text = http.newCall(request).awaitLastFmResponseText()
        LastFmJsonParser.root(text)
        return text
    }

    companion object {
        const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"

        fun batchParameters(tracks: List<PendingScrobbleEntity>): Map<String, String> {
            require(tracks.size in 1..50) { "Send between 1 and 50 scrobbles per batch." }
            return buildMap {
                tracks.forEachIndexed { index, track ->
                    put("artist[$index]", track.artist)
                    put("track[$index]", track.track)
                    put("timestamp[$index]", track.timestampSec.toString())
                    put("album[$index]", track.album)
                    put("albumArtist[$index]", track.albumArtist)
                    put("duration[$index]", track.durationSec.toString())
                }
            }
        }
    }
}

internal suspend fun Call.awaitLastFmResponseText(): String = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
        override fun onFailure(call: Call, exception: IOException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(LastFmApiException(isTransient = true, message = "Last.fm could not be reached. Your scrobbles remain queued.")))
        }

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                response.use {
                    if (!continuation.isActive) return
                    if (!response.isSuccessful) throw lastFmError(null, response.code)
                    val source = response.body.source()
                    if (source.request(2_000_001)) throw LastFmApiException(isTransient = true)
                    Result.success(source.readUtf8())
                }
            } catch (exception: LastFmApiException) {
                Result.failure(exception)
            } catch (_: Exception) {
                Result.failure(LastFmApiException(isTransient = true, message = "Last.fm returned an unreadable response."))
            }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}
