package com.codetrio.spatialflow.data.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A bounded cache whose consumers share one load and cancel it when nobody needs it. */
internal class StreamRequestCache<K, V : Any>(
    private val scope: CoroutineScope,
    private val maxEntries: Int,
    private val expiresAt: (V, Long) -> Long,
    private val now: () -> Long = System::currentTimeMillis
) {
    private data class Cached<V>(val value: V, val expiresAt: Long)
    private class Loading<V>(val task: Deferred<V?>, var consumers: Int = 0) {
        @Volatile var invalidated = false
    }

    private val lock = Any()
    private val values = LinkedHashMap<K, Cached<V>>(16, 0.75f, true)
    private val loads = mutableMapOf<K, Loading<V>>()

    init {
        require(maxEntries > 0)
    }

    /** Cached metadata can identify on-disk bytes even after a signed network URL expires. */
    fun peekForOfflineCopy(key: K): V? = synchronized(lock) { values[key]?.value }

    suspend fun get(key: K, load: suspend () -> V?): V? {
        while (true) {
            currentCoroutineContext().ensureActive()
            val loading = synchronized(lock) {
                val cached = values[key]
                if (cached != null) {
                    if (cached.expiresAt > now()) return cached.value
                    values.remove(key)
                }
                val existing = loads[key]
                val selected = existing ?: run {
                    lateinit var created: Loading<V>
                    val task = scope.async(start = CoroutineStart.LAZY) {
                        val value = load()
                        currentCoroutineContext().ensureActive()
                        if (value != null) {
                            synchronized(lock) {
                                // Invalidated or abandoned work must never refill the cache.
                                if (loads[key] === created) {
                                    val timestamp = now()
                                    val expiry = expiresAt(value, timestamp)
                                    if (expiry > timestamp) {
                                        values[key] = Cached(value, expiry)
                                        while (values.size > maxEntries) {
                                            values.remove(values.keys.first())
                                        }
                                    }
                                }
                            }
                        }
                        value
                    }
                    created = Loading(task)
                    loads[key] = created
                    created
                }
                selected.consumers++
                selected
            }
            loading.task.start()
            try {
                val value = loading.task.await()
                // A completed Deferred cannot be cancelled. Invalidation can still
                // race between its completion and this consumer's continuation.
                if (!loading.invalidated) return value
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (!loading.invalidated) throw cancelled
                // A settings change or playback refresh invalidated shared work.
                // Rejoin a new generation instead of leaving playback stuck.
            } finally {
                val abandoned = synchronized(lock) {
                    loading.consumers--
                    if (loading.consumers == 0 && loads[key] === loading) {
                        loads.remove(key)
                        !loading.task.isCompleted
                    } else false
                }
                if (abandoned) loading.task.cancel()
            }
        }
    }

    fun invalidateMatching(matches: (K) -> Boolean) {
        val cancelled = synchronized(lock) {
            values.keys.removeAll(matches)
            val selected = loads.filterKeys(matches)
            selected.forEach { (key, loading) ->
                loading.invalidated = true
                loads.remove(key)
            }
            selected.values.map { it.task }
        }
        cancelled.forEach { it.cancel() }
    }

    fun clear() = invalidateMatching { true }
}
