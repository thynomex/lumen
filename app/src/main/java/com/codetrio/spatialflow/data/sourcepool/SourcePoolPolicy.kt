package com.codetrio.spatialflow.data.sourcepool

import android.content.Context
import android.content.SharedPreferences
import com.codetrio.spatialflow.BuildConfig
import com.codetrio.spatialflow.util.QualityModeSelector
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.ResponseBody
import java.io.IOException

internal object SourcePoolPolicy {
    fun httpsBase(raw: String): String? {
        val url = raw.trim().toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null) return null
        return url.toString().trimEnd('/')
    }

    val gateway = httpsBase(BuildConfig.COMMUNITY_GATEWAY_URL)
    val direct = httpsBase(BuildConfig.SOURCE_PROVIDER_URL)
    val hasDirectAccess get() = direct != null && BuildConfig.SOURCE_POOL_KEY.isNotBlank()

    private const val OFFLINE = "offline_only_mode"
    private const val DATA_SAVER = "data_saver"
    private const val LOSSLESS = QualityModeSelector.KEY_LOSSLESS_SOURCE_POOL
    val preferenceKeys = setOf(OFFLINE, DATA_SAVER, LOSSLESS)

    fun enabled(offline: Boolean, dataSaver: Boolean, lossless: Boolean): Boolean =
        !offline && !dataSaver && lossless

    fun enabled(prefs: SharedPreferences): Boolean = enabled(
        offline = prefs.getBoolean(OFFLINE, false),
        dataSaver = prefs.getBoolean(DATA_SAVER, false),
        lossless = prefs.getBoolean(LOSSLESS, true)
    )

    fun enabled(context: Context): Boolean =
        enabled(context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE))

    fun canRefresh(context: Context): Boolean =
        enabled(context) && (hasDirectAccess || (gateway != null && SourcePoolAccounts.hasPersonalToken(context)))
}

// Probe at most one byte past the limit, including chunked or transparently decompressed responses.
internal const val MAX_POOL_RESPONSE_BYTES = 1_048_576L

internal fun ResponseBody.readPoolText(): String {
    if (contentLength() > MAX_POOL_RESPONSE_BYTES || source().request(MAX_POOL_RESPONSE_BYTES + 1)) {
        throw IOException("Source Pool response too large")
    }
    return string()
}
