package com.codetrio.spatialflow.ui.library

import com.codetrio.spatialflow.model.SongItem

internal class DeviceStorage(val phone: List<SongItem>, val card: List<SongItem>, val hasCard: Boolean)

internal fun List<SongItem>.splitByStorage(removableVolume: Boolean): DeviceStorage {
    val (card, phone) = partition { song ->
        val path = song.path ?: song.data.orEmpty()
        path.startsWith("/storage/") && !path.startsWith("/storage/emulated")
    }
    return DeviceStorage(if (card.isEmpty()) this else phone, card, removableVolume || card.isNotEmpty())
}

internal fun List<SongItem>.matchingSongs(query: String): List<SongItem> =
    if (query.isBlank()) this else filter {
        it.title.contains(query, ignoreCase = true) || it.artist.contains(query, ignoreCase = true)
    }

// Sorting once before filtering preserves tie order for every search, including reversed lists.
internal fun List<SongItem>.orderedSongs(key: String, ascending: Boolean): List<SongItem> {
    if (size < 2) return this
    val ordered = when (key) {
        "DATE_ADDED" -> sortedByDescending { it.dateAdded }
        "DURATION" -> sortedByDescending { it.duration }
        else -> {
            val byArtist = key == "ARTIST"
            val entries = mapTo(ArrayList(size)) {
                (if (byArtist) it.artist else it.title).lowercase() to it
            }
            entries.sortBy { it.first }
            entries.map { it.second }
        }
    }
    return if (ascending) ordered else ordered.asReversed()
}
