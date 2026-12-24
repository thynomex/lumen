package com.lumen.audio.util

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.MediaStore
import androidx.room.withTransaction
import com.lumen.audio.BuildConfig
import com.lumen.audio.data.db.HistoryEventEntity
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.data.db.PlaylistSongEntity
import com.lumen.audio.model.SongItem
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class BackupPart(val key: String, val label: String) {
    SETTINGS("settings", "Settings"), FAVORITES("favorites", "Favorites"), PLAYLISTS("playlists", "Playlists"),
    HISTORY("history", "Listening history"), DOWNLOADS("downloads_manifest", "Offline download manifest")
}

internal object PortableBackup {
    private val gson = SharedJson.gson
    private val restoreLock = Mutex()
    private val VIDEO_ID_REGEX = Regex("[A-Za-z0-9_-]{11}")
    data class Document(val json: JsonObject, val counts: Map<BackupPart, Int>)

    suspend fun snapshot(context: Context, sections: Set<BackupPart>): JsonObject = withContext(Dispatchers.IO) {
        val db = MusicDatabase.getDatabase(context)
        val dao = db.playlistDao()
        val settings = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        val json = db.withTransaction {
            val lists = if (BackupPart.PLAYLISTS in sections) dao.getAllPlaylists().first() else emptyList()
            val songs = if (lists.isEmpty()) emptyList() else {
                val allowedIds = lists.mapTo(HashSet(lists.size * 2)) { it.id }
                dao.getAllPlaylistSongsOnce().filter { it.playlistId in allowedIds }
            }
            JsonParser.parseString(AutoBackupManager.serializeBackup(settings.all, FavoritesManager(context).favoriteIds, lists, songs)).asJsonObject.apply {
                if (BackupPart.HISTORY in sections) add("history", gson.toJsonTree(dao.getAllHistoryEventsFlow().first()))
            }
        }
        if (BackupPart.DOWNLOADS in sections) json.add("downloads_manifest", gson.toJsonTree(downloads(context)))
        BackupPart.entries.filterNot { it in sections }.forEach { json.remove(it.key) }
        if (BackupPart.PLAYLISTS !in sections) json.remove("playlist_songs")
        if (BackupPart.SETTINGS !in sections) json.remove("setting_types")
        json.addProperty("timestamp", System.currentTimeMillis())
        json.addProperty("app_version", BuildConfig.VERSION_NAME)
        json.addProperty("device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        json
    }

    suspend fun inspect(context: Context, uri: Uri): Document = withContext(Dispatchers.IO) {
        val json = requireNotNull(context.contentResolver.openInputStream(uri)) { "Could not open backup" }
            .bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
        require((json.get("version")?.asInt ?: 1) in 1..2) { "Unsupported backup version" }
        val counts = BackupPart.entries.mapNotNull { part -> json.get(part.key)?.let {
            part to if (part == BackupPart.SETTINGS) it.asJsonObject.size() else it.asJsonArray.size()
        } }.toMap()
        require(counts.isNotEmpty()) { "No Lumen backup data found" }
        Document(json, counts)
    }

    suspend fun restore(context: Context, document: Document, sections: Set<BackupPart>, replace: Boolean): List<SongItem> =
        restoreLock.withLock { withContext(Dispatchers.IO) {
            val json = document.json
            val selected = sections.intersect(document.counts.keys)
            require(selected.isNotEmpty())
            val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
            val settings = if (BackupPart.SETTINGS in selected) settings(json, prefs) else emptyMap()
            val favorites = if (BackupPart.FAVORITES in selected) json.getAsJsonArray("favorites").map {
                it.asString.also { id -> require(id.toLongOrNull() != null) { "Invalid favorite ID" } }
            }.toSet() else emptySet()
            val lists = if (BackupPart.PLAYLISTS in selected) gson.fromJson(json.get("playlists"), Array<PlaylistEntity>::class.java).toList() else emptyList()
            val songs = if (BackupPart.PLAYLISTS in selected) gson.fromJson(json.get("playlist_songs") ?: JsonArray(), Array<PlaylistSongEntity>::class.java).toList() else emptyList()
            val listIds = lists.map { it.id }.toSet()
            require(listIds.size == lists.size && lists.all { it.id > 0 && it.title.isNotBlank() } &&
                songs.all { it.playlistId in listIds && it.songId.isNotBlank() && it.title.isNotBlank() }) { "Invalid playlist data" }
            val history = if (BackupPart.HISTORY in selected) gson.fromJson(json.get("history"), Array<HistoryEventEntity>::class.java).toList() else emptyList()
            require(history.all { it.songId.isNotBlank() && it.title.isNotBlank() && it.artist.isNotBlank() && it.hourOfDay in 0..23 }) { "Invalid listening history" }
            val missing = if (BackupPart.DOWNLOADS in selected) gson.fromJson(json.get("downloads_manifest"), Array<SongItem>::class.java)
                .mapNotNull { song -> song.videoId?.takeIf { VIDEO_ID_REGEX.matches(it) }?.let { id ->
                    if (SongDownloader.getDownloadedUri(context, id) == null) SongItem.createOnlineSong(id, song.title, song.artist, null, song.duration, song.thumbnailUrl) else null
                } }.distinctBy { it.videoId } else emptyList()
            val db = MusicDatabase.getDatabase(context)
            val dao = db.playlistDao()
            db.withTransaction {
                val existing = if (BackupPart.PLAYLISTS in selected) dao.getAllPlaylists().first() else emptyList()
                if (replace) existing.forEach { dao.deleteAllSongsInPlaylist(it.id); dao.deletePlaylist(it) }
                val grouped = songs.groupBy { it.playlistId }
                val toInsertSongs = mutableListOf<PlaylistSongEntity>()
                for (list in lists) {
                    val match = if (replace) null else existing.find { it.title == list.title && it.createdAt == list.createdAt }
                    val id = match?.id ?: dao.insertPlaylist(list.copy(id = 0))
                    val known = if (match == null) HashSet() else dao.getSongsForPlaylist(id).first().mapTo(HashSet()) { it.songId to it.addedAt }
                    grouped[list.id].orEmpty().forEach { song ->
                        if (known.add(song.songId to song.addedAt)) {
                            toInsertSongs.add(song.copy(id = 0, playlistId = id, artist = com.lumen.audio.model.ArtistCredit.known(song.artist).orEmpty()))
                        }
                    }
                }
                if (toInsertSongs.isNotEmpty()) {
                    dao.insertPlaylistSongs(toInsertSongs)
                }
                val toInsertHistory = if (BackupPart.HISTORY in selected) {
                    if (replace) dao.clearAllHistory()
                    val known = if (replace) HashSet() else dao.getAllHistoryEventsFlow().first().mapTo(HashSet()) { it.songId to it.timestamp }
                    history.filter { known.add(it.songId to it.timestamp) }.map { it.copy(eventId = 0) }
                } else emptyList()
                if (toInsertHistory.isNotEmpty()) {
                    dao.insertHistoryRows(toInsertHistory.map { it.copy(artist = com.lumen.audio.model.ArtistCredit.known(it.artist).orEmpty()) })
                }
                val reconcileIds = HashMap<String, String?>(toInsertSongs.size + toInsertHistory.size)
                for (s in toInsertSongs) reconcileIds.putIfAbsent(s.songId, null)
                for (h in toInsertHistory) reconcileIds.putIfAbsent(h.songId, null)
                if (reconcileIds.isNotEmpty()) {
                    dao.reconcileArtists(reconcileIds)
                }
            }
            if (BackupPart.SETTINGS in selected) {
                val editor = prefs.edit()
                if (replace) prefs.all.keys.filter(AutoBackupManager::portableSetting).forEach(editor::remove)
                settings.forEach { (key, value) -> AutoBackupManager.putPreference(editor, key, value) }
                check(editor.commit()) { "Could not restore settings" }
            }
            if (BackupPart.FAVORITES in selected) {
                val saved = if (replace) favorites else FavoritesManager(context).favoriteIds + favorites
                check(context.getSharedPreferences("spatialflow_favorites", Context.MODE_PRIVATE).edit().putStringSet("favorite_song_ids", saved).commit()) { "Could not restore favorites" }
            }
            missing
        } }

    private fun settings(json: JsonObject, prefs: SharedPreferences): Map<String, Any> {
        val types = json.getAsJsonObject("setting_types")
        val previous = prefs.all
        return json.getAsJsonObject("settings").entrySet().filter { AutoBackupManager.portableSetting(it.key) }.associate { (key, value) ->
            val type = types?.get(key)?.asString
            val decoded: Any = when {
                value.isJsonArray -> value.asJsonArray.map { require(it.isJsonPrimitive && it.asJsonPrimitive.isString); it.asString }.toSet()
                !value.isJsonPrimitive -> error("Invalid preference: $key")
                value.asJsonPrimitive.isBoolean -> value.asBoolean
                value.asJsonPrimitive.isString -> value.asString
                type == "float" || previous[key] is Float || key in floatSettings -> value.asFloat.also { require(it.isFinite()) }
                type == "long" || previous[key] is Long -> value.asBigDecimal.longValueExact()
                type == "int" || previous[key] is Int -> value.asBigDecimal.intValueExact()
                value.asString.contains('.') || value.asString.contains('e', true) -> value.asFloat.also { require(it.isFinite()) }
                key.endsWith("_ms") || value.asBigDecimal !in intRange -> value.asBigDecimal.longValueExact()
                else -> value.asBigDecimal.intValueExact()
            }
            val oldValue = previous[key]
            require(oldValue == null || (oldValue is Set<*> && decoded is Set<*>) || oldValue.javaClass == decoded.javaClass) {
                "Invalid preference type for $key"
            }
            key to decoded
        }
    }

    private val floatSettings = setOf("target_lufs", "crossfade_duration", "vibration_strength", "ignore_short_audio_duration")
    private val intRange = Int.MIN_VALUE.toBigDecimal()..Int.MAX_VALUE.toBigDecimal()

    private fun downloads(context: Context): List<SongItem> = context.getSharedPreferences("downloaded_songs", Context.MODE_PRIVATE)
        .all.keys.asSequence().filter { VIDEO_ID_REGEX.matches(it) }.mapNotNull { id ->
            val uri = SongDownloader.getDownloadedUri(context, id) ?: return@mapNotNull null
            val columns = arrayOf(MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION)
            val details = runCatching {
                context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) Triple(cursor.getString(0), cursor.getString(1), cursor.getLong(2)) else null
                }
            }.getOrNull()
            SongItem.createOnlineSong(id, details?.first ?: id, details?.second, null, details?.third ?: 0, null)
        }.toList()
}
