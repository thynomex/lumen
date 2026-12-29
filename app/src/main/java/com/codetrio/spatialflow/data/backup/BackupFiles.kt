package com.codetrio.spatialflow.data.backup

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.room.withTransaction
import com.codetrio.spatialflow.BuildConfig
import com.codetrio.spatialflow.data.db.MusicDatabase
import com.codetrio.spatialflow.util.FavoritesManager
import com.codetrio.spatialflow.util.SongDownloader
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.stream.JsonWriter
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun Context.backupDestinations(): List<File> = listOfNotNull(
    File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Lumen/Backups"),
    getExternalFilesDir("Backups"),
    File(filesDir, "Backups")
)

internal fun Context.backupDirectories(): Set<File> = buildSet {
    addAll(backupDestinations())
    for (type in listOf(Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_DOCUMENTS)) {
        val root = Environment.getExternalStoragePublicDirectory(type)
        add(root)
        for (name in listOf("Lumen", "SpatialFlow")) {
            add(File(root, name))
            add(File(root, "$name/Backups"))
        }
    }
}

/** Write in the destination directory and publish the file only after the stream closes. */
internal fun Context.saveBackup(write: (OutputStream) -> Unit): File {
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
    var lastFailure: Exception? = null
    for (dir in backupDestinations()) {
        try {
            if (!dir.isDirectory && !dir.mkdirs()) continue
            val temp = File.createTempFile("lumen_backup_$timestamp-", ".tmp", dir)
            try {
                temp.outputStream().use(write)
                val dest = File(dir, temp.nameWithoutExtension + ".json")
                if (!temp.renameTo(dest)) throw IOException("Cannot publish backup in $dir")
                return dest
            } finally {
                if (temp.exists() && !temp.delete()) Log.w("BackupFiles", "Cannot remove $temp")
            }
        } catch (failure: Exception) {
            if (failure !is IOException && failure !is SecurityException) throw failure
            lastFailure = failure
        }
    }
    throw IOException("No writable backup directory", lastFailure)
}

/** Capture related tables in one transaction, then stream JSON outside the database lock. */
internal suspend fun Context.backupWriter(prefs: SharedPreferences, include: BackupSelection): (OutputStream) -> Unit {
    require(include.hasSections) { "Select at least one section to back up" }
    val db = MusicDatabase.getDatabase(this)
    val dao = db.playlistDao()
    val (playlists, songs, history) = db.withTransaction {
        Triple(
            if (include.playlists) dao.backupPlaylists() else null,
            if (include.playlists) dao.backupEntries() else null,
            if (include.history) dao.getAllHistoryEventsSync() else null
        )
    }
    val downloads = if (include.downloads) SongDownloader.getAllDownloadedSongs(this) else null
    val metadata = JsonObject().apply {
        addProperty("version", 2)
        addProperty("timestamp", System.currentTimeMillis())
        addProperty("app_version", BuildConfig.VERSION_NAME)
        addProperty("device", "${Build.MANUFACTURER} ${Build.MODEL}")
        if (include.settings) addBackupSettings(prefs)
    }
    val favorites = if (include.favorites) FavoritesManager(this).favoriteIds else null
    val gson = Gson()
    return { stream ->
        JsonWriter(stream.bufferedWriter()).use { writer ->
            writer.beginObject()
            for ((key, value) in metadata.entrySet()) gson.toJson(value, writer.name(key))
            fun section(name: String, rows: Iterable<*>?) {
                if (rows == null) return
                writer.name(name).beginArray()
                for (row in rows) gson.toJson(row, requireNotNull(row).javaClass, writer)
                writer.endArray()
            }
            section("favorites", favorites)
            section("playlists", playlists)
            section("playlist_songs", songs)
            section("history", history)
            section("downloads_manifest", downloads)
            writer.endObject()
        }
    }
}
