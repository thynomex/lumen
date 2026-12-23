package com.lumen.audio.data.sourcepool

import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SourcePoolClientTest {
    private val host = "https://gateway.test"
    private val readToken = "synthetic-read-token"

    private fun client(
        hosts: List<String> = listOf(host),
        token: String = readToken,
        fallbackToken: String = readToken,
        now: () -> Long = { 0L },
        request: suspend (Request) -> SourcePoolClient.Response
    ) = SourcePoolClient(
        hosts = { hosts }, readToken = { token }, fallbackToken = fallbackToken, now = now, request = request
    )

    private fun tidal(id: Long, token: String = "access-$id") = PoolFixtures.entry("tidal", id, mapOf("token" to token))
    private fun account(id: Long, token: String = "access-$id") =
        SourcePoolAccounts.TidalAccount(token, null, "US", true, poolId = id)

    @Test
    fun requestsEverySupportedServiceWithHeadersAndPaginatesWithoutDuplicatingIds() = runTest {
        val requests = mutableListOf<Request>()
        val client = client { request ->
            requests += request
            val body = when (request.url.queryParameter("service")) {
                "tidal" -> if (request.url.queryParameter("after") == null) {
                    PoolFixtures.page(tidal(205), nextAfter = 233)
                } else {
                    assertEquals("233", request.url.queryParameter("after"))
                    PoolFixtures.page(tidal(205), tidal(234))
                }
                else -> PoolFixtures.page()
            }
            SourcePoolClient.Response(200, body)
        }
        val snapshot = client.fetch(SourcePoolAccounts.Snapshot())!!
        assertEquals(setOf(205L, 234L), snapshot.tidal.map { it.poolId }.toSet())
        assertEquals(2, snapshot.tidal.size)
        assertEquals(4, requests.size)
        assertEquals(setOf("tidal", "qobuz", "deezer"), requests.map { it.url.queryParameter("service") }.toSet())
        requests.forEach { request ->
            assertEquals("/api/accounts", request.url.encodedPath)
            assertEquals("100", request.url.queryParameter("limit"))
            assertEquals("Bearer $readToken", request.header("Authorization"))
            assertEquals(readToken, request.header("x-api-key"))
            assertEquals("v2", request.header("X-Pool-Client"))
            assertEquals("application/json", request.header("Accept"))
            assertEquals("SpatialFlow/1.8.3.1 (Android)", request.header("User-Agent"))
            assertFalse(request.url.query.orEmpty().contains(readToken))
        }
    }

    @Test
    fun failedServiceRetainsItsPreviousAccountsWhileSuccessfulServicesRefresh() = runTest {
        val old = SourcePoolAccounts.Snapshot(
            tidal = listOf(account(1)),
            qobuz = listOf(SourcePoolAccounts.QobuzAccount("old", "app", "secret", true, poolId = 2)),
            deezerArls = listOf("old-arl"),
            deezerPoolIds = mapOf("old-arl" to 3L)
        )
        val client = client { request ->
            val page = when (request.url.queryParameter("service")) {
                "tidal" -> return@client SourcePoolClient.Response(400, "{}")
                "qobuz" -> PoolFixtures.page(PoolFixtures.entry("qobuz", 20, mapOf(
                    "token" to "new", "appId" to "app", "appSecret" to "secret"
                )))
                else -> PoolFixtures.page(PoolFixtures.entry("deezer", 30, mapOf("arl" to PoolFixtures.arl)))
            }
            SourcePoolClient.Response(200, page)
        }
        val updated = client.fetch(old)!!
        assertEquals(old.tidal, updated.tidal)
        assertEquals(listOf(20L), updated.qobuz.map { it.poolId })
        assertEquals(listOf(PoolFixtures.arl), updated.deezerArls)
        assertEquals(mapOf(PoolFixtures.arl to 30L), updated.deezerPoolIds)
    }

    @Test
    fun allServiceFailuresReturnNoPublishableSnapshot() = runTest {
        val client = client { throw IOException("Synthetic network failure") }
        assertNull(client.fetch(SourcePoolAccounts.Snapshot(tidal = listOf(account(1)))))
    }

    @Test
    fun failedLaterPagePreservesTheWholePreviousService() = runTest {
        val previous = SourcePoolAccounts.Snapshot(tidal = listOf(account(7)))
        val client = client { request ->
            when {
                request.url.queryParameter("service") != "tidal" -> SourcePoolClient.Response(200, PoolFixtures.page())
                request.url.queryParameter("after") == null -> SourcePoolClient.Response(200, PoolFixtures.page(tidal(99), nextAfter = 99))
                else -> SourcePoolClient.Response(400, "{}")
            }
        }
        val updated = client.fetch(previous)!!
        assertEquals(previous.tidal, updated.tidal)
    }

    @Test
    fun successfulEmptyServiceClearsPreviousAccounts() = runTest {
        val client = client { SourcePoolClient.Response(200, PoolFixtures.page()) }
        val updated = client.fetch(SourcePoolAccounts.Snapshot(tidal = listOf(account(1))))!!
        assertTrue(updated.tidal.isEmpty())
    }

    @Test
    fun rejectedPersonalTokenFallsBackAndDecryptsWithTheTokenActuallySent() = runTest {
        val personal = "synthetic-personal-token"
        val fallback = "synthetic-community-token"
        val requests = mutableListOf<Request>()
        val client = client(token = personal, fallbackToken = fallback) { request ->
            requests += request
            if (request.header("Authorization") == "Bearer $personal") {
                SourcePoolClient.Response(401, "{}")
            } else {
                assertEquals("Bearer $fallback", request.header("Authorization"))
                assertEquals(fallback, request.header("x-api-key"))
                val page = if (request.url.queryParameter("service") == "tidal") {
                    PoolFixtures.page(tidal(7, PoolFixtures.encrypt("fallback-access", fallback)))
                } else PoolFixtures.page()
                SourcePoolClient.Response(200, page)
            }
        }
        val updated = client.fetch(SourcePoolAccounts.Snapshot())!!
        assertEquals("fallback-access", updated.tidal.single().token)
        assertTrue(requests.any { it.header("Authorization") == "Bearer $personal" })
        assertTrue(requests.any { it.header("Authorization") == "Bearer $fallback" })
    }

    @Test
    fun degradedHostIsSkippedForThreeMinutesThenRetried() = runTest {
        var clock = 0L
        var gatewayFailed = false
        val contacted = mutableListOf<String>()
        val client = client(hosts = listOf(host, "https://direct.test", "https://vanity.test"), now = { clock }) { request ->
            contacted += request.url.host
            if (request.url.host == "gateway.test" && !gatewayFailed) {
                gatewayFailed = true
                SourcePoolClient.Response(503, "{}")
            } else SourcePoolClient.Response(200, PoolFixtures.page())
        }
        assertNotNull(client.fetch(SourcePoolAccounts.Snapshot()))
        assertEquals("gateway.test", contacted.first())
        assertTrue("direct.test" in contacted)
        assertFalse("vanity.test" in contacted)
        contacted.clear()
        clock = 3 * 60_000L - 1
        assertNotNull(client.fetch(SourcePoolAccounts.Snapshot()))
        assertTrue(contacted.all { it == "direct.test" })
        contacted.clear()
        clock++
        assertNotNull(client.fetch(SourcePoolAccounts.Snapshot()))
        assertEquals("gateway.test", contacted.first())
    }

    @Test
    fun paginationDecryptsEachPageWithItsOwnSuccessfulRequestToken() = runTest {
        val personal = "synthetic-personal-token"
        val fallback = "synthetic-fallback-token"
        val client = client(token = personal, fallbackToken = fallback) { request ->
            when {
                request.url.queryParameter("service") != "tidal" -> SourcePoolClient.Response(200, PoolFixtures.page())
                request.url.queryParameter("after") == null -> SourcePoolClient.Response(200, PoolFixtures.page(
                    tidal(1, PoolFixtures.encrypt("first-access", personal)), nextAfter = 1
                ))
                request.header("Authorization") == "Bearer $personal" -> SourcePoolClient.Response(401, "{}")
                else -> SourcePoolClient.Response(200, PoolFixtures.page(tidal(2, PoolFixtures.encrypt("next-access", fallback))))
            }
        }
        val updated = client.fetch(SourcePoolAccounts.Snapshot())!!
        assertEquals(setOf("first-access", "next-access"), updated.tidal.map { it.token }.toSet())
    }

    @Test
    fun paginationSkipsAHostDegradedDuringTheFirstPage() = runTest {
        val requests = mutableListOf<Request>()
        val client = client(hosts = listOf(host, "https://direct.test")) { request ->
            requests += request
            when {
                request.url.host == "gateway.test" -> SourcePoolClient.Response(503, "{}")
                request.url.queryParameter("service") != "tidal" -> SourcePoolClient.Response(200, PoolFixtures.page())
                request.url.queryParameter("after") == null -> SourcePoolClient.Response(200, PoolFixtures.page(tidal(7), nextAfter = 7))
                else -> SourcePoolClient.Response(200, PoolFixtures.page(tidal(8)))
            }
        }
        val updated = client.fetch(SourcePoolAccounts.Snapshot())!!
        assertEquals(setOf(7L, 8L), updated.tidal.map { it.poolId }.toSet())
        val tidalRequests = requests.filter { it.url.queryParameter("service") == "tidal" }
        assertEquals(listOf("gateway.test", "direct.test", "direct.test"), tidalRequests.map { it.url.host })
        assertEquals("7", tidalRequests.last().url.queryParameter("after"))
    }

    @Test
    fun personalTokenIsRetriedOnTheNextRefreshAfterTheHostCooldown() = runTest {
        val personal = "synthetic-personal-token"
        val fallback = "synthetic-fallback-token"
        var clock = 0L
        var acceptPersonal = false
        val requests = mutableListOf<Request>()
        val client = client(token = personal, fallbackToken = fallback, now = { clock }) { request ->
            requests += request
            val token = request.header("Authorization")!!.removePrefix("Bearer ")
            if (token == personal && !acceptPersonal) {
                SourcePoolClient.Response(401, "{}")
            } else {
                val page = if (request.url.queryParameter("service") == "tidal") {
                    PoolFixtures.page(tidal(7, PoolFixtures.encrypt(if (token == personal) "personal-access" else "fallback-access", token)))
                } else PoolFixtures.page()
                SourcePoolClient.Response(200, page)
            }
        }
        assertEquals("fallback-access", client.fetch(SourcePoolAccounts.Snapshot())!!.tidal.single().token)
        requests.clear()
        clock = 3 * 60_000L
        acceptPersonal = true
        assertEquals("personal-access", client.fetch(SourcePoolAccounts.Snapshot())!!.tidal.single().token)
        assertTrue(requests.isNotEmpty())
        assertTrue(requests.all { it.header("Authorization") == "Bearer $personal" })
    }

    @Test
    fun repeatedPaginationCursorStopsAndPreservesPreviousService() = runTest {
        var tidalRequests = 0
        val client = client { request ->
            if (request.url.queryParameter("service") == "tidal") {
                tidalRequests++
                SourcePoolClient.Response(200, PoolFixtures.page(tidal(99), nextAfter = 1))
            } else SourcePoolClient.Response(200, PoolFixtures.page())
        }
        val previous = SourcePoolAccounts.Snapshot(tidal = listOf(account(7)))
        val updated = client.fetch(previous)!!
        assertEquals(2, tidalRequests)
        assertEquals(previous.tidal, updated.tidal)
    }

    @Test
    fun paginationStopsAfterTwentyPagesAndPreservesPreviousService() = runTest {
        var tidalRequests = 0
        val client = client { request ->
            if (request.url.queryParameter("service") == "tidal") {
                tidalRequests++
                SourcePoolClient.Response(200, PoolFixtures.page(tidal(100L + tidalRequests), nextAfter = tidalRequests.toLong()))
            } else SourcePoolClient.Response(200, PoolFixtures.page())
        }
        val previous = SourcePoolAccounts.Snapshot(tidal = listOf(account(7)))
        val updated = client.fetch(previous)!!
        assertEquals(20, tidalRequests)
        assertEquals(previous.tidal, updated.tidal)
    }

    @Test
    fun reportPostsPoolIdAndMergesReplacementUsingItsNewId() = runTest {
        val requests = mutableListOf<Request>()
        val client = client { request ->
            requests += request
            SourcePoolClient.Response(200, PoolFixtures.replacement(tidal(99, PoolFixtures.encrypt("replacement", readToken))))
        }
        val previous = SourcePoolAccounts.Snapshot(
            tidal = listOf(account(7), account(8)),
            qobuz = listOf(SourcePoolAccounts.QobuzAccount("qobuz", "app", "secret", true, poolId = 10))
        )
        val updated = client.report("tidal", 7, "expired", previous)!!
        assertEquals(setOf(8L, 99L), updated.tidal.map { it.poolId }.toSet())
        assertEquals("replacement", updated.tidal.single { it.poolId == 99L }.token)
        assertEquals(previous.qobuz, updated.qobuz)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("/api/report", request.url.encodedPath)
        assertEquals("Bearer $readToken", request.header("Authorization"))
        assertEquals(readToken, request.header("x-api-key"))
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        val body = JsonParser.parseString(buffer.readUtf8()).asJsonObject
        assertEquals(7L, body["id"].asLong)
        assertEquals("tidal", body["service"].asString)
        assertEquals("expired", body["reason"].asString)
    }

    @Test
    fun reportReplacementUsesFallbackReadKeyAfterPersonalAuthorizationExpires() = runTest {
        val personal = "synthetic-personal-token"
        val fallback = "synthetic-fallback-token"
        val client = client(token = personal, fallbackToken = fallback) { request ->
            if (request.header("Authorization") == "Bearer $personal") {
                SourcePoolClient.Response(401, "{}")
            } else {
                assertEquals("Bearer $fallback", request.header("Authorization"))
                SourcePoolClient.Response(200, PoolFixtures.replacement(tidal(99, PoolFixtures.encrypt("new-access", fallback))))
            }
        }
        val updated = client.report("tidal", 7, "expired", SourcePoolAccounts.Snapshot(tidal = listOf(account(7))))!!
        assertEquals(99L, updated.tidal.single().poolId)
        assertEquals("new-access", updated.tidal.single().token)
    }

    @Test
    fun replacementAlreadyInSnapshotIsUpdatedWithoutDuplicatingOrDroppingIt() = runTest {
        val client = client { SourcePoolClient.Response(200, PoolFixtures.replacement(tidal(8, "new-access"))) }
        val updated = client.report("tidal", 7, "expired", SourcePoolAccounts.Snapshot(tidal = listOf(account(7), account(8))))!!
        assertEquals(listOf(8L), updated.tidal.map { it.poolId })
        assertEquals("new-access", updated.tidal.single().token)
    }

    @Test
    fun flattenedReplacementWithoutIdRetainsTheReportedId() = runTest {
        val replacement = PoolFixtures.payload(mapOf(
            "token" to PoolFixtures.encrypt("new-qobuz", readToken),
            "appId" to PoolFixtures.encrypt("app", readToken),
            "appSecret" to PoolFixtures.encrypt("secret", readToken),
            "premium" to true
        ))
        val client = client { SourcePoolClient.Response(200, PoolFixtures.replacement(replacement)) }
        val old = SourcePoolAccounts.QobuzAccount("old", "old-app", "old-secret", true, poolId = 20)
        val updated = client.report("qobuz", 20, "unauthorized", SourcePoolAccounts.Snapshot(qobuz = listOf(old)))!!
        assertEquals(listOf(SourcePoolAccounts.QobuzAccount("new-qobuz", "app", "secret", true, poolId = 20)), updated.qobuz)
    }

    @Test
    fun deezerReplacementUpdatesItsArlAndIdMappingTogether() = runTest {
        val newArl = "b".repeat(192)
        val client = client {
            SourcePoolClient.Response(200, PoolFixtures.replacement(PoolFixtures.entry("deezer", 30,
                mapOf("arl" to PoolFixtures.encrypt(newArl, readToken)))))
        }
        val previous = SourcePoolAccounts.Snapshot(
            deezerArls = listOf(PoolFixtures.arl), deezerPoolIds = mapOf(PoolFixtures.arl to 3L)
        )
        val updated = client.report("deezer", 3, "arl rejected", previous)!!
        assertEquals(listOf(newArl), updated.deezerArls)
        assertEquals(mapOf(newArl to 30L), updated.deezerPoolIds)
    }

    @Test
    fun notFoundUnauthorizedAndEmptyReplacementDropOnlyTheReportedAccount() = runTest {
        for (status in listOf(404, 401, 200)) {
            val client = client { SourcePoolClient.Response(status, "{\"ok\":true}") }
            val updated = client.report("tidal", 7, "expired", SourcePoolAccounts.Snapshot(tidal = listOf(account(7), account(8))))!!
            assertEquals(listOf(8L), updated.tidal.map { it.poolId })
        }
    }

    @Test
    fun malformedReportResponseAndNetworkFailureLeaveSnapshotUnchanged() = runTest {
        val previous = SourcePoolAccounts.Snapshot(tidal = listOf(account(7)))
        val malformed = client { SourcePoolClient.Response(200, "{") }
        assertNull(malformed.report("tidal", 7, "expired", previous))
        val disconnected = client { throw IOException("Synthetic network failure") }
        assertNull(disconnected.report("tidal", 7, "expired", previous))
    }

    @Test
    fun reportsAreDeduplicatedByServiceAndIdForTenMinutes() = runTest {
        var clock = 0L
        var requests = 0
        val client = client(now = { clock }) {
            requests++
            SourcePoolClient.Response(200, PoolFixtures.replacement(tidal(7, "new")))
        }
        val previous = SourcePoolAccounts.Snapshot(
            tidal = listOf(account(7)),
            qobuz = listOf(SourcePoolAccounts.QobuzAccount("qobuz", "app", "secret", true, poolId = 7))
        )
        assertNotNull(client.report("tidal", 7, "expired", previous))
        assertNull(client.report("tidal", 7, "expired", previous))
        assertEquals(1, requests)
        client.report("qobuz", 7, "expired", previous)
        assertEquals(2, requests)
        clock = 10 * 60_000L - 1
        assertNull(client.report("tidal", 7, "expired", previous))
        assertEquals(2, requests)
        clock++
        assertNotNull(client.report("tidal", 7, "expired", previous))
        assertEquals(3, requests)
    }

    @Test
    fun concurrentReportsShareTheDeduplicationWindowBeforeTheResponseArrives() = runTest {
        var requests = 0
        val response = CompletableDeferred<SourcePoolClient.Response>()
        val client = client {
            requests++
            response.await()
        }
        val previous = SourcePoolAccounts.Snapshot(tidal = listOf(account(7)))
        val first = async { client.report("tidal", 7, "expired", previous) }
        runCurrent()
        assertNull(client.report("tidal", 7, "expired", previous))
        assertEquals(1, requests)
        response.complete(SourcePoolClient.Response(200, PoolFixtures.replacement(tidal(99))))
        assertEquals(99L, first.await()!!.tidal.single().poolId)
    }
}
