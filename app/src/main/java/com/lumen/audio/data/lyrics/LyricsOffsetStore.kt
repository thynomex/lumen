package com.lumen.audio.data.lyrics

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal fun lyricsPositionMs(playbackMs: Int, offsetMs: Long): Int =
    (playbackMs + offsetMs).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

internal fun lyricsSeekMs(startMs: Long, offsetMs: Long): Int =
    (startMs.coerceIn(0L, Int.MAX_VALUE.toLong() + 5000L) - offsetMs).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

class LyricsOffsetStore(file: File) : AutoCloseable {
    private val observed = ConcurrentHashMap<String, MutableStateFlow<Long>>()
    private val store = LyricsSnapshotStore(file, Long::toString, { it.toLongOrNull()?.coerceIn(-5000L, 5000L) }) { key, value ->
        observed[key]?.value = value
    }

    fun getOffset(trackKey: String): Long = store.values[trackKey] ?: 0L
    fun setOffset(trackKey: String, offsetMs: Long): Long = store.locked {
        val bounded = offsetMs.coerceIn(-5000L, 5000L)
        store.put(trackKey, bounded)
        observed[trackKey]?.value = bounded
        bounded
    }
    fun adjustOffset(trackKey: String, deltaMs: Long): Long = store.locked {
        setOffset(trackKey, getOffset(trackKey) + deltaMs.coerceIn(-10000L, 10000L))
    }
    fun observe(trackKey: String): StateFlow<Long> {
        val state = observed.computeIfAbsent(trackKey) { MutableStateFlow(getOffset(it)) }
        store.locked { state.value = getOffset(trackKey) }
        return state
    }
    internal fun awaitLoaded() = store.awaitLoaded()
    internal fun awaitWrites() = store.awaitWrites()
    override fun close() = store.close()

    companion object {
        @Volatile private var instance: LyricsOffsetStore? = null
        @JvmStatic fun getInstance(context: Context): LyricsOffsetStore = instance ?: synchronized(this) {
            instance ?: LyricsOffsetStore(File(context.applicationContext.filesDir, "lyrics_offsets.json")).also { instance = it }
        }
    }
}
