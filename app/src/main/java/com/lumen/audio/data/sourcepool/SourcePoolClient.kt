package com.lumen.audio.data.sourcepool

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
internal class SourcePoolClient(
    private val hosts: () -> List<String>,
    private val readToken: () -> String,
    private val fallbackToken: String,
    private val now: () -> Long,
    private val request: suspend (Request) -> Response,
    private val logFailure: (String, Long?, Int?, Exception?) -> Unit = { _, _, _, _ -> }
) {
    data class Response(val code: Int, val body: String)
    data class ReportChange(val replacement: SourcePoolAccounts.Snapshot?)
    private data class AuthorizedResponse(val response: Response, val token: String)
    private val degradedUntil = mutableMapOf<String, Long>()
    private val reports = mutableMapOf<Pair<String, Long>, Long>()
    private var configuredToken: String? = null
    private var activeToken: String? = null

    @Synchronized
    fun reset() {
        degradedUntil.clear()
        reports.clear()
        configuredToken = null
        activeToken = null
    }

    suspend fun fetch(previous: SourcePoolAccounts.Snapshot): SourcePoolAccounts.Snapshot? = coroutineScope {
        token(retryPersonal = true)
        // All services in this refresh can try the hosts eligible when the refresh began.
        val available = availableHosts()
        val results = SERVICES.map { service -> async {
            try {
                service to fetchService(service, available)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logFailure(service, null, null, error)
                service to null
            }
        } }.awaitAll().toMap()
        if (results.values.all { it == null }) return@coroutineScope null
        SourcePoolAccounts.Snapshot(
            results["tidal"]?.tidal ?: previous.tidal,
            results["qobuz"]?.qobuz ?: previous.qobuz,
            results["deezer"]?.deezerArls ?: previous.deezerArls,
            results["deezer"]?.deezerPoolIds ?: previous.deezerPoolIds
        )
    }

    private suspend fun fetchService(service: String, available: List<String>): SourcePoolAccounts.Snapshot {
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
            val pageHosts = if (after == null) available else available.filter { it in availableHosts() }
            val response = exchange("/api/accounts", service, query = query, available = pageHosts)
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
            token()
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
            val result = exchange("/api/report", service, id, body = body)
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

    private fun SourcePoolAccounts.Snapshot.contains(service: String, id: Long): Boolean = when (service) {
        "tidal" -> tidal.any { it.poolId == id }
        "qobuz" -> qobuz.any { it.poolId == id }
        "deezer" -> id in deezerPoolIds.values
        else -> false
    }

    private fun token(retryPersonal: Boolean = false): String {
        val configured = readToken()
        return synchronized(this) {
            if (configured != configuredToken) {
                reset()
                configuredToken = configured
                activeToken = configured
            }
            if (retryPersonal) activeToken = configured
            activeToken ?: configured
        }
    }

    @Synchronized
    private fun availableHosts(): List<String> = hosts().distinct().filter { (degradedUntil[it] ?: 0L) <= now() }

    private suspend fun exchange(
        path: String, service: String, id: Long? = null,
        query: Map<String, String> = emptyMap(), body: String? = null, available: List<String> = availableHosts()
    ): AuthorizedResponse {
        var read = token()
        var last: AuthorizedResponse? = null
        for (host in available) {
            val url = (host.trimEnd('/') + path).toHttpUrl().newBuilder().apply {
                query.forEach { (name, value) -> addQueryParameter(name, value) }
            }.build()
            suspend fun send(token: String): Response = request(Request.Builder().url(url)
                .header("Authorization", "Bearer " + token)
                .header("x-api-key", token)
                .header("X-Pool-Client", "v2")
                .header("Accept", "application/json")
                .header("User-Agent", "SpatialFlow/1.8.3.1 (Android)")
                .apply { if (body != null) post(body.toRequestBody("application/json".toMediaType())) }
                .build())
            try {
                var response = send(read)
                if (response.code == 401 && read != fallbackToken) {
                    degrade(host)
                    synchronized(this) { if (activeToken == read) activeToken = fallbackToken }
                    read = fallbackToken
                    response = send(read)
                }
                last = AuthorizedResponse(response, read)
                if (response.code == 200 || body != null && response.code == 404) return last
                logFailure(service, id, response.code, null)
                if (response.code in listOf(401, 403) || response.code >= 500) degrade(host)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                degrade(host)
                logFailure(service, id, null, error)
            }
        }
        return last ?: throw IOException("No available Source Pool hosts")
    }

    @Synchronized
    private fun degrade(host: String) { degradedUntil[host] = now() + HOST_RETRY_MS }

    companion object {
        private val SERVICES = listOf("tidal", "qobuz", "deezer")
        private const val MAX_PAGES = 20
        private const val HOST_RETRY_MS = 3 * 60_000L
        private const val REPORT_DELAY_MS = 10 * 60_000L
    }
}
