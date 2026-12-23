package com.lumen.audio.data.sourcepool

import com.lumen.audio.data.innertube.InnerTubeHttpException
import org.json.JSONObject
import java.io.IOException

internal class PoolAuthenticationException(val reason: String) : IOException(reason)

/** Return a short reason without copying provider messages or credentials into reports. */
internal fun poolAuthFailureReason(error: Throwable): String? {
    val chain = generateSequence(error) { it.cause }.take(8).toList()
    chain.filterIsInstance<PoolAuthenticationException>().firstOrNull()?.let { return it.reason }
    chain.filterIsInstance<InnerTubeHttpException>().firstOrNull { it.statusCode in setOf(401, 403) }
        ?.let { return "http_${it.statusCode}" }
    return chain.firstNotNullOfOrNull { poolAuthFailureReason(it.message.orEmpty()) }
}

internal fun poolAuthFailureReason(message: String): String? {
    val text = message.lowercase(java.util.Locale.ROOT)
    return when {
        Regex("\\b(?:http\\s*)?401\\b").containsMatchIn(text) -> "http_401"
        Regex("\\b(?:http\\s*)?403\\b").containsMatchIn(text) -> "http_403"
        "unauthorized" in text || "unauthorised" in text -> "unauthorized"
        "user_auth_required" in text || "authentication required" in text -> "unauthorized"
        "expired" in text -> "expired"
        "invalid" in text -> "invalid"
        "token" in text -> "token_rejected"
        "arl" in text && ("reject" in text || "denied" in text) -> "arl_rejected"
        else -> null
    }
}

internal fun JSONObject.requirePoolAuthorization(): JSONObject {
    val status = optInt("statusCode", optInt("status", 0))
    if (status == 401 || status == 403) throw PoolAuthenticationException("http_$status")
    for (field in listOf("error", "errors", "error_description", "message", "userMessage")) {
        val reason = poolAuthFailureReason(optString(field)) ?: continue
        throw PoolAuthenticationException(reason)
    }
    val data = optJSONArray("data")
    for (index in 0 until minOf(data?.length() ?: 0, 16)) {
        val item = data?.optJSONObject(index) ?: continue
        for (field in listOf("error", "errors")) {
            val reason = poolAuthFailureReason(item.optString(field)) ?: continue
            throw PoolAuthenticationException(reason)
        }
    }
    return this
}
