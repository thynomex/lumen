package com.codetrio.spatialflow.data.sourcepool

import android.content.Context
import android.util.Log
import com.codetrio.spatialflow.BuildConfig
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object SourcePoolClient {

    private const val TAG = "SourcePoolClient"
    private const val DEFAULT_COOLDOWN_MS = 3 * 60 * 1000L

    private val directPoolBase get() = SourcePoolPolicy.direct.orEmpty()
    private val effectivePoolKey get() = BuildConfig.SOURCE_POOL_KEY.trim()
    private val gson = Gson()

    val isCommunityGatewayConfigured: Boolean
        get() = SourcePoolAccounts.gatewayBase().isNotBlank()

    private val degradedHostsUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    val isGatewayDegraded: Boolean
        get() = availableGatewayHosts().isEmpty()

    fun notifyGatewayFailure(retryAfterSeconds: Long? = null, host: String? = null) {
        val cooldownMs = retryAfterSeconds
            ?.coerceIn(60L, 15 * 60L)
            ?.times(1000L)
            ?: DEFAULT_COOLDOWN_MS
        val deadline = System.currentTimeMillis() + cooldownMs
        val targets = if (host != null) listOf(host.trimEnd('/')) else SourcePoolAccounts.gatewayHosts()
        targets.forEach { degradedHostsUntil[it] = deadline }
        Log.w(TAG, "Community Gateway marked degraded (${cooldownMs / 1000}s) for ${targets.joinToString { hostLabel(it) }}; directly falling back to configured source pool")
    }

    private fun hostLabel(host: String): String = runCatching {
        java.net.URI(host).host ?: host
    }.getOrDefault(host)

    fun isGatewayHostAvailable(host: String): Boolean {
        val key = host.trimEnd('/')
        val until = degradedHostsUntil[key] ?: return true
        return if (System.currentTimeMillis() < until) {
            false
        } else {
            degradedHostsUntil.remove(key)
            true
        }
    }

    fun availableGatewayHosts(): List<String> =
        SourcePoolAccounts.gatewayHosts().filter { isGatewayHostAvailable(it) }

    fun isGatewayAvailable(): Boolean {
        if (!isCommunityGatewayConfigured) return false
        return availableGatewayHosts().isNotEmpty()
    }

    private fun shouldDegradeGateway(code: Int): Boolean = code in 401..403 || code >= 500

    private val httpClient: OkHttpClient by lazy {
        com.codetrio.spatialflow.data.network.NetworkHub.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val userAgent: String
        get() = "Lumen/${BuildConfig.VERSION_NAME} (Android)"

    private fun Request.Builder.applyPoolHeaders(
        context: Context?,
        bearerKey: String?,
        allowHandshake: Boolean
    ): Request.Builder {
        header("Accept", "application/json")
        header("User-Agent", userAgent)
        header("X-Pool-Client", "v2")
        val trimmedKey = bearerKey?.trim().orEmpty()
        if (trimmedKey.isNotEmpty()) {
            header("Authorization", "Bearer $trimmedKey")
            header("x-api-key", trimmedKey)
        } else if (allowHandshake && context != null) {
            SourcePoolSecurityHandshake.buildHandshakeHeaders(context).forEach { (k, v) ->
                header(k, v)
            }
        }
        return this
    }

    suspend fun fetchStatus(context: Context? = null): Result<SourcePoolStatusResponse> = withContext(Dispatchers.IO) {
        if (context == null || !SourcePoolPolicy.enabled(context)) {
            return@withContext Result.failure(IllegalStateException("Source Pool disabled"))
        }
        for (host in availableGatewayHosts()) {
            try {
                val request = Request.Builder()
                    .url("$host/api/status")
                    .applyPoolHeaders(context, bearerKey = null, allowHandshake = true)
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val bodyString = response.body.readPoolText()
                        if (bodyString.isNotBlank()) {
                            val parsed = gson.fromJson(bodyString, SourcePoolStatusResponse::class.java)
                            return@withContext Result.success(parsed)
                        }
                    }
                    if (shouldDegradeGateway(response.code)) {
                        notifyGatewayFailure(response.header("Retry-After")?.toLongOrNull(), host)
                    }
                    Log.w(TAG, "Community Gateway ${hostLabel(host)} /api/status returned HTTP ${response.code}")
                }
            } catch (e: Exception) {
                notifyGatewayFailure(host = host)
                Log.w(TAG, "Community Gateway ${hostLabel(host)} /api/status exception: ${e.message}")
            }
        }

        // Step 2: Fallback directly to provider pool
        val fallbackBase = directPoolBase
        if (fallbackBase.isBlank()) {
            return@withContext Result.failure(IllegalStateException("No source pool endpoint configured"))
        }
        try {
            val directUrl = "$fallbackBase/api/status"
            val requestBuilder = Request.Builder()
                .url(directUrl)
                .applyPoolHeaders(context, bearerKey = effectivePoolKey, allowHandshake = false)

            httpClient.newCall(requestBuilder.get().build()).execute().use { response ->
                if (response.isSuccessful) {
                    val bodyString = response.body.readPoolText()
                    if (bodyString.isNotBlank()) {
                        val parsed = gson.fromJson(bodyString, SourcePoolStatusResponse::class.java)
                        return@withContext Result.success(parsed)
                    }
                }
                Result.failure(IllegalStateException("Direct pool /api/status returned HTTP ${response.code}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchSourcesFeed(context: Context? = null): Result<SourcesFeedResponse> = withContext(Dispatchers.IO) {
        if (context == null || !SourcePoolPolicy.enabled(context)) {
            return@withContext Result.failure(IllegalStateException("Source Pool disabled"))
        }
        val effectiveKey = effectivePoolKey
        val fallbackBase = directPoolBase
        if (fallbackBase.isBlank() || effectiveKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("No authenticated direct source pool endpoint configured"))
        }
        val endpoint = "$fallbackBase/api/sources"
        try {
            val requestBuilder = Request.Builder()
                .url(endpoint)
                .applyPoolHeaders(context, bearerKey = effectiveKey, allowHandshake = false)

            httpClient.newCall(requestBuilder.get().build()).execute().use { response ->
                if (response.isSuccessful) {
                    val bodyString = response.body.readPoolText()
                    if (bodyString.isNotBlank()) {
                        val parsed = gson.fromJson(bodyString, SourcesFeedResponse::class.java)
                        Log.d(TAG, "Provider pool direct feed succeeded from $endpoint")
                        return@withContext Result.success(parsed)
                    }
                }
                Log.w(TAG, "Provider pool direct $endpoint returned HTTP ${response.code}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Provider pool direct $endpoint exception: ${e.message}")
        }

        Result.failure(IllegalStateException("Source Pool request failed"))
    }

    /**
     * Fetches verified API instances for a service (`tidal`, `qobuz`, `deezer`, `amazon-music`)
     * from the configured source pool `/api/instances/{service}`.
     */
    suspend fun fetchInstances(
        service: String,
        context: Context? = null
    ): List<SourceApiEntry> = withContext(Dispatchers.IO) {
        if (context == null || !SourcePoolPolicy.enabled(context)) return@withContext emptyList()
        val effectiveKey = effectivePoolKey
        val path = "/api/instances/$service"
        val fallbackBase = directPoolBase
        if (fallbackBase.isBlank() || effectiveKey.isBlank()) return@withContext emptyList()
        try {
            val request = Request.Builder()
                .url("$fallbackBase$path")
                .applyPoolHeaders(context, bearerKey = effectiveKey, allowHandshake = false)
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val raw = response.body.readPoolText()
                    parseInstancesJson(raw)?.let { return@withContext it }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct $fallbackBase$path error: ${e.message}")
        }
        emptyList()
    }

    private fun parseInstancesJson(raw: String): List<SourceApiEntry>? {
        if (raw.isBlank()) return null
        return runCatching {
            val trimmed = raw.trim()
            val array = if (trimmed.startsWith("[")) {
                org.json.JSONArray(trimmed)
            } else {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("instances")
                    ?: obj.optJSONArray("apis")
                    ?: obj.optJSONArray("data")
                    ?: return@runCatching null
            }
            val out = mutableListOf<SourceApiEntry>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val baseUrl = item.optString("baseUrl").ifBlank { item.optString("url") }
                if (baseUrl.isBlank()) continue
                out.add(
                    SourceApiEntry(
                        id = item.optInt("id", i),
                        premium = item.optBoolean("premium", false),
                        status = item.optString("status", "alive"),
                        latencyMs = item.optLong("latencyMs").takeIf { item.has("latencyMs") },
                        lastCheckedAt = item.optString("lastCheckedAt").takeIf { it.isNotBlank() },
                        baseUrl = baseUrl,
                        healthPath = item.optString("healthPath").takeIf { it.isNotBlank() }
                    )
                )
            }
            out
        }.getOrNull()
    }

    suspend fun postReport(
        context: Context? = null,
        service: String,
        id: Long,
        reason: String
    ): JSONObject? = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("id", id)
            put("service", service)
            if (reason.isNotBlank()) put("reason", reason)
        }.toString()
        val mediaType = "application/json; charset=utf-8".toMediaType()

        if (context == null || !SourcePoolPolicy.enabled(context)) return@withContext null
        val fallbackBase = directPoolBase
        val key = effectivePoolKey
        if (fallbackBase.isBlank() || key.isBlank()) return@withContext null

        try {
            val request = Request.Builder()
                .url("$fallbackBase/api/report")
                .applyPoolHeaders(context, bearerKey = key, allowHandshake = false)
                .post(body.toRequestBody(mediaType))
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val raw = response.body.readPoolText()
                if (raw.isBlank()) null else JSONObject(raw)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct /api/report error: ${e.message}")
            null
        }
    }

    fun computeSummary(response: SourcePoolStatusResponse): SourcePoolSummary {
        val categories = response.resolvedCategories()
        val total = categories.sumOf { it.total }.takeIf { it > 0 } ?: response.total
        val alive = categories.sumOf { it.alive }.takeIf { it > 0 } ?: response.alive
        val premium = categories.sumOf { it.premium }
        val dead = categories.sumOf { it.dead }.takeIf { it > 0 } ?: response.dead
        val pending = categories.sumOf { it.pending }.takeIf { it > 0 } ?: response.pending

        val uptimes = categories.mapNotNull { it.uptimePct }
        val avgUptime = if (uptimes.isNotEmpty()) uptimes.average() else null

        val hasDown = categories.any { it.isDown }
        val allOperational = categories.isNotEmpty() && categories.all { it.isOperational }

        val verdict = when {
            allOperational -> HealthVerdict.OPERATIONAL
            hasDown && alive > 0 -> HealthVerdict.DEGRADED
            alive == 0 && total > 0 -> HealthVerdict.DOWN
            else -> HealthVerdict.OPERATIONAL
        }

        return SourcePoolSummary(
            totalEntries = total,
            totalAlive = alive,
            totalPremium = premium,
            totalDead = dead,
            totalPending = pending,
            averageUptimePct = avgUptime,
            overallHealth = verdict,
            lastGeneratedAt = response.generatedAt
        )
    }
}
