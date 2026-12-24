package com.lumen.audio.data.library

import com.lumen.audio.data.db.LocalSongEntity
import com.lumen.audio.model.SongItem
import com.lumen.audio.util.LocalTrackMetadata

/** Raw MediaStore audio row captured from a cursor pass before metadata resolution. */
internal data class MediaStoreAudioRow(
    val id: Long,
    val rawTitle: String?,
    val displayName: String?,
    val relativePath: String?,
    val rawArtist: String?,
    val albumId: Long,
    val albumName: String?,
    val path: String?,
    val duration: Long,
    val dateAdded: Long,
    val dateModified: Long,
    val fileSize: Long
)

internal data class LocalLibraryDelta(
    val entities: List<LocalSongEntity>,
    val upserts: List<LocalSongEntity>,
    val removedIds: List<Long>,
    val songs: List<SongItem>
) {
    val hasChanges: Boolean get() = upserts.isNotEmpty() || removedIds.isNotEmpty()
}

/**
 * Pure incremental delta engine for the Room-backed local audio library index.
 *
 * Rows whose `(mediaStoreId, dateModified, fileSize, path, duration, albumId)` match the cached
 * [LocalSongEntity] reuse their already-resolved title/artist metadata without touching
 * `MediaMetadataRetriever`, ID3, or Ogg/Opus header parsers.
 */
internal object LocalLibraryIndex {

    fun filterCached(
        cached: List<LocalSongEntity>,
        hiddenFolders: List<String>,
        minDurationMs: Long
    ): List<SongItem> {
        if (cached.isEmpty()) return emptyList()
        val result = ArrayList<SongItem>(cached.size)
        for (entity in cached) {
            if (entity.duration < minDurationMs) continue
            val path = entity.path
            if (path != null && hiddenFolders.any { path.startsWith(it) }) continue
            result.add(entity.toSongItem())
        }
        return result
    }

    fun isRowUnchanged(cached: LocalSongEntity, row: MediaStoreAudioRow): Boolean =
        cached.dateModified == row.dateModified &&
            cached.fileSize == row.fileSize &&
            cached.path == row.path &&
            cached.duration == row.duration &&
            cached.albumId == row.albumId

    fun computeDelta(
        cachedById: Map<Long, LocalSongEntity>,
        currentRows: List<MediaStoreAudioRow>,
        forceResolve: Boolean,
        resolveMetadata: (MediaStoreAudioRow) -> LocalTrackMetadata
    ): LocalLibraryDelta {
        val entities = ArrayList<LocalSongEntity>(currentRows.size)
        val songs = ArrayList<SongItem>(currentRows.size)
        val upserts = ArrayList<LocalSongEntity>()
        val seenIds = HashSet<Long>(currentRows.size * 2)

        for (row in currentRows) {
            seenIds.add(row.id)
            val prev = cachedById[row.id]
            val entity = if (!forceResolve && prev != null && isRowUnchanged(prev, row)) {
                if (prev.albumName == row.albumName && prev.dateAdded == row.dateAdded) {
                    prev
                } else {
                    prev.copy(albumName = row.albumName, dateAdded = row.dateAdded).also { upserts.add(it) }
                }
            } else {
                val resolved = resolveMetadata(row)
                val built = LocalSongEntity(
                    mediaStoreId = row.id,
                    title = resolved.title ?: "Unknown Title",
                    artist = resolved.artist.orEmpty(),
                    albumId = row.albumId,
                    albumName = row.albumName,
                    path = row.path,
                    duration = row.duration,
                    dateAdded = row.dateAdded,
                    dateModified = row.dateModified,
                    fileSize = row.fileSize
                )
                if (built != prev) upserts.add(built)
                built
            }
            entities.add(entity)
            songs.add(entity.toSongItem())
        }

        val removedIds = if (cachedById.isEmpty()) {
            emptyList()
        } else {
            cachedById.keys.filter { it !in seenIds }
        }

        return LocalLibraryDelta(
            entities = entities,
            upserts = upserts,
            removedIds = removedIds,
            songs = songs
        )
    }

    /**
     * Checks whether a cached [LocalSongEntity] list represents the exact same visible songs
     * (ID, title, artist, album, duration, artworkVersion) so UI updates can be skipped when
     * background delta sync confirms zero changes.
     */
    fun matchesDisplayed(displayed: List<SongItem>, incoming: List<SongItem>): Boolean {
        if (displayed.size != incoming.size) return false
        for (i in displayed.indices) {
            val a = displayed[i]
            val b = incoming[i]
            if (a.id != b.id ||
                a.title != b.title ||
                a.artist != b.artist ||
                a.albumName != b.albumName ||
                a.duration != b.duration ||
                a.artworkVersion != b.artworkVersion ||
                a.path != b.path
            ) return false
        }
        return true
    }

    /**
     * Attempts to match a downloaded file URI + byte size to an already-indexed [LocalSongEntity]
     * so `DownloadsScreen` can skip `LocalSongResolver` / `MediaMetadataRetriever` on cold open.
     */
    fun matchDownloadedEntity(
        uri: String,
        bytes: Long,
        byId: Map<Long, LocalSongEntity>,
        byPath: Map<String, LocalSongEntity>
    ): LocalSongEntity? {
        val candidate = when {
            uri.startsWith("content://media/external/audio/media/") -> {
                val id = uri.substringAfterLast('/').toLongOrNull() ?: return null
                byId[id]
            }
            uri.startsWith("file://") -> {
                val path = uri.removePrefix("file://")
                byPath[path]
            }
            else -> null
        } ?: return null
        if (bytes > 0L && candidate.fileSize > 0L && candidate.fileSize != bytes) return null
        return candidate
    }
}
