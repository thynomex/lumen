package com.lumen.audio.viewmodel

import com.lumen.audio.data.spotify.SpotifyTrack
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

internal suspend fun resolveSpotifyBatch(
    tracks: List<SpotifyTrack>,
    resolve: suspend (SpotifyTrack) -> SongItem
): List<SongItem> = coroutineScope {
    tracks.map { track ->
        async {
            try { resolve(track) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }
    }.awaitAll().filterNotNull()
}

/** Start the selected occurrence immediately. Resolve the following recordings in playlist order. */
internal suspend fun playSpotifySelection(
    track: SpotifyTrack,
    selected: SongItem,
    tracks: List<SpotifyTrack>,
    selectedIndex: Int,
    cached: (SpotifyTrack) -> SongItem?,
    resolve: suspend (SpotifyTrack) -> SongItem,
    queueRevision: () -> Long,
    isCurrent: () -> Boolean,
    onResolved: (List<SongItem>, Int) -> Unit,
    onAppend: ((Long, List<SongItem>) -> Unit)?
) {
    val index = selectedIndex.takeIf { tracks.getOrNull(it)?.id == track.id }
        ?: tracks.indexOfFirst { it.id == track.id }
    val previous = if (index < 0) emptyList() else tracks.take(index).mapNotNull(cached)
    val following = if (index < 0) emptyList() else tracks.drop(index + 1)
    val ready = if (onAppend == null) following.mapNotNull(cached)
        else following.asSequence().map(cached).takeWhile { it != null }.filterNotNull().toList()
    onResolved(previous + selected + ready, previous.size)
    if (onAppend == null) return
    val revision = queueRevision()
    for (batch in following.take(30).drop(ready.size).chunked(6)) {
        if (!isCurrent() || queueRevision() != revision) break
        val songs = resolveSpotifyBatch(batch) { cached(it) ?: resolve(it) }
        if (!isCurrent() || queueRevision() != revision) break
        if (songs.isNotEmpty()) onAppend(revision, songs)
    }
    if (isCurrent() && queueRevision() == revision) {
        val remaining = following.drop(maxOf(30, ready.size)).mapNotNull(cached)
        if (remaining.isNotEmpty()) onAppend(revision, remaining)
    }
}
