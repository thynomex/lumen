package com.lumen.audio.data.lastfm

import com.lumen.audio.data.db.PendingScrobbleDao
import com.lumen.audio.data.db.PendingScrobbleEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap

data class LastFmSettings(
    val scrobblingEnabled: Boolean = true,
    val nowPlayingEnabled: Boolean = true,
    val syncLovedTracks: Boolean = true,
    val wifiOnly: Boolean = false,
    val thresholdPercent: Int = 50
)

/** Playback lifecycle callbacks used by the service-owned listening session. */
interface PlaybackScrobbleReporter {
    fun onTrackStarted(trackKey: String, title: String, artist: String, album: String, durationMs: Long)
    fun onPlaybackTick(trackKey: String, playedDeltaMs: Long, totalDurationMs: Long)
    fun onTrackStopped()
}

class LastFmAccess(val credentials: LastFmApiCredentials, val session: LastFmSession)

class LastFmScrobbleEngine(
    private val dao: PendingScrobbleDao,
    private val gateway: LastFmGateway,
    private val access: () -> LastFmAccess?,
    private val settings: StateFlow<LastFmSettings>,
    private val network: StateFlow<LastFmNetworkState>,
    private val scope: CoroutineScope,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val onError: (String) -> Unit = {}
) : PlaybackScrobbleReporter {
    private data class Playback(val key: String, val row: PendingScrobbleEntity, val generation: Long,
        var lastTickMs: Long, var playedMs: Long = 0, var enqueued: Boolean = false)

    private val playbackLock = Any()
    private var playback: Playback? = null
    private val generation = AtomicLong()
    private val loveSequence = AtomicLong()
    private val latestLovedChange = ConcurrentHashMap<Pair<String, String>, Long>()
    private val dbMutex = Mutex()
    private val networkMutex = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private var nowPlayingJob: Job? = null
    private var retryJob: Job? = null
    @Volatile private var authenticationBlocked = false

    init {
        scope.launch {
            for (request in requests) {
                try { flushPendingScrobbles() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { onError("The scrobble queue is temporarily unavailable.") }
            }
        }
        scope.launch {
            combine(network, settings) { connection, options -> connection.permits(options.wifiOnly) && options.scrobblingEnabled }
                .collect { allowed ->
                    if (allowed) requestFlush() else { retryJob?.cancel(); retryJob = null }
                }
        }
    }

    override fun onTrackStarted(trackKey: String, title: String, artist: String, album: String, durationMs: Long) {
        val current = Playback(trackKey, PendingScrobbleEntity(artist = artist.trim(), track = title.trim(), album = album.trim(),
            durationSec = durationMs.coerceAtLeast(0) / 1000, timestampSec = wallClockMs().coerceAtLeast(0) / 1000), generation.get(), elapsedMs())
        synchronized(playbackLock) { playback = current }
        nowPlayingJob?.cancel()
        if (title.isBlank() || artist.isBlank()) return
        nowPlayingJob = scope.launch {
            delay(750)
            networkMutex.withLock {
                if (current.generation != generation.get() || !settings.value.scrobblingEnabled || !settings.value.nowPlayingEnabled || !allowed()) return@withLock
                val account = access() ?: return@withLock
                try { gateway.updateNowPlaying(account.credentials, account.session, current.row) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { onError("Now Playing could not be updated.") }
            }
        }
    }

    override fun onPlaybackTick(trackKey: String, playedDeltaMs: Long, totalDurationMs: Long) {
        val qualified = synchronized(playbackLock) {
            val current = playback ?: return
            if (current.key != trackKey) return
            val now = elapsedMs()
            val elapsed = (now - current.lastTickMs).coerceAtLeast(0)
            current.lastTickMs = now
            if (!settings.value.scrobblingEnabled || access() == null || current.enqueued) return
            val credit = playedDeltaMs.coerceAtLeast(0).coerceAtMost(elapsed)
            current.playedMs += credit.coerceAtMost(Long.MAX_VALUE - current.playedMs)
            val duration = totalDurationMs.takeIf { it > 0 } ?: current.row.durationSec * 1000
            if (duration < 30_000 || current.row.artist.isBlank() || current.row.track.isBlank() ||
                current.playedMs < thresholdMs(duration, settings.value.thresholdPercent)) return
            current.enqueued = true
            current.copy(row = current.row.copy(durationSec = duration / 1000))
        }
        scope.launch {
            dbMutex.withLock {
                if (qualified.generation != generation.get() || access() == null) return@withLock
                try {
                    dao.insert(qualified.row)
                    requestFlush()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    synchronized(playbackLock) {
                        playback?.takeIf { it.key == qualified.key && it.generation == qualified.generation }?.enqueued = false
                    }
                    onError("This scrobble could not be saved. It will retry on the next playback tick.")
                }
            }
        }
    }

    override fun onTrackStopped() {
        synchronized(playbackLock) { playback = null }
        nowPlayingJob?.cancel()
    }

    fun onTrackLovedChanged(title: String, artist: String, loved: Boolean) {
        if (!settings.value.syncLovedTracks || title.isBlank() || artist.isBlank()) return
        val expected = generation.get()
        val key = artist to title
        val sequence = loveSequence.incrementAndGet()
        latestLovedChange[key] = sequence
        scope.launch {
            try {
                networkMutex.withLock {
                    if (expected != generation.get() || !settings.value.syncLovedTracks || latestLovedChange[key] != sequence) return@withLock
                    if (!allowed()) { onError("Connect to an allowed network to sync this loved track."); return@withLock }
                    val account = access() ?: return@withLock
                    try { gateway.setLoved(account.credentials, account.session, title, artist, loved) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { onError("The loved-track change could not be synced. Please retry when connected.") }
                }
            } finally { latestLovedChange.remove(key, sequence) }
        }
    }

    fun requestFlush() { requests.trySend(Unit) }

    suspend fun resetAccount(clearQueue: Boolean = true, action: suspend () -> Unit) {
        generation.incrementAndGet()
        latestLovedChange.clear()
        onTrackStopped()
        nowPlayingJob?.cancelAndJoin()
        retryJob?.cancel()
        networkMutex.withLock {
            dbMutex.withLock {
                if (clearQueue) dao.clear()
                action()
                authenticationBlocked = false
            }
        }
        requestFlush()
    }

    suspend fun flushPendingScrobbles() = networkMutex.withLock {
        if (!allowed() || !settings.value.scrobblingEnabled || authenticationBlocked) return@withLock
        val account = access() ?: return@withLock
        val expectedGeneration = generation.get()
        dbMutex.withLock { dao.pruneOldFailed() }
        while (allowed() && settings.value.scrobblingEnabled && expectedGeneration == generation.get()) {
            val batch = dbMutex.withLock { dao.getBatch(50) }
            if (batch.isEmpty()) return@withLock
            val now = wallClockMs()
            val nextAttempt = batch.maxOf { if (it.attemptCount == 0) 0 else it.lastAttemptMs.coerceAtMost(now) + retryDelayMs(it.attemptCount) }
            if (nextAttempt > now) { scheduleRetry(nextAttempt - now); return@withLock }
            try {
                val result = gateway.scrobble(account.credentials, account.session, batch)
                val ids = batch.map { it.id }.toSet()
                val completed = (result.acceptedIds + result.rejectedIds).filter { it in ids }.distinct()
                if (completed.isNotEmpty()) dbMutex.withLock { dao.deleteByIds(completed) }
                if (result.rejectedIds.isNotEmpty()) onError("Last.fm rejected one or more scrobbles as invalid or too old.")
                val retry = ids - completed.toSet()
                if (retry.isNotEmpty()) {
                    dbMutex.withLock {
                        dao.incrementAttempt(retry.toList(), now, "Last.fm did not accept this scrobble yet.")
                        dao.pruneOldFailed()
                    }
                    scheduleRetry(retryDelayMs(batch.maxOf { it.attemptCount } + 1))
                    return@withLock
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (exception: Exception) {
                val transient = exception !is LastFmApiException || exception.isTransient
                if (transient) {
                    dbMutex.withLock {
                        dao.incrementAttempt(batch.map { it.id }, now, "Last.fm is temporarily unavailable.")
                        dao.pruneOldFailed()
                    }
                    scheduleRetry(retryDelayMs(batch.maxOf { it.attemptCount } + 1))
                } else authenticationBlocked = true
                onError(if (transient) "Scrobbles are queued for retry." else "Check your Last.fm credentials and sign in again. Scrobbles remain queued.")
                return@withLock
            }
        }
    }

    private fun allowed(): Boolean = network.value.permits(settings.value.wifiOnly)

    private fun scheduleRetry(delayMs: Long) {
        retryJob?.cancel()
        retryJob = scope.launch { delay(delayMs); requestFlush() }
    }

    companion object {
        fun thresholdMs(durationMs: Long, thresholdPercent: Int = 50): Long =
            (durationMs.coerceAtLeast(0).toDouble() * thresholdPercent.coerceIn(30, 100) / 100).toLong().coerceAtMost(240_000)
        fun retryDelayMs(attemptCount: Int): Long = (2_000L shl (attemptCount - 1).coerceIn(0, 10)).coerceAtMost(900_000)
    }
}
