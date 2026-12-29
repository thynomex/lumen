package com.codetrio.spatialflow.util

import androidx.core.content.edit
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.codetrio.spatialflow.model.SongItem
import java.io.File

/** All serialization, migration and writes share one background writer per application. */
object PlaybackStateManager {
    internal const val POSITION_PREFS = "playback_position"
    internal const val LEGACY_PREFS = "playback_state"
    private val stores = mutableMapOf<String, PlaybackStateStorage>()

    private class Preferences(private val load: () -> SharedPreferences) : PlaybackPreferences {
        override fun string(key: String): String? = load().getString(key, null)
        override fun putString(key: String, value: String): Boolean { load().edit { putString(key, value) }; return true }
        override fun number(key: String, default: Long): Long = try { load().getLong(key, default) }
            catch (_: ClassCastException) { load().getInt(key, default.toInt()).toLong() }
        override fun contains(key: String): Boolean = load().contains(key)
        override fun putLong(key: String, value: Long): Boolean { load().edit { putLong(key, value) }; return true }
        override fun remove(vararg keys: String) {
            val prefs = load()
            if (keys.none(prefs::contains)) return
            prefs.edit { keys.forEach(::remove) }
        }
        override fun clear() { load().edit { clear() } }
    }

    @Synchronized
    private fun store(context: Context): PlaybackStateStorage {
        val app = context.applicationContext
        val file = File(app.filesDir, "playback_queue.json")
        return stores.getOrPut(file.absolutePath) {
            PlaybackStateStorage(file,
                Preferences { app.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE) },
                Preferences { app.getSharedPreferences(POSITION_PREFS, Context.MODE_PRIVATE) },
                onError = { Log.e("PlaybackStateManager", "Playback persistence failed", it) })
        }
    }

    @JvmStatic
    fun saveState(context: Context, currentSong: SongItem?, positionMs: Long, queue: List<SongItem>?, currentIndex: Int) {
        store(context).save(currentSong, positionMs, queue, currentIndex)
    }

    internal fun saveQueueEdit(context: Context, song: SongItem, positionMs: Long, queue: List<SongItem>, index: Int) {
        store(context).save(song, positionMs, queue, index, immediate = true)
    }

    @JvmStatic fun savePosition(context: Context, positionMs: Long) = store(context).savePosition(positionMs)
    internal fun getLastSelection(context: Context): PlaybackStateStorage.Snapshot? = store(context).read()
    @JvmStatic fun getLastSong(context: Context): SongItem? = store(context).read()?.song
    @JvmStatic fun getLastQueue(context: Context): List<SongItem> = store(context).read()?.queue ?: emptyList()
    @JvmStatic fun getLastIndex(context: Context): Int = store(context).read()?.index ?: 0
    @JvmStatic fun getLastPosition(context: Context): Long = store(context).readPosition()
    internal fun flush(context: Context) = store(context).awaitWrites()
    @JvmStatic fun clear(context: Context) = store(context).clear()
}
