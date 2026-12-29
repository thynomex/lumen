package com.codetrio.spatialflow.data.backup

import android.content.SharedPreferences
import androidx.room.withTransaction
import com.codetrio.spatialflow.data.db.MusicDatabase
import com.codetrio.spatialflow.util.FavoritesManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val restoreLock = Mutex()

/** Decode before mutation. Compensate preference writes if a later write or Room commit fails. */
internal suspend fun BackupContents.restore(
    database: MusicDatabase,
    prefs: SharedPreferences,
    manager: FavoritesManager,
    overwrite: Boolean
) = restoreLock.withLock {
    val before = prefs.all
    val changes = settings?.decodeSettings(before).orEmpty() + ("has_restored_backup" to true)
    val previousSettings = changes.keys.associateWith { before[it] }
    val previousFavorites = favorites?.let { manager.favoriteIds }
    val newFavorites = favorites?.let { if (overwrite) it else previousFavorites.orEmpty() + it }
    var wroteFavorites = false
    var wroteSettings = false
    try {
        database.withTransaction {
            database.playlistDao().restoreLibrary(playlists, entries, history, overwrite)
            if (newFavorites != null) {
                wroteFavorites = true
                check(manager.replaceFavoriteIds(newFavorites)) { "Could not write favorites" }
            }
            wroteSettings = true
            check(prefs.writeSettings(changes)) { "Could not write settings" }
        }
    } catch (failure: Exception) {
        fun undo(action: () -> Boolean) {
            try {
                check(action()) { "Could not roll back preferences" }
            } catch (rollback: Exception) {
                failure.addSuppressed(rollback)
            }
        }
        if (wroteSettings) undo { prefs.writeSettings(previousSettings) }
        if (wroteFavorites) undo { manager.replaceFavoriteIds(previousFavorites!!) }
        throw failure
    }
}
