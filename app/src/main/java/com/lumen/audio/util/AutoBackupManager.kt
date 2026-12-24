package com.lumen.audio.util

import android.content.Context
import android.content.SharedPreferences
import androidx.room.withTransaction
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.data.db.PlaylistSongEntity
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Call runIfDue from deferred startup. No scheduler, service, or network is needed. */
object AutoBackupManager {
    const val ENABLED_KEY = "auto_backup_enabled"
    const val FREQUENCY_KEY = "auto_backup_freq"
    const val LAST_BACKUP_KEY = "last_auto_backup_ms"
    private const val DAY_MS = 86_400_000L
    private val lock = Mutex()
    private val gson = SharedJson.gson

    // Account sessions, entitlement state and device-local bookkeeping do not travel with a library.
    internal fun portableSetting(key: String): Boolean = key !in deviceSettings
    private val deviceSettings = setOf(
        "yt_cookies", "spotify_sp_dc", "spotify_sp_key", "spotify_access_token", "spotify_access_token_expires_at",
        "spotify_account_name", "spotify_account_avatar_url", "spotify_library_playlists_cache",
        "lastfm_session_key", "lastfm_username", "lastfm_avatar_url", "lastfm_scrobble_count",
        "lastfm_custom_api_key", "lastfm_custom_api_secret", "is_supporter", "awaiting_supporter_reward",
        "search_cache_purge_pending", "search_cache_purge_revision", "has_restored_backup", "dismissed_restore_prompt",
        LAST_BACKUP_KEY
    )

    fun isBackupDue(enabled: Boolean, frequency: String, lastBackupMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        val days = when (frequency.uppercase(java.util.Locale.ROOT)) {
            "DAILY" -> 1
            "WEEKLY" -> 7
            "MONTHLY" -> 30
            else -> return false
        }
        return enabled && nowMs >= lastBackupMs && (lastBackupMs <= 0 || nowMs - lastBackupMs >= days * DAY_MS)
    }

    suspend fun runIfDue(context: Context) {
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        fun due() = isBackupDue(prefs.getBoolean(ENABLED_KEY, false), prefs.getString(FREQUENCY_KEY, "WEEKLY").orEmpty(), prefs.getLong(LAST_BACKUP_KEY, 0))
        if (!due()) return
        lock.withLock {
            if (due()) createBackup(context).onSuccess {
                prefs.edit().putLong(LAST_BACKUP_KEY, System.currentTimeMillis()).apply()
            }
        }
    }

    suspend fun createLocalBackup(context: Context): Result<File> = lock.withLock { createBackup(context) }

    private suspend fun createBackup(context: Context): Result<File> = withContext(Dispatchers.IO) {
        result {
            val json = PortableBackup.snapshot(context, BackupPart.entries.toSet()).toString()
            val directory = File(context.filesDir, "auto_backups")
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create backup directory" }
            var timestamp = System.currentTimeMillis()
            var file = File(directory, "lumen_backup_" + timestamp + ".json")
            while (file.exists()) file = File(directory, "lumen_backup_" + (++timestamp) + ".json")
            writeAtomically(file, json)
            pruneOldBackups(directory)
            file
        }
    }

    fun listBackups(context: Context): List<File> = backupFiles(File(context.filesDir, "auto_backups"))

    internal fun backupFiles(directory: File): List<File> = directory.listFiles().orEmpty()
        .filter { it.isFile && (it.name.startsWith("lumen_backup_") || it.name.startsWith("spatialflow_backup_")) && it.extension == "json" }
        .sortedWith(compareByDescending<File> { it.name.removePrefix("lumen_backup_").removePrefix("spatialflow_backup_").removeSuffix(".json").toLongOrNull() ?: it.lastModified() }.thenByDescending { it.name })

    fun pruneOldBackups(directory: File, maxCount: Int = 5) {
        require(maxCount >= 1)
        backupFiles(directory).drop(maxCount).forEach { check(it.delete()) { "Cannot prune " + it.name } }
    }

    internal fun writeAtomically(file: File, json: String) {
        val temporary = File.createTempFile(".backup-", ".tmp", file.parentFile)
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(json.toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    internal fun serializeBackup(settings: Map<String, *>, favorites: Set<String>, playlists: List<PlaylistEntity>, songs: List<PlaylistSongEntity>): String {
        val types = JsonObject()
        val values = JsonObject()
        settings.forEach { (key, value) ->
            if (!portableSetting(key)) return@forEach
            val type = when (value) {
                is Boolean -> "boolean"
                is Int -> "int"
                is Long -> "long"
                is Float -> "float"
                is String -> "string"
                is Set<*> -> "set"
                else -> return@forEach
            }
            types.addProperty(key, type)
            values.add(key, gson.toJsonTree(value))
        }
        return JsonObject().apply {
            addProperty("version", 2)
            add("settings", values)
            add("setting_types", types)
            add("favorites", gson.toJsonTree(favorites))
            add("playlists", gson.toJsonTree(playlists))
            add("playlist_songs", gson.toJsonTree(songs))
        }.toString()
    }

    /** Decode and validate the complete payload before touching preferences or Room. */
    internal fun decodeBackup(json: String): Backup {
        val root = gson.fromJson(json, JsonObject::class.java)
        require(root.get("version")?.asInt == 2) { "Unsupported backup version" }
        val types = root.getAsJsonObject("setting_types")
        val settings = root.getAsJsonObject("settings").entrySet().filter { portableSetting(it.key) }.associate { (key, value) ->
            key to when (types.get(key)?.asString) {
                "boolean" -> value.asBoolean
                "int" -> value.asInt
                "long" -> value.asLong
                "float" -> value.asFloat.also { require(it.isFinite()) }
                "string" -> value.asString
                "set" -> value.asJsonArray.map { it.asString }.toSet()
                else -> error("Invalid preference type for " + key)
            }
        }
        val favorites = root.getAsJsonArray("favorites").map { it.asString.also { id -> require(id.toLongOrNull() != null) } }.toSet()
        val playlists = gson.fromJson(root.get("playlists"), Array<PlaylistEntity>::class.java).toList()
        val songs = gson.fromJson(root.get("playlist_songs"), Array<PlaylistSongEntity>::class.java).toList()
        val ids = playlists.map { it.id }.toHashSet()
        require(ids.size == playlists.size && playlists.all { it.id > 0 && it.title.isNotBlank() })
        require(songs.all { it.playlistId in ids && it.songId.isNotBlank() && it.title.isNotBlank() })
        return Backup(settings, favorites, playlists, songs)
    }

    internal data class Backup(val settings: Map<String, Any>, val favorites: Set<String>, val playlists: List<PlaylistEntity>, val songs: List<PlaylistSongEntity>)

    suspend fun restoreFromBackupFile(context: Context, file: File): Result<Unit> = lock.withLock {
        withContext(Dispatchers.IO) {
            result {
                val document = PortableBackup.inspect(context, android.net.Uri.fromFile(file))
                PortableBackup.restore(context, document, document.counts.keys, replace = false)
                Unit
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun putPreference(editor: SharedPreferences.Editor, key: String, value: Any) = with(editor) {
        when (value) {
            is Boolean -> putBoolean(key, value)
            is Int -> putInt(key, value)
            is Long -> putLong(key, value)
            is Float -> putFloat(key, value)
            is String -> putString(key, value)
            is Set<*> -> putStringSet(key, value as Set<String>)
            else -> error("Unsupported preference type")
        }
    }

    private inline fun <T> result(block: () -> T): Result<T> = try { Result.success(block()) }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (error: Exception) { Result.failure(error) }
}
