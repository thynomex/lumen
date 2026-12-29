package com.codetrio.spatialflow.data.sourcepool

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Transport and clock injection keep leasing and reporting independently testable. */
internal class SourcePoolLeaseClient(
    gateway: String?,
    private val readToken: () -> String?,
    private val now: () -> Long,
    private val request: suspend (Request) -> Response,
    private val logFailure: (String, Long?, Int?, Exception?) -> Unit = { _, _, _, _ -> }
) {
    data class Response(val code: Int, val body: String)
    data class ReportChange(val replacement: SourcePoolAccounts.Snapshot?)
    private data class AuthorizedResponse(val response: Response, val token: String)
    private val endpoint = gateway?.let(SourcePoolPolicy::httpsBase)
    private val reports = mutableMapOf<Pair<String, Long>, Long>()

    @Synchronized
    fun reset() {
        reports.clear()
    }

    suspend fun fetch(): SourcePoolAccounts.Snapshot? = coroutineScope {
        if (endpoint == null || readToken().isNullOrBlank()) return@coroutineScope null
        val results = SERVICES.map { service -> async {
            try {
                service to fetchService(service)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logFailure(service, null, null, error)
                service to null
            }
        } }.awaitAll().toMap()
        if (results.values.all { it == null }) return@coroutineScope null
        // A partial response must never renew a credential absent from this refresh.
        SourcePoolAccounts.Snapshot(
            results["tidal"]?.tidal.orEmpty(),
            results["qobuz"]?.qobuz.orEmpty(),
            results["deezer"]?.deezerArls.orEmpty(),
            results["deezer"]?.deezerPoolIds.orEmpty()
        )
    }

    private suspend fun fetchService(service: String): SourcePoolAccounts.Snapshot {
        val tidal = linkedMapOf<Long?, SourcePoolAccounts.TidalAccount>()
        val qobuz = linkedMapOf<Long?, SourcePoolAccounts.QobuzAccount>()
        val deezer = linkedMapOf<Long, String>()
        val cursors = mutableSetOf<Long>()
        var after: Long? = null
        repeat(MAX_PAGES) {
            val query = buildMap {
                put("service", service)
                put("limit", "100")
                after?.let { put("after", it.toString()) }
            }
            val response = exchange("/api/accounts", query = query)
            if (response.response.code != 200) throw IOException("Source Pool HTTP " + response.response.code)
            val page = SourcePoolAccounts.parsePage(response.response.body, response.token, service)
            page.snapshot.tidal.forEach { tidal.putIfAbsent(it.poolId, it) }
            page.snapshot.qobuz.forEach { qobuz.putIfAbsent(it.poolId, it) }
            page.snapshot.deezerPoolIds.forEach { (arl, id) -> deezer.putIfAbsent(id, arl) }
            val next = page.nextAfter
            if (next == null) return SourcePoolAccounts.Snapshot(tidal.values.toList(), qobuz.values.toList(),
                deezer.values.distinct(), deezer.entries.associate { it.value to it.key })
            if (!cursors.add(next)) throw IOException("Repeated Source Pool cursor")
            after = next
        }
        throw IOException("Too many Source Pool pages")
    }

    suspend fun report(service: String, id: Long, reason: String, previous: SourcePoolAccounts.Snapshot): SourcePoolAccounts.Snapshot? =
        reportChange(service, id, reason, previous)?.let { merge(previous, service, id, it.replacement) }

    suspend fun reportChange(service: String, id: Long, reason: String, previous: SourcePoolAccounts.Snapshot): ReportChange? {
        if (service !in SERVICES || id <= 0 || !previous.contains(service, id)) return null
        return try {
            val key = service to id
            synchronized(this) {
                val timestamp = now()
                reports.entries.removeAll { it.value <= timestamp }
                if (reports.containsKey(key)) return null
                reports[key] = timestamp + REPORT_DELAY_MS
            }
            val body = JsonObject().apply {
                addProperty("id", id)
                addProperty("service", service)
                addProperty("reason", reason.take(160))
            }.toString()
            val result = exchange("/api/report", body = body)
            when (result.response.code) {
                200 -> ReportChange(SourcePoolAccounts.parseReplacement(result.response.body, result.token, service, id))
                401, 404 -> ReportChange(null)
                else -> null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            logFailure(service, id, null, error)
            null
        }
    }

    private fun merge(
        previous: SourcePoolAccounts.Snapshot, service: String, id: Long, replacement: SourcePoolAccounts.Snapshot?
    ): SourcePoolAccounts.Snapshot {
        val tidal = if (service == "tidal") {
            val next = replacement?.tidal.orEmpty()
            previous.tidal.filter { it.poolId != id && it.poolId !in next.map { account -> account.poolId } } + next
        } else previous.tidal
        val qobuz = if (service == "qobuz") {
            val next = replacement?.qobuz.orEmpty()
            previous.qobuz.filter { it.poolId != id && it.poolId !in next.map { account -> account.poolId } } + next
        } else previous.qobuz
        val deezerIds = if (service == "deezer") {
            val next = replacement?.deezerPoolIds.orEmpty()
            previous.deezerPoolIds.filterValues { it != id && it !in next.values } + next
        } else previous.deezerPoolIds
        val arls = if (service == "deezer") {
            (previous.deezerArls.filter { previous.deezerPoolIds[it] != id &&
                previous.deezerPoolIds[it] !in replacement?.deezerPoolIds?.values.orEmpty() } +
                replacement?.deezerArls.orEmpty()).distinct()
        } else previous.deezerArls
        return SourcePoolAccounts.Snapshot(tidal, qobuz, arls, deezerIds)
    }

    // Never retry a personal credential on another origin or replace it after a rejection.
    private suspend fun exchange(
        path: String, query: Map<String, String> = emptyMap(), body: String? = null
    ): AuthorizedResponse {
        val base = endpoint ?: throw IOException("No authorized HTTPS gateway")
        val token = readToken()?.takeIf { it.isNotBlank() } ?: throw IOException("No gateway credential")
        val url = (base + path).toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .header("x-api-key", token)
            .header("X-Pool-Client", "v2")
            .header("Accept", "application/json")
            .header("User-Agent", "Lumen/" + com.codetrio.spatialflow.BuildConfig.VERSION_NAME + " (Android)")
            .apply { if (body != null) post(body.toRequestBody("application/json".toMediaType())) }
            .build()
        return AuthorizedResponse(this.request(request), token)
    }

    companion object {
        private val SERVICES = listOf("tidal", "qobuz", "deezer")
        private const val MAX_PAGES = 20
        private const val REPORT_DELAY_MS = 10 * 60_000L
    }
}
