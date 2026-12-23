package com.lumen.audio.data.sourcepool

import com.lumen.audio.data.innertube.StreamRequestCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job

internal class SourcePoolAccountFeed(scope: CoroutineScope, private val now: () -> Long) {
    private class Result(@Volatile var snapshot: SourcePoolAccounts.Snapshot?, val expiresAt: Long) {
        val reportAncestors = mutableSetOf<SourcePoolAccounts.Snapshot>()
    }

    private val requests = StreamRequestCache<Long, Result>(scope, 1, { result, _ -> result.expiresAt }, now)
    private val empty = SourcePoolAccounts.Snapshot()
    private val activeLeases = mutableSetOf<Job>()
    private val mutableCounts = MutableStateFlow(empty.counts)
    val counts = mutableCounts.asStateFlow()
    private var generation = 0L
    private var previous = empty

    val snapshot: SourcePoolAccounts.Snapshot
        @Synchronized get() = currentSnapshot() ?: empty

    @Synchronized
    fun isCurrent(snapshot: SourcePoolAccounts.Snapshot): Boolean = snapshot === currentSnapshot()

    @Synchronized
    fun previousSnapshot(): SourcePoolAccounts.Snapshot =
        requests.peekForOfflineCopy(generation)?.snapshot ?: previous

    /** Reports preserve the lease deadline and cannot overwrite a newer refresh or token. */
    @Synchronized
    fun applyReport(
        expected: SourcePoolAccounts.Snapshot, service: String, id: Long, replacement: SourcePoolAccounts.Snapshot
    ): Boolean {
        val result = requests.peekForOfflineCopy(generation) ?: return false
        val current = result.snapshot ?: return false
        if (result.expiresAt <= now() || expected !== current && expected !in result.reportAncestors) return false
        if (!sameAccount(expected, current, service, id)) return false
        val updated = when (service) {
            "tidal" -> {
                val next = replacement.tidal
                SourcePoolAccounts.Snapshot(current.tidal.filter { it.poolId != id && it.poolId !in next.map { it.poolId } } + next,
                    current.qobuz, current.deezerArls, current.deezerPoolIds)
            }
            "qobuz" -> {
                val next = replacement.qobuz
                SourcePoolAccounts.Snapshot(current.tidal,
                    current.qobuz.filter { it.poolId != id && it.poolId !in next.map { it.poolId } } + next,
                    current.deezerArls, current.deezerPoolIds)
            }
            "deezer" -> {
                val next = replacement.deezerPoolIds
                val retained = current.deezerArls.filter { current.deezerPoolIds[it] != id && current.deezerPoolIds[it] !in next.values }
                val ids = current.deezerPoolIds.filterValues { it != id && it !in next.values } + next
                SourcePoolAccounts.Snapshot(current.tidal, current.qobuz, (retained + next.keys).distinct(), ids)
            }
            else -> return false
        }
        result.reportAncestors.add(current)
        result.snapshot = updated
        previous = updated
        mutableCounts.value = updated.counts
        return true
    }

    private fun sameAccount(
        expected: SourcePoolAccounts.Snapshot, current: SourcePoolAccounts.Snapshot, service: String, id: Long
    ): Boolean = when (service) {
        "tidal" -> expected.tidal.firstOrNull { it.poolId == id }?.let { account -> current.tidal.any { it === account } } == true
        "qobuz" -> expected.qobuz.firstOrNull { it.poolId == id }?.let { account -> current.qobuz.any { it === account } } == true
        "deezer" -> expected.deezerPoolIds.entries.firstOrNull { it.value == id }?.let { current.deezerPoolIds[it.key] == id } == true
        else -> false
    }

    suspend fun <T> withSnapshot(snapshot: SourcePoolAccounts.Snapshot, block: suspend (() -> Boolean) -> T?): T? {
        try {
            return coroutineScope {
                val operation = coroutineContext.job
                synchronized(this@SourcePoolAccountFeed) {
                    if (currentSnapshot() !== snapshot) return@coroutineScope null
                    activeLeases.add(operation)
                }
                try {
                    block { isCurrent(snapshot) }?.takeIf { isCurrent(snapshot) }
                } finally {
                    synchronized(this@SourcePoolAccountFeed) { activeLeases.remove(operation) }
                }
            }
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (isCurrent(snapshot)) throw cancelled
            return null
        }
    }

    fun invalidate() {
        val leases: List<Job>
        val previous = synchronized(this) {
            val previous = generation
            generation++
            leases = activeLeases.toList()
            activeLeases.clear()
            this.previous = empty
            mutableCounts.value = empty.counts
            previous
        }
        leases.forEach { it.cancel() }
        requests.invalidateMatching { it == previous }
    }

    suspend fun refresh(offline: () -> Boolean, force: Boolean = false, load: suspend () -> SourcePoolAccounts.Snapshot?): Boolean {
        if (offline()) return false
        val requested = synchronized(this) {
            val cached = requests.peekForOfflineCopy(generation)
            if (force && cached?.snapshot != null) {
                previous = cached.snapshot ?: previous
                requests.invalidateMatching { it == generation }
            }
            mutableCounts.value = currentSnapshot()?.counts ?: empty.counts
            generation
        }
        if (offline()) return false
        val result = requests.get(requested) {
            if (offline() || synchronized(this) { generation != requested }) return@get null
            val accounts = load()
            if (offline() || synchronized(this) { generation != requested }) return@get null
            Result(accounts, now() + if (accounts == null) RETRY_DELAY_MS else REFRESH_TTL_MS)
        }
        return synchronized(this) {
            if (generation != requested || offline()) return@synchronized false
            val current = currentSnapshot()
            if (current != null) previous = current
            mutableCounts.value = current?.counts ?: empty.counts
            current != null && current === result?.snapshot
        }
    }

    private fun currentSnapshot(): SourcePoolAccounts.Snapshot? =
        requests.peekForOfflineCopy(generation)?.takeIf { it.expiresAt > now() }?.snapshot

    companion object {
        const val REFRESH_TTL_MS = 30 * 60_000L
        const val RETRY_DELAY_MS = 60_000L
    }
}
