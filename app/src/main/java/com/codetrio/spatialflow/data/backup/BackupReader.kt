package com.codetrio.spatialflow.data.backup

import com.codetrio.spatialflow.data.db.HistoryEventEntity
import com.codetrio.spatialflow.data.db.PlaylistEntity
import com.codetrio.spatialflow.data.db.PlaylistSongEntity
import com.codetrio.spatialflow.model.SongItem
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest

internal data class BackupSelection(
    val settings: Boolean,
    val favorites: Boolean,
    val playlists: Boolean,
    val history: Boolean,
    val downloads: Boolean
) {
    val hasSections: Boolean get() = settings || favorites || playlists || history || downloads
}

internal data class BackupContents(
    val version: Int,
    val timestamp: Long?,
    val device: String?,
    val counts: Map<String, Int>,
    val fingerprint: List<Byte>,
    val settings: JsonObject?,
    val favorites: Set<String>?,
    val playlists: List<PlaylistEntity>?,
    val entries: List<PlaylistSongEntity>,
    val history: List<HistoryEventEntity>?,
    val downloads: List<SongItem>
)

/** A preview retains only counts and a fingerprint. Restore decodes only the selected rows. */
internal fun InputStream.readBackup(selection: BackupSelection? = null): BackupContents {
    val digest = MessageDigest.getInstance("SHA-256")
    val gson = Gson()
    var version = 1
    var timestamp: Long? = null
    var device: String? = null
    val counts = mutableMapOf<String, Int>()
    val settings = JsonObject()
    var favorites: List<String>? = null
    var playlists: List<PlaylistEntity>? = null
    var entries: List<PlaylistSongEntity>? = null
    var history: List<HistoryEventEntity>? = null
    var downloads: List<SongItem>? = null
    val seen = mutableSetOf<String>()
    JsonReader(DigestInputStream(this, digest).bufferedReader()).use { input ->
        fun <T> rows(name: String, selected: Boolean, decode: () -> T): List<T>? {
            val result = if (selected) mutableListOf<T>() else null
            input.beginArray()
            var count = 0
            while (input.hasNext()) {
                if (result == null) input.skipValue() else result.add(decode())
                count++
            }
            input.endArray()
            counts[name] = count
            return result
        }

        fun <T> record(type: Class<T>, vararg fields: String): T {
            val row = requireNotNull(gson.fromJson<JsonObject>(input, JsonObject::class.java)) { "Missing backup row" }
            for (field in fields) {
                val value = row[field]
                require(value != null && value.isJsonPrimitive) { "Invalid $field in backup" }
                when (field) {
                    "id", "playlistId", "timestamp", "duration", "createdAt" -> value.asString.toLong()
                    else -> require(value.asJsonPrimitive.isString) { "Expected text in $field" }
                }
            }
            return gson.fromJson(row, type)
        }

        input.beginObject()
        while (input.hasNext()) {
            val key = input.nextName()
            require(seen.add(key)) { "Duplicate backup field $key" }
            when (key) {
                "version" -> version = input.nextInt()
                "timestamp" -> timestamp = input.nextLong()
                "device" -> if (input.peek() == JsonToken.NULL) input.nextNull() else device = input.nextString()
                "settings", "number_types" -> {
                    if (selection?.settings == true) {
                        val values = requireNotNull(gson.fromJson<JsonObject>(input, JsonObject::class.java))
                        settings.add(key, values)
                        if (key == "settings") counts[key] = values.size()
                    } else {
                        input.beginObject()
                        var count = 0
                        while (input.hasNext()) {
                            require(input.nextName().isNotEmpty()) { "Empty setting name" }
                            input.skipValue()
                            count++
                        }
                        input.endObject()
                        if (key == "settings") counts[key] = count
                    }
                }
                "favorites" -> favorites = rows(key, selection?.favorites == true) {
                    input.nextString().toLong().toString()
                }
                "playlists" -> playlists = rows(key, selection?.playlists == true) {
                    record(PlaylistEntity::class.java, "id", "title", "createdAt")
                }
                "playlist_songs" -> entries = rows(key, selection?.playlists == true) {
                    record(PlaylistSongEntity::class.java, "playlistId", "songId", "title", "artist", "album", "duration")
                }
                "history" -> history = rows(key, selection?.history == true) {
                    record(HistoryEventEntity::class.java, "songId", "title", "artist", "timestamp", "duration")
                }
                "downloads_manifest" -> downloads = rows(key, selection?.downloads == true) {
                    record(SongItem::class.java, "id", "title", "artist")
                }
                else -> input.skipValue()
            }
        }
        input.endObject()
        require(input.peek() == JsonToken.END_DOCUMENT) { "Trailing data in backup" }
    }
    require(version in 1..2) { "Unsupported backup version $version" }
    require(counts.keys.any { it != "playlist_songs" }) { "No backup sections found" }
    return BackupContents(
        version, timestamp, device, counts, digest.digest().toList(), settings.takeIf { it.has("settings") },
        favorites?.toSet(), playlists, entries.orEmpty(), history, downloads.orEmpty()
    )
}
