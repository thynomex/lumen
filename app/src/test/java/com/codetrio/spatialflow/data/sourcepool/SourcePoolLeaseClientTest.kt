package com.codetrio.spatialflow.data.sourcepool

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
class SourcePoolLeaseClientTest {
    private val host = "https://gateway.test"
    private val readToken = "synthetic-read-token"

    private fun client(
        gateway: String? = host,
        token: String = readToken,
        now: () -> Long = { 0L },
        request: suspend (Request) -> SourcePoolLeaseClient.Response
    ) = SourcePoolLeaseClient(
        gateway = gateway, readToken = { token }, now = now, request = request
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
            SourcePoolLeaseClient.Response(200, body)
        }
        val snapshot = client.fetch()!!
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
            assertTrue(request.header("User-Agent").orEmpty().startsWith("Lumen/"))
            assertFalse(request.url.query.orEmpty().contains(readToken))
        }
    }

    @Test
    fun partialRefreshDoesNotRenewAnAbsentProvider() = runTest {
        var first = true
        val client = client { request ->
            val page = when (request.url.queryParameter("service")) {
                "tidal" -> if (first) PoolFixtures.page(tidal(1)) else return@client SourcePoolLeaseClient.Response(400, "{}")
                "qobuz" -> PoolFixtures.page(PoolFixtures.entry("qobuz", 20, mapOf(
                    "token" to "new", "appId" to "app", "appSecret" to "secret"
                )))
                else -> PoolFixtures.page(PoolFixtures.entry("deezer", 30, mapOf("arl" to PoolFixtures.arl)))
            }
            SourcePoolLeaseClient.Response(200, page)
        }
        assertEquals(1L, client.fetch()!!.tidal.single().poolId)
        first = false
        val updated = client.fetch()!!
        assertTrue(updated.tidal.isEmpty())
        assertEquals(listOf(20L), updated.qobuz.map { it.poolId })
        assertEquals(listOf(PoolFixtures.arl), updated.deezerArls)
        assertEquals(mapOf(PoolFixtures.arl to 30L), updated.deezerPoolIds)
    }

    @Test
    fun allServiceFailuresReturnNoPublishableSnapshot() = runTest {
        val client = client { throw IOException("Synthetic network failure") }
        assertNull(client.fetch())
    }

    @Test
    fun failedLaterPagePublishesNoPartialCredentials() = runTest {
        val client = client { request ->
            when {
                request.url.queryParameter("service") != "tidal" -> SourcePoolLeaseClient.Response(200, PoolFixtures.page())
                request.url.queryParameter("after") == null -> SourcePoolLeaseClient.Response(200, PoolFixtures.page(tidal(99), nextAfter = 99))
                else -> SourcePoolLeaseClient.Response(400, "{}")
            }
        }
        val updated = client.fetch()!!
        assertTrue(updated.tidal.isEmpty())
    }

    @Test
    fun successfulEmptyServiceClearsPreviousAccounts() = runTest {
        var first = true
        val client = client { request ->
            val page = if (first && request.url.queryParameter("service") == "tidal") {
                PoolFixtures.page(tidal(1))
            } else PoolFixtures.page()
            SourcePoolLeaseClient.Response(200, page)
        }
        assertEquals(1L, client.fetch()!!.tidal.single().poolId)
        first = false
        assertTrue(client.fetch()!!.tidal.isEmpty())
    }

    @Test
    fun rejectionAndRedirectNeverRetryWithAnotherCredentialOrDestination() = runTest {
        for (code in listOf(301, 307, 401, 403, 503)) {
            val requests = mutableListOf<Request>()
            val client = client { request ->
                requests += request
                SourcePoolLeaseClient.Response(code, "{}")
            }
            assertNull(client.fetch())
            assertEquals(3, requests.size)
            assertTrue(requests.all { it.url.host == "gateway.test" && it.header("Authorization") == "Bearer $readToken" })
        }
    }

    @Test
    fun missingCredentialOrInvalidGatewaySendsNothing() = runTest {
        for ((endpoint, token) in listOf(null to readToken, "http://gateway.test" to readToken, host to "")) {
            val client = client(gateway = endpoint, token = token) { throw AssertionError("unexpected network call") }
            assertNull(client.fetch())
            assertNull(client.report("tidal", 1, "expired", SourcePoolAccounts.Snapshot(tidal = listOf(account(1)))))
        }
    }

    @Test
    fun repeatedPaginationCursorStopsAndDropsPartialResults() = runTest {
        var tidalRequests = 0
        val client = client { request ->
            if (request.url.queryParameter("service") == "tidal") {
                tidalRequests++
                SourcePoolLeaseClient.Response(200, PoolFixtures.page(tidal(99), nextAfter = 1))
            } else SourcePoolLeaseClient.Response(200, PoolFixtures.page())
        }
        val updated = client.fetch()!!
        assertEquals(2, tidalRequests)
        assertTrue(updated.tidal.isEmpty())
    }

    @Test
    fun paginationStopsAfterTwentyPagesAndDropsPartialResults() = runTest {
        var tidalRequests = 0
        val client = client { request ->
            if (request.url.queryParameter("service") == "tidal") {
                tidalRequests++
                SourcePoolLeaseClient.Response(200, PoolFixtures.page(tidal(100L + tidalRequests), nextAfter = tidalRequests.toLong()))
            } else SourcePoolLeaseClient.Response(200, PoolFixtures.page())
        }
        val updated = client.fetch()!!
        assertEquals(20, tidalRequests)
        assertTrue(updated.tidal.isEmpty())
    }

    @Test
    fun reportPostsPoolIdAndMergesReplacementUsingItsNewId() = runTest {
        val requests = mutableListOf<Request>()
        val client = client { request ->
            requests += request
            SourcePoolLeaseClient.Response(200, PoolFixtures.replacement(tidal(99, PoolFixtures.encrypt("replacement", readToken))))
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
    fun rejectedReportDoesNotRetryWithSharedCredentials() = runTest {
        var calls = 0
        val client = client {
            calls++
            SourcePoolLeaseClient.Response(401, "{}")
        }
        val original = SourcePoolAccounts.Snapshot(tidal = listOf(account(7)))
        assertTrue(client.report("tidal", 7, "expired", original)!!.tidal.isEmpty())
        assertEquals(1, calls)
    }

    @Test
    fun replacementAlreadyInSnapshotIsUpdatedWithoutDuplicatingOrDroppingIt() = runTest {
        val client = client { SourcePoolLeaseClient.Response(200, PoolFixtures.replacement(tidal(8, "new-access"))) }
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
        val client = client { SourcePoolLeaseClient.Response(200, PoolFixtures.replacement(replacement)) }
        val old = SourcePoolAccounts.QobuzAccount("old", "old-app", "old-secret", true, poolId = 20)
        val updated = client.report("qobuz", 20, "unauthorized", SourcePoolAccounts.Snapshot(qobuz = listOf(old)))!!
        assertEquals(listOf(SourcePoolAccounts.QobuzAccount("new-qobuz", "app", "secret", true, poolId = 20)), updated.qobuz)
    }

    @Test
    fun deezerReplacementUpdatesItsArlAndIdMappingTogether() = runTest {
        val newArl = "b".repeat(192)
        val client = client {
            SourcePoolLeaseClient.Response(200, PoolFixtures.replacement(PoolFixtures.entry("deezer", 30,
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
            val client = client { SourcePoolLeaseClient.Response(status, "{\"ok\":true}") }
            val updated = client.report("tidal", 7, "expired", SourcePoolAccounts.Snapshot(tidal = listOf(account(7), account(8))))!!
            assertEquals(listOf(8L), updated.tidal.map { it.poolId })
        }
    }

    @Test
    fun malformedReportResponseAndNetworkFailureLeaveSnapshotUnchanged() = runTest {
        val previous = SourcePoolAccounts.Snapshot(tidal = listOf(account(7)))
        val malformed = client { SourcePoolLeaseClient.Response(200, "{") }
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
            SourcePoolLeaseClient.Response(200, PoolFixtures.replacement(tidal(7, "new")))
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
        val response = CompletableDeferred<SourcePoolLeaseClient.Response>()
        val client = client {
            requests++
            response.await()
        }
        val previous = SourcePoolAccounts.Snapshot(tidal = listOf(account(7)))
        val first = async { client.report("tidal", 7, "expired", previous) }
        runCurrent()
        assertNull(client.report("tidal", 7, "expired", previous))
        assertEquals(1, requests)
        response.complete(SourcePoolLeaseClient.Response(200, PoolFixtures.replacement(tidal(99))))
        assertEquals(99L, first.await()!!.tidal.single().poolId)
    }
}
