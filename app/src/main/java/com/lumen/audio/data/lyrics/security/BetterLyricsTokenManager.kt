package com.lumen.audio.data.lyrics.security

import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.innertube.awaitResponseText
import com.lumen.audio.data.lyrics.providers.UnifiedLyricsAccess
import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64

internal object BetterLyricsTokenManager {
    const val ORIGIN = "https://lyrics.api.dacubeking.com"
    const val MAX_TOKEN_LENGTH = 8192
    private val client by lazy {
        SharedHttpClients.api.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }

    fun expirySeconds(token: String): Long? = expiry(token)

    private fun expiry(token: String): Long? {
        if (token.length > MAX_TOKEN_LENGTH) return null
        val parts = token.split('.', limit = 4)
        if (parts.size != 3) return null
        val payload = parts[1].decodeBase64()?.utf8() ?: return null
        return runCatching { JsonParser.parseString(payload).asJsonObject["exp"]?.asLong }.getOrNull()
    }

    fun isUsable(token: String, nowSeconds: Long = System.currentTimeMillis() / 1000): Boolean =
        token.length in 1..MAX_TOKEN_LENGTH && token.none(Char::isWhitespace) &&
            (expiry(token)?.let { it > nowSeconds } ?: true)

    fun isCurrentJwt(token: String, nowSeconds: Long = System.currentTimeMillis() / 1000): Boolean =
        token.none(Char::isWhitespace) && (expiry(token) ?: 0L) > nowSeconds

    /** Returns the encrypted BetterLyrics token already configured by the lyrics settings UI. */
    suspend fun getOrRefreshToken(context: Context, forceRefresh: Boolean = false): String? =
        withContext(Dispatchers.IO) {
            // Turnstile refresh is an explicit UI flow. A forced request retries only when the
            // existing vault token remains usable, avoiding a hidden WebView from a worker.
            UnifiedLyricsAccess.read(context)?.takeIf(::isUsable)
        }

    suspend fun exchange(proof: String, calls: Call.Factory? = null): String = withContext(Dispatchers.IO) {
        require(proof.length in 1..2048 && proof.none(Char::isWhitespace)) { "BetterLyrics verification failed" }
        val body = JsonObject().apply { addProperty("token", proof) }.toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url("$ORIGIN/verify-turnstile").post(body).build()
        val response = (calls ?: client).newCall(request).awaitResponseText(maxBytes = 16_384L)
        val token = JsonParser.parseString(response).asJsonObject["jwt"]?.asString.orEmpty()
        require(isCurrentJwt(token)) {
            "BetterLyrics returned an invalid or expired token"
        }
        token
    }
}
