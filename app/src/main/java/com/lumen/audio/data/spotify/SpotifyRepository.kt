package com.lumen.audio.data.spotify

import com.google.gson.Gson
import com.google.gson.JsonElement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class SpotifyRepository(
    private val source: SpotifyDataSource,
    private val cache: SpotifyDiskCache,
    private val accountIdentity: () -> String?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
) : SpotifyRepositorySource {
    private val gson = com.lumen.audio.util.SharedJson.gson
    private data class RefreshResult(val entry: SpotifyCacheEntry, val decodedValue: Any?)
    private val inFlight = ConcurrentHashMap<String, Deferred<Result<RefreshResult>>>()
    private val writeMutex = Mutex()
    private val decoded = ConcurrentHashMap<String, Pair<SpotifyCacheEntry, Any>>()

    override fun observeHome(forceRefresh: Boolean): Flow<SpotifyResource<List<SpotifyHomeSection>>> = observe(
        "home", SpotifyDiskCache.HOME_TTL_MS, forceRefresh, SpotifyJson::home, source::home,
    )

    override fun observePlaylists(forceRefresh: Boolean): Flow<SpotifyResource<List<SpotifyPlaylist>>> = observe(
        "playlists", SpotifyDiskCache.PLAYLISTS_TTL_MS, forceRefresh, { SpotifyJson.playlists(it).items }, source::playlists,
    )

    override fun observeLikedTracks(forceRefresh: Boolean): Flow<SpotifyResource<List<SpotifyTrack>>> = observe(
        "liked", SpotifyDiskCache.LIKED_TTL_MS, forceRefresh, { SpotifyJson.tracks(it).items }, source::likedTracks,
    )

    override suspend fun getProfile(): SpotifyProfile = guarded { source.profile() }
    override suspend fun getPlaylist(playlistId: String): SpotifyPlaylist = guarded { source.playlist(playlistId) }
    override suspend fun getPlaylistTracks(playlistId: String): List<SpotifyTrack> = guarded { source.playlistTracks(playlistId) }

    override suspend fun clearCache() {
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        writeMutex.withLock { decoded.clear(); cache.clear() }
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        val account = accountIdentity() ?: throw SpotifyException("Sign in to Spotify first.", 401)
        val result = block()
        ensureAccount(account)
        result
    }

    private fun <T : Any> observe(
        kind: String,
        ttlMs: Long,
        force: Boolean,
        parse: (JsonElement) -> T,
        fetch: suspend (String?) -> SpotifyApiResult<T>,
    ): Flow<SpotifyResource<T>> = flow {
        val account = accountIdentity()
        if (account == null) {
            emit(SpotifyResource(error = "Sign in to Spotify first."))
            return@flow
        }
        val key = "$account:$kind"
        ensureAccount(account)
        var entry = cache.peek(key)
        var cachedValue = entry?.let { decode(key, it, parse) }
        if (entry != null) emit(SpotifyResource(cachedValue, force || !entry.isFresh(clock(), ttlMs)))
        else {
            emit(SpotifyResource(isLoading = true))
            entry = cache.read(key)
            ensureAccount(account)
            cachedValue = entry?.let { decode(key, it, parse) }
            if (entry != null) emit(SpotifyResource(cachedValue, force || !entry.isFresh(clock(), ttlMs)))
        }
        if (!force && entry?.isFresh(clock(), ttlMs) == true) return@flow
        try {
            val stale = entry
            val deferred = singleFlight(key) {
                val response = fetch(stale?.etag)
                val freshValue = if (response.notModified) cachedValue else response.value
                val payload = if (response.notModified) stale?.payload
                    ?: throw SpotifyException("Spotify returned an empty cache validation.") else response.value?.let(gson::toJsonTree)
                    ?: throw SpotifyException("Spotify returned no library data.")
                val saved = writeMutex.withLock {
                    ensureAccount(account)
                    cache.write(key, payload, response.etag ?: if (response.notModified) stale?.etag else null)
                }
                if (freshValue != null) {
                    if (decoded.size >= 32) decoded.keys.firstOrNull()?.let(decoded::remove)
                    decoded[key] = saved to freshValue
                }
                RefreshResult(saved, freshValue)
            }
            val refreshed = deferred.await().getOrThrow()
            ensureAccount(account)
            @Suppress("UNCHECKED_CAST")
            val emitted = (refreshed.decodedValue as? T) ?: decode(key, refreshed.entry, parse)
            emit(SpotifyResource(emitted))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ensureAccount(account)
            emit(SpotifyResource(cachedValue, error = spotifyError(error)))
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> decode(key: String, entry: SpotifyCacheEntry, parse: (JsonElement) -> T): T {
        decoded[key]?.takeIf { it.first === entry }?.let { return it.second as T }
        val value = parse(entry.payload)
        if (decoded.size >= 32) decoded.keys.firstOrNull()?.let(decoded::remove)
        decoded[key] = entry to value
        return value
    }

    private fun singleFlight(key: String, block: suspend () -> RefreshResult): Deferred<Result<RefreshResult>> {
        while (true) {
            inFlight[key]?.let { return it }
            val candidate = scope.async(start = CoroutineStart.LAZY) { spotifyResult(block) }
            val existing = inFlight.putIfAbsent(key, candidate)
            if (existing == null) {
                candidate.invokeOnCompletion { inFlight.remove(key, candidate) }
                candidate.start()
                return candidate
            }
            candidate.cancel()
            return existing
        }
    }

    private fun ensureAccount(expected: String) {
        if (accountIdentity() != expected) throw CancellationException("Spotify session changed")
    }
}
