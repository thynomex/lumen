package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.model.SongItem

internal data class QueueEdit(val songs: List<SongItem>, val index: Int)

// Two playlist entries can refer to the same recording. Prefer the actual entry.
internal fun List<SongItem>.indexOfEntry(source: List<SongItem>, index: Int): Int {
    val entry = source.getOrNull(index) ?: return -1
    val exact = indexOfFirst { it === entry }
    return if (exact >= 0) exact else indexOfFirst { it.id == entry.id }
}

internal fun List<SongItem>.insertAfterCurrent(index: Int, requested: List<SongItem>): QueueEdit {
    val current = getOrNull(index)
    val next = requested.filter { it.id != current?.id }.distinctBy { it.id }
    if (next.isEmpty()) return QueueEdit(this, index)
    val moved = next.mapTo(hashSetOf()) { it.id }
    val result = ArrayList<SongItem>(size + next.size)
    var selected = -1
    if (current == null) result.addAll(next)
    forEachIndexed { i, entry ->
        if (entry.id !in moved) result.add(entry)
        if (i == index) {
            selected = result.lastIndex
            result.addAll(next)
        }
    }
    return QueueEdit(result, selected)
}
