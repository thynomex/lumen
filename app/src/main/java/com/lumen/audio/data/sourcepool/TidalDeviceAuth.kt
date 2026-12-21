package com.lumen.audio.data.sourcepool

import android.content.Context
import android.os.SystemClock
import com.lumen.audio.BuildConfig
import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.innertube.awaitResponseText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

internal object TidalDeviceAuth {
    private const val AUTH = "https://auth.tidal.com/v1/oauth2"
    private val updateLock = Mutex()

    data class Code(val userCode: String, val deviceCode: String, val verificationUrl: String, val deadline: Long, val pollSeconds: Long)

    suspend fun begin(): Code {
        require(BuildConfig.TIDAL_CLIENT_ID.isNotBlank()) { "TIDAL client ID is missing" }
        val data = form("device_authorization", mapOf("client_id" to BuildConfig.TIDAL_CLIENT_ID,
            "scope" to "r_usr w_usr w_sub"))
        val rawUrl = data.optString("verification_uri_complete").ifBlank { data.getString("verification_uri") }
        val url = (if (rawUrl.contains("://")) rawUrl else "https://$rawUrl").toHttpUrlOrNull()
        require(url?.isHttps == true && (url.host == "tidal.com" || url.host.endsWith(".tidal.com")))
        return Code(data.getString("user_code"), data.getString("device_code"), url.toString(),
            SystemClock.elapsedRealtime() + data.optLong("expires_in", 300).coerceIn(5, 1800) * 1000,
            data.optLong("interval", 5).coerceIn(1, 60))
    }

    suspend fun finish(context: Context, code: Code) {
        var interval = code.pollSeconds
        while (SystemClock.elapsedRealtime() < code.deadline) {
            delay(interval * 1000)
            val data = token(mapOf("device_code" to code.deviceCode, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"))
            when (data.optString("error")) {
                "" -> { store(context, data); return }
                "authorization_pending" -> Unit
                "slow_down" -> interval += 5
                else -> throw IOException("TIDAL authorization was declined or expired")
            }
        }
        throw IOException("TIDAL authorization expired")
    }

    suspend fun useBearer(context: Context, value: String) {
        val request = Request.Builder().url("https://api.tidal.com/v1/sessions")
            .header("Authorization", "Bearer " + value.trim()).build()
        val data = JSONObject(SharedHttpClients.api.newCall(request).awaitResponseText())
        require(data.optLong("userId") > 0) { "TIDAL did not recognize this session" }
        withContext(Dispatchers.IO) { updateLock.withLock {
            AudioProviderAccounts.save(context, "tidal", JSONObject().put("access_token", value.trim())
                .put("userId", data.optLong("userId"))
                .put("country", data.optString("countryCode", "US")).put("name", data.optString("username", "TIDAL account")))
        } }
    }

    suspend fun current(context: Context): JSONObject? = updateLock.withLock {
        val existing = AudioProviderAccounts.read(context, "tidal") ?: return@withLock null
        val refresh = existing.optString("refresh_token")
        if (refresh.isBlank() || existing.optLong("expires_at", Long.MAX_VALUE) > System.currentTimeMillis() + 60_000L) return@withLock existing
        val next = token(mapOf("grant_type" to "refresh_token", "refresh_token" to refresh))
        if (!next.has("access_token")) return@withLock null
        val result = session(next, existing)
        AudioProviderAccounts.save(context, "tidal", result)
        result
    }

    /** Membership is consulted only when the user opens their connected account. */
    suspend fun membership(context: Context): String? = withContext(Dispatchers.IO) {
        val account = current(context) ?: return@withContext null
        val id = account.optLong("userId").takeIf { it > 0 } ?: return@withContext null
        val country = account.optString("country").takeIf { it.matches(Regex("[A-Za-z]{2}")) } ?: "US"
        val request = Request.Builder()
            .url("https://api.tidal.com/v1/users/$id/subscription?countryCode=$country")
            .header("Authorization", "Bearer " + account.getString("access_token")).build()
        membershipLabel(JSONObject(SharedHttpClients.api.newCall(request).awaitResponseText()))
    }

    internal fun membershipLabel(data: JSONObject): String? {
        val tier = data.optJSONObject("subscription")?.optString("type")?.uppercase().orEmpty()
        val quality = data.optString("highestSoundQuality").uppercase()
        return when {
            data.has("premiumAccess") && !data.optBoolean("premiumAccess") -> "Free"
            "FREE" in tier -> "Free"
            "HI_RES" in quality -> "Hi-Res"
            "LOSSLESS" in quality || "HIFI" in tier -> "HiFi"
            data.optBoolean("premiumAccess") -> "Premium"
            else -> tier.replace('_', ' ').ifBlank { null }
        }
    }

    suspend fun disconnect(context: Context) = withContext(Dispatchers.IO) {
        updateLock.withLock { AudioProviderAccounts.save(context, "tidal", null) }
    }

    private suspend fun store(context: Context, data: JSONObject) = withContext(Dispatchers.IO) {
        updateLock.withLock { AudioProviderAccounts.save(context, "tidal", session(data, null)) }
    }

    private fun session(token: JSONObject, previous: JSONObject?): JSONObject {
        val access = token.getString("access_token")
        val user = token.optJSONObject("user")
        return JSONObject().put("access_token", access)
            .put("refresh_token", token.optString("refresh_token", previous?.optString("refresh_token").orEmpty()))
            .put("expires_at", System.currentTimeMillis() + token.optLong("expires_in", 3600) * 1000)
            .put("userId", user?.optLong("userId")?.takeIf { it > 0 }
                ?: user?.optLong("id")?.takeIf { it > 0 } ?: previous?.optLong("userId"))
            .put("country", user?.optString("countryCode")?.ifBlank { null } ?: previous?.optString("country") ?: "US")
            .put("name", user?.optString("username")?.ifBlank { null } ?: previous?.optString("name") ?: "TIDAL account")
    }

    private suspend fun token(args: Map<String, String>) = form("token", buildMap {
        putAll(args)
        put("client_id", BuildConfig.TIDAL_CLIENT_ID)
        if (BuildConfig.TIDAL_CLIENT_SECRET.isNotBlank()) put("client_secret", BuildConfig.TIDAL_CLIENT_SECRET)
    })

    private suspend fun form(path: String, args: Map<String, String>): JSONObject = suspendCancellableCoroutine { cont ->
        val form = FormBody.Builder().apply { args.forEach { (k, v) -> add(k, v) } }.build()
        val call = SharedHttpClients.api.newCall(Request.Builder().url("$AUTH/$path").post(form).build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWith(Result.failure(e))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = response.use { runCatching { JSONObject(it.body.string()) } }
                if (cont.isActive) cont.resumeWith(result)
            }
        })
    }
}
