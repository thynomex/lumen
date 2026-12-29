package com.codetrio.spatialflow.data.sourcepool

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SourcePoolAccountFeedTest {
    private val online = { false }
    private fun snapshot(label: String) = SourcePoolAccounts.Snapshot(deezerArls = listOf(label))

    @Test
    fun tokenChangeRevokesFreshAccountsAndResetsFailureCooldown() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val old = snapshot("old")
        val replacement = snapshot("replacement")
        assertTrue(feed.refresh(online) { old })
        assertTrue(feed.refresh(online) { error("Duplicate refresh") })
        assertEquals(Triple(0, 0, 1), feed.counts.value)

        feed.invalidate()
        assertFalse(feed.isCurrent(old))
        assertTrue(feed.snapshot.deezerArls.isEmpty())
        assertEquals(Triple(0, 0, 0), feed.counts.value)
        assertFalse(feed.refresh(online) { null })
        assertFalse(feed.refresh(online) { error("Retry during cooldown") })

        feed.invalidate()
        assertTrue(feed.refresh(online) { replacement })
        assertSame(replacement, feed.snapshot)
    }

    @Test
    fun lateResponseForReplacedTokenCannotPublishAccounts() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val oldResponse = CompletableDeferred<SourcePoolAccounts.Snapshot>()
        val oldRefresh = async { feed.refresh(online) { withContext(NonCancellable) { oldResponse.await() } } }
        runCurrent()
        feed.invalidate()
        val fresh = snapshot("fresh")
        assertTrue(feed.refresh(online) { fresh })
        oldResponse.complete(snapshot("obsolete"))
        assertFalse(oldRefresh.await())
        assertSame(fresh, feed.snapshot)
        assertTrue(feed.isCurrent(fresh))
    }

    @Test
    fun revokingAnActiveLeaseCancelsTheRequestAndAllowsFallback() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val old = snapshot("old")
        assertTrue(feed.refresh(online) { old })
        val started = CompletableDeferred<Unit>()
        var requestCancelled = false
        val resolver = async {
            feed.withSnapshot<String>(old) { isCurrent ->
                assertTrue(isCurrent())
                started.complete(Unit)
                try { awaitCancellation() } finally { requestCancelled = true }
            } ?: "fallback"
        }
        started.await()
        feed.invalidate()
        assertEquals("fallback", resolver.await())
        assertTrue(requestCancelled)
        assertNull(feed.withSnapshot<String>(old) { error("Revoked lease was used again") })
    }

    @Test
    fun providerIgnoringCancellationCannotUseItsLeaseForAFollowup() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val old = snapshot("old")
        assertTrue(feed.refresh(online) { old })
        val firstResponse = CompletableDeferred<Unit>()
        var followups = 0
        val result = async {
            feed.withSnapshot(old) { isCurrent ->
                withContext(NonCancellable) { firstResponse.await() }
                if (isCurrent()) followups++
                "obsolete"
            }
        }
        runCurrent()
        feed.invalidate()
        firstResponse.complete(Unit)
        assertNull(result.await())
        assertEquals(0, followups)
    }

    @Test
    fun expiryDropsCredentialsAndFailureDelaysNextAttempt() = runTest {
        var clock = 100L
        val feed = SourcePoolAccountFeed(backgroundScope) { clock }
        val expired = snapshot("expired")
        assertTrue(feed.refresh(online) { expired })
        clock += SourcePoolAccountFeed.REFRESH_TTL_MS
        assertFalse(feed.isCurrent(expired))
        assertFalse(feed.refresh(online) { null })
        assertEquals(Triple(0, 0, 0), feed.counts.value)
        clock += SourcePoolAccountFeed.RETRY_DELAY_MS - 1
        assertFalse(feed.refresh(online) { error("Premature retry") })
        clock++
        assertTrue(feed.refresh(online) { snapshot("retried") })
    }

    @Test
    fun concurrentRefreshesShareTheCallUntilTheirLastConsumerLeaves() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        var requests = 0
        var cancellations = 0
        val refresh: suspend () -> Boolean = {
            feed.refresh(online) {
                requests++
                try { awaitCancellation() } finally { cancellations++ }
            }
        }
        val first = async { refresh() }
        val second = async { refresh() }
        runCurrent()
        assertEquals(1, requests)
        first.cancelAndJoin()
        assertEquals(0, cancellations)
        second.cancelAndJoin()
        runCurrent()
        assertEquals(1, cancellations)
        assertTrue(feed.refresh(online) { snapshot("retry") })
    }

    @Test
    fun offlineGuardPreventsBothStartingAndPublishing() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        var offline = true
        assertFalse(feed.refresh({ offline }) { error("Offline request") })
        offline = false
        val response = CompletableDeferred<SourcePoolAccounts.Snapshot>()
        val pending = async { feed.refresh({ offline }) { response.await() } }
        runCurrent()
        offline = true
        response.complete(snapshot("in flight"))
        assertFalse(pending.await())
        assertTrue(feed.snapshot.deezerArls.isEmpty())
        offline = false
        assertTrue(feed.refresh({ offline }) { snapshot("online again") })
    }

    @Test
    fun forcedRefreshReplacesFreshCredentialsAndUpdatesCounts() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val old = snapshot("old")
        val replacement = SourcePoolAccounts.Snapshot(
            tidal = listOf(SourcePoolAccounts.TidalAccount("new", null, "US", true, poolId = 7))
        )
        assertTrue(feed.refresh(online) { old })
        assertTrue(feed.refresh(online, force = true) { replacement })
        assertSame(replacement, feed.snapshot)
        assertFalse(feed.isCurrent(old))
        assertEquals(Triple(1, 0, 0), feed.counts.value)
    }

    @Test
    fun forcedRefreshHonorsTheFailureRetryDelay() = runTest {
        var clock = 10L
        val feed = SourcePoolAccountFeed(backgroundScope) { clock }
        assertTrue(feed.refresh(online) { snapshot("old") })
        assertFalse(feed.refresh(online, force = true) { null })
        assertFalse(feed.refresh(online, force = true) { error("Forced retry during cooldown") })
        clock += SourcePoolAccountFeed.RETRY_DELAY_MS
        assertTrue(feed.refresh(online, force = true) { snapshot("new") })
    }

    @Test
    fun reportResponseCannotReviveAnExpiredLease() = runTest {
        var clock = 10L
        val feed = SourcePoolAccountFeed(backgroundScope) { clock }
        val account = SourcePoolAccounts.TidalAccount("old", null, "US", true, poolId = 7)
        val old = SourcePoolAccounts.Snapshot(tidal = listOf(account))
        assertTrue(feed.refresh(online) { old })
        clock += SourcePoolAccountFeed.REFRESH_TTL_MS
        assertFalse(feed.applyReport(old, "tidal", 7, SourcePoolAccounts.Snapshot(tidal = listOf(account.copy(token = "new")))))
        assertTrue(feed.snapshot.tidal.isEmpty())
    }

    @Test
    fun concurrentReportsForDifferentAccountsPreserveBothReplacements() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val first = SourcePoolAccounts.TidalAccount("first", null, "US", true, poolId = 7)
        val second = SourcePoolAccounts.TidalAccount("second", null, "US", true, poolId = 8)
        val firstReplacement = first.copy(token = "new-first", poolId = 99)
        val secondReplacement = second.copy(token = "new-second", poolId = 100)
        val old = SourcePoolAccounts.Snapshot(tidal = listOf(first, second))
        val firstResponse = SourcePoolAccounts.Snapshot(tidal = listOf(firstReplacement))
        val secondResponse = SourcePoolAccounts.Snapshot(tidal = listOf(secondReplacement))
        assertTrue(feed.refresh(online) { old })
        assertTrue(feed.applyReport(old, "tidal", 7, firstResponse))
        assertTrue(feed.applyReport(old, "tidal", 8, secondResponse))
        assertEquals(setOf(firstReplacement, secondReplacement), feed.snapshot.tidal.toSet())
        assertEquals(Triple(2, 0, 0), feed.counts.value)
    }

    @Test
    fun deezerReplacementCanRestoreAnExistingPairRemovedByAConcurrentReport() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val first = "a".repeat(192)
        val second = "b".repeat(192)
        val old = SourcePoolAccounts.Snapshot(
            deezerArls = listOf(first, second), deezerPoolIds = mapOf(first to 7L, second to 8L)
        )
        assertTrue(feed.refresh(online) { old })
        assertTrue(feed.applyReport(old, "deezer", 8, SourcePoolAccounts.Snapshot()))
        assertEquals(listOf(first), feed.snapshot.deezerArls)
        val replacement = SourcePoolAccounts.Snapshot(deezerArls = listOf(second), deezerPoolIds = mapOf(second to 8L))
        assertTrue(feed.applyReport(old, "deezer", 7, replacement))
        assertEquals(listOf(second), feed.snapshot.deezerArls)
        assertEquals(mapOf(second to 8L), feed.snapshot.deezerPoolIds)
    }

    @Test
    fun staleReportForAnAlreadyReplacedAccountCannotRestoreOrReplaceItAgain() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val original = SourcePoolAccounts.TidalAccount("original", null, "US", true, poolId = 7)
        val old = SourcePoolAccounts.Snapshot(tidal = listOf(original))
        val firstResponse = SourcePoolAccounts.Snapshot(tidal = listOf(original.copy(token = "current")))
        val staleResponse = SourcePoolAccounts.Snapshot(tidal = listOf(original.copy(token = "stale", poolId = 99)))
        assertTrue(feed.refresh(online) { old })
        assertTrue(feed.applyReport(old, "tidal", 7, firstResponse))
        assertFalse(feed.applyReport(old, "tidal", 7, staleResponse))
        assertEquals("current", feed.snapshot.tidal.single().token)
    }

    @Test
    fun refreshedSnapshotAndTokenReplacementRejectOldReportAncestry() = runTest {
        val feed = SourcePoolAccountFeed(backgroundScope) { 10L }
        val account = SourcePoolAccounts.TidalAccount("access", null, "US", true, poolId = 7)
        val old = SourcePoolAccounts.Snapshot(tidal = listOf(account))
        val firstResponse = SourcePoolAccounts.Snapshot(tidal = listOf(account.copy(token = "new")))
        val refreshed = SourcePoolAccounts.Snapshot(tidal = listOf(account))
        assertTrue(feed.refresh(online) { old })
        assertTrue(feed.refresh(online, force = true) { refreshed })
        assertFalse(feed.applyReport(old, "tidal", 7, firstResponse))
        assertSame(refreshed, feed.snapshot)
        feed.invalidate()
        val newTokenSnapshot = SourcePoolAccounts.Snapshot(tidal = listOf(account))
        assertTrue(feed.refresh(online) { newTokenSnapshot })
        assertFalse(feed.applyReport(refreshed, "tidal", 7, firstResponse))
        assertSame(newTokenSnapshot, feed.snapshot)
    }
}
