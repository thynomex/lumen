package com.lumen.audio.data.lastfm

import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName
import java.io.IOException

class LastFmApiCredentials(val apiKey: String, val apiSecret: String) {
    init {
        require(apiKey.isNotBlank() && apiSecret.isNotBlank() && apiKey.length <= 4096 && apiSecret.length <= 4096) { "Enter your Last.fm API key and shared secret." }
    }
    override fun toString() = "LastFmApiCredentials(redacted)"
}

class LastFmSession(val username: String, val sessionKey: String) {
    init {
        require(username.isNotBlank() && sessionKey.isNotBlank() && username.length <= 256 && sessionKey.length <= 4096) { "Last.fm returned an invalid session." }
    }
    override fun toString() = "LastFmSession(redacted)"
}

@Keep
data class LastFmUser(
    @SerializedName("name") val name: String,
    @SerializedName("realName") val realName: String = "",
    @SerializedName("avatarUrl") val avatarUrl: String? = null,
    @SerializedName("scrobbleCount") val scrobbleCount: Long = 0,
    @SerializedName("url") val url: String = ""
)

@Keep
data class LastFmTrack(
    @SerializedName("name") val name: String,
    @SerializedName("artist") val artist: String,
    @SerializedName("album") val album: String = "",
    @SerializedName("artworkUrl") val artworkUrl: String? = null,
    @SerializedName("url") val url: String = "",
    @SerializedName("playCount") val playCount: Long = 0,
    @SerializedName("playedAtSec") val playedAtSec: Long? = null,
    @SerializedName("isNowPlaying") val isNowPlaying: Boolean = false,
    @SerializedName("isLoved") val isLoved: Boolean = false
)

internal fun LastFmTrack.sameRecording(other: LastFmTrack): Boolean =
    name.trim().equals(other.name.trim(), true) && artist.trim().equals(other.artist.trim(), true)

internal fun LastFmTrack.browserUrl(): String? = runCatching {
    val uri = java.net.URI(url)
    val host = uri.host?.lowercase() ?: return null
    if (uri.scheme !in setOf("http", "https") || (host != "last.fm" && !host.endsWith(".last.fm"))) return null
    url
}.getOrNull()

enum class LastFmPeriod(val wireValue: String, val label: String) {
    WEEK("7day", "7 days"), MONTH("1month", "1 month"), QUARTER("3month", "3 months"),
    HALF_YEAR("6month", "6 months"), YEAR("12month", "1 year"), OVERALL("overall", "All time")
}

data class LastFmBatchResult(
    val acceptedIds: List<Long>,
    val rejectedIds: List<Long> = emptyList(),
    val retryIds: List<Long> = emptyList()
)

class LastFmApiException(
    val code: Int? = null,
    val httpStatus: Int? = null,
    val isTransient: Boolean = false,
    message: String = "Last.fm could not complete this request."
) : IOException(message)

internal fun lastFmError(code: Int?, status: Int? = null): LastFmApiException = LastFmApiException(
    code = code,
    httpStatus = status,
    isTransient = code in setOf(11, 16, 29) || status == 408 || status == 429 || (status != null && status >= 500),
    message = when (code) {
        4, 9, 14, 15 -> "Last.fm authentication expired or was rejected. Please sign in again."
        10, 13, 26 -> "Check your Last.fm API key and shared secret."
        6 -> "Last.fm rejected the request parameters."
        11, 16 -> "Last.fm is temporarily unavailable. Your scrobbles remain queued."
        29 -> "Last.fm is rate limiting requests. Please try again later."
        else -> "Last.fm could not complete this request."
    }
)
