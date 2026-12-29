package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.model.SongItem

// Preserve exact decimal matches. A video ID such as "007" must not match song 7.
private fun String.canonicalSongId(): Long? = toLongOrNull()?.takeIf { it.toString() == this }

internal fun List<SongItem>.indexOfTransition(mediaId: String?, expectedIndex: Int = -1): Int {
    val id = mediaId?.canonicalSongId() ?: return -1
    if (getOrNull(expectedIndex)?.id == id) return expectedIndex
    return indexOfFirst { it.id == id }
}

internal fun List<SongItem>.findQueueSong(mediaId: String): SongItem? {
    val id = mediaId.canonicalSongId() ?: return firstOrNull { it.videoId == mediaId }
    return firstOrNull { it.id == id || it.videoId == mediaId }
}
