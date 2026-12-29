package com.codetrio.spatialflow.util

import com.codetrio.spatialflow.model.SongItem
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import java.io.File

internal interface PlaybackPreferences {
    fun string(key: String): String?
    fun putString(key: String, value: String): Boolean = true
    fun number(key: String, default: Long): Long
    fun contains(key: String): Boolean
    fun putLong(key: String, value: Long): Boolean
    fun remove(vararg keys: String)
    fun clear()
}

/** Preserve the Lumen 1.x queue file, cursor and legacy preference migration. */
internal class PlaybackStateStorage(
    file: File,
    private val legacy: PlaybackPreferences,
    private val position: PlaybackPreferences,
    onError: (Exception) -> Unit = {},
    debounceMs: Long = 350L
) {
    companion object {
        const val POSITION_KEY = "playback_position_ms"
        const val SONG_KEY = "current_song_json"
        const val QUEUE_KEY = "playback_queue_json"
        const val INDEX_KEY = "current_index"
        private const val CURSOR_SONG_KEY = "cursor_song_json"
    }
    @androidx.annotation.Keep
    data class Snapshot(
        @field:SerializedName("song") val song: SongItem?,
        @field:SerializedName("queue") val queue: List<SongItem>,
        @field:SerializedName("index") val index: Int
    )
    private val gson = com.google.gson.Gson()
    private val stateLock = Any()
    @Volatile private var latestPosition: Long? = null
    @Volatile private var latestSnapshot: Snapshot? = null
    @Volatile private var pendingQueueWrite = false
    private val snapshots = AsyncSnapshotFile(file,
        encode = { snapshot: Snapshot -> gson.toJson(snapshot) },
        decode = { gson.fromJson(it, Snapshot::class.java) },
        legacy = {
            val song = try { legacy.string(SONG_KEY)?.let { gson.fromJson(it, SongItem::class.java) } }
                catch (error: Exception) { onError(error); null }
            val queue: List<SongItem> = try {
                legacy.string(QUEUE_KEY)?.let { gson.fromJson(it, object : TypeToken<List<SongItem>>() {}.type) } ?: emptyList()
            } catch (error: Exception) { onError(error); emptyList() }
            if (song == null && queue.isEmpty()) null else Snapshot(song, queue, legacy.number(INDEX_KEY, 0L).toInt())
        },
        migrated = {
            val savedPosition = position.contains(POSITION_KEY) || position.putLong(POSITION_KEY, legacy.number(POSITION_KEY, 0L))
            if (savedPosition) {
                legacy.remove(SONG_KEY, QUEUE_KEY, INDEX_KEY, POSITION_KEY)
            }
            if (pendingQueueWrite) {
                position.remove(INDEX_KEY, CURSOR_SONG_KEY)
                pendingQueueWrite = false
            }
        },
        onError = onError, debounceMs = debounceMs
    )

    fun save(song: SongItem?, positionMs: Long, queue: List<SongItem>?, index: Int, immediate: Boolean = false) {
        savePosition(positionMs)
        val next = Snapshot(song, queue?.toList() ?: emptyList(), index)
        val previous: Snapshot?
        val needsFullWrite: Boolean
        synchronized(stateLock) {
            previous = latestSnapshot
            latestSnapshot = next
            needsFullWrite = previous == null || pendingQueueWrite || !sameQueue(previous.queue, next.queue)
            if (needsFullWrite) pendingQueueWrite = true
        }
        if (needsFullWrite) {
            snapshots.save(next, immediate)
        } else {
            val prev = previous!!
            val indexChanged = prev.index != next.index
            val songChanged = !sameSongMetadata(prev.song, next.song)
            if (indexChanged || songChanged) {
                snapshots.execute {
                    if (indexChanged) position.putLong(INDEX_KEY, next.index.toLong())
                    if (songChanged) {
                        val current = next.song
                        if (current != null) position.putString(CURSOR_SONG_KEY, gson.toJson(current))
                        else position.remove(CURSOR_SONG_KEY)
                    }
                }
            }
        }
    }

    fun savePosition(positionMs: Long) {
        val value = positionMs.coerceAtLeast(0L)
        latestPosition = value
        snapshots.execute { position.putLong(POSITION_KEY, value) }
    }

    fun read(): Snapshot? {
        latestSnapshot?.let { return it }
        val saved = snapshots.read() ?: return null
        val restored = snapshots.query {
            latestSnapshot?.let { return@query it }
            val cursorSong = try { position.string(CURSOR_SONG_KEY)?.let { gson.fromJson(it, SongItem::class.java) } }
                catch (_: Exception) { null }
            val cursorIndex = if (position.contains(INDEX_KEY)) {
                val raw = position.number(INDEX_KEY, saved.index.toLong()).toInt()
                if (saved.queue.isEmpty() || raw in saved.queue.indices) raw else saved.index
            } else {
                saved.index
            }
            val merged = saved.copy(
                song = cursorSong ?: saved.song,
                index = cursorIndex
            )
            synchronized(stateLock) {
                if (latestSnapshot == null) latestSnapshot = merged
                latestSnapshot!!
            }
        }
        return restored
    }

    private fun sameQueue(a: List<SongItem>, b: List<SongItem>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (!sameSongMetadata(a[i], b[i])) return false
        }
        return true
    }

    private fun sameSongMetadata(a: SongItem?, b: SongItem?): Boolean {
        if (a === b) return true
        if (a == null || b == null) return false
        return a.id == b.id &&
            a.title == b.title &&
            a.artist == b.artist &&
            a.thumbnailUrl == b.thumbnailUrl &&
            a.albumName == b.albumName &&
            a.videoId == b.videoId &&
            a.path == b.path &&
            a.duration == b.duration &&
            a.isExplicit == b.isExplicit
    }

    fun readPosition(): Long = latestPosition ?: snapshots.query {
        latestPosition ?: run {
            val value = if (position.contains(POSITION_KEY)) position.number(POSITION_KEY, 0L)
                else legacy.number(POSITION_KEY, 0L).also { position.putLong(POSITION_KEY, it) }
            latestPosition = value
            value
        }
    }

    fun clear() {
        latestPosition = 0L
        latestSnapshot = null
        snapshots.clear()
        snapshots.execute { legacy.clear(); position.clear() }
    }

    internal fun awaitWrites() = snapshots.awaitWrites()
    internal fun close() = snapshots.close()
}
