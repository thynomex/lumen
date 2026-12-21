package com.lumen.audio.viewmodel

import com.lumen.audio.model.SongItem
import com.lumen.audio.model.ArtistCredit
import java.util.Random

internal fun shouldFetchAutoplayRadio(
    songsRemaining: Int,
    hasContinuation: Boolean,
    autoplayEnabled: Boolean
): Boolean {
    if (!autoplayEnabled || songsRemaining < 1) return false
    return songsRemaining <= if (hasContinuation) 5 else 3
}

internal fun nextQueueIndex(
    size: Int,
    currentIndex: Int,
    repeatMode: Int,
    shuffle: Boolean,
    random: Random,
    pendingIndex: Int? = null,
    preparedIndex: Int? = null,
    manual: Boolean = false,
    songs: List<SongItem>? = null,
    playedIds: Set<String> = emptySet()
): Int {
    if (size == 0) return -1
    val fromIndex = pendingIndex ?: currentIndex
    val repeatOne = repeatMode == PlayerSharedViewModel.REPEAT_ONE
    if (repeatOne && !manual) return fromIndex.coerceAtLeast(0)
    if (shuffle && size > 1) {
        if (songs != null) {
            val fromId = songs.getOrNull(fromIndex)?.storageId
            val candidates = songs.indices.filter { songs[it].storageId != fromId && songs[it].storageId !in playedIds }
            val pool = when {
                candidates.isNotEmpty() -> candidates
                repeatMode == PlayerSharedViewModel.REPEAT_ALL ->
                    songs.indices.filter { songs[it].storageId != fromId }.ifEmpty { songs.indices.filter { it != fromIndex } }
                else -> return -1
            }
            if (pendingIndex == null && preparedIndex != null && preparedIndex in pool) return preparedIndex
            return pool[random.nextInt(pool.size)]
        }
        if (pendingIndex == null && preparedIndex != null && preparedIndex in 0 until size && preparedIndex != fromIndex) {
            return preparedIndex
        }
        var next = fromIndex
        while (next == fromIndex) next = random.nextInt(size)
        return next
    }
    return when {
        fromIndex + 1 < size -> fromIndex + 1
        repeatMode == PlayerSharedViewModel.REPEAT_ALL || repeatOne -> 0
        else -> -1
    }
}

internal fun List<SongItem>.throughCurrent(index: Int): List<SongItem> =
    if (index in indices) take(index + 1) else emptyList()

internal fun List<SongItem>.withoutUpcomingAutoplay(
    currentIndex: Int,
    autoplayEntries: Set<SongItem>
): List<SongItem> = filterIndexed { index, song -> index <= currentIndex || song !in autoplayEntries }

internal fun previousQueueIndex(
    size: Int,
    currentIndex: Int,
    pendingIndex: Int?,
    positionMs: Int,
    repeatMode: Int,
    shuffle: Boolean,
    random: Random
): Int? {
    if (size == 0 || (pendingIndex == null && positionMs > 3_000)) return null
    val fromIndex = pendingIndex ?: currentIndex
    return when {
        shuffle && size > 1 -> nextQueueIndex(size, fromIndex, PlayerSharedViewModel.REPEAT_OFF, true, random)
        fromIndex > 0 -> fromIndex - 1
        repeatMode == PlayerSharedViewModel.REPEAT_ALL -> size - 1
        else -> pendingIndex
    }
}

internal fun List<SongItem>.indexOfQueueEntry(songId: Long?, preferredIndex: Int?): Int {
    if (songId == null) return -1
    if (preferredIndex != null && getOrNull(preferredIndex)?.id == songId) return preferredIndex
    return indexOfFirst { it.id == songId }
}

internal fun List<SongItem>.indexOfTrack(song: SongItem, preferredIndex: Int): Int =
    if (getOrNull(preferredIndex)?.sameTrackAs(song) == true) preferredIndex else indexOfFirst(song::sameTrackAs)

/** A replacement queue may contain older copies, including multiple occurrences of one track. */
internal fun List<SongItem>.retainQueueCredits(previous: List<SongItem>, current: SongItem?): List<SongItem> {
    if (none { ArtistCredit.known(it.artist) == null }) return this
    val sources = mutableMapOf<String, SongItem>()
    fun remember(song: SongItem) {
        if (ArtistCredit.known(song.artist) != null) sources.putIfAbsent(song.storageId, song)
    }
    current?.let(::remember)
    previous.forEach(::remember)
    forEach(::remember)
    return updateEntries { song ->
        if (ArtistCredit.known(song.artist) != null) song else {
            val source = sources[song.storageId]?.takeIf(song::sameTrackAs)
            song.withRecoveredMetadata(source?.artist, source?.artistId)
        }
    }
}

internal fun List<SongItem>.mergeTrackMetadata(song: SongItem, artist: String?, title: String? = null) =
    updateEntries { if (it.sameTrackAs(song)) it.withRecoveredMetadata(artist, song.artistId, title) else it }

private inline fun List<SongItem>.updateEntries(update: (SongItem) -> SongItem): List<SongItem> {
    var updated: MutableList<SongItem>? = null
    forEachIndexed { index, entry ->
        val merged = update(entry)
        if (merged !== entry) {
            val list = updated ?: toMutableList().also { updated = it }
            list[index] = merged
        }
    }
    return updated ?: this
}

internal fun PlaybackRestoreSnapshot.withQueueCredit(): PlaybackRestoreSnapshot {
    val position = queue.indexOfTrack(song, index)
    val queued = queue.getOrNull(position)?.takeIf { ArtistCredit.known(it.artist) != null }
        ?: queue.firstOrNull { song.sameTrackAs(it) && ArtistCredit.known(it.artist) != null }
    val selected = song.withRecoveredMetadata(queued?.artist, queued?.artistId)
    if (position < 0) return copy(song = selected, queue = listOf(selected), index = 0)
    val restored = queue.mapIndexed { i, entry ->
        when {
            i == position -> selected
            entry.sameTrackAs(selected) -> entry.withRecoveredMetadata(selected.artist, selected.artistId)
            else -> entry.withRecoveredMetadata(null)
        }
    }
    return copy(song = selected, queue = restored.retainQueueCredits(emptyList(), selected), index = position)
}
