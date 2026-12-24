package com.lumen.audio.viewmodel

import com.lumen.audio.data.innertube.OnlineAlbum
import com.lumen.audio.data.innertube.OnlineArtist
import com.lumen.audio.data.innertube.OnlinePlaylist
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.SearchFilter
import com.lumen.audio.data.innertube.SearchItem
import com.lumen.audio.data.innertube.SearchResult
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/** Account secrets never appear in filenames or serialized results. */
internal data class SearchCacheKey(
    val query: String,
    val filter: SearchFilter?,
    val accountHash: String,
    val locale: String
) {
    companion object {
        fun forSession(query: String, filter: SearchFilter?, account: String?, locale: String) =
            SearchCacheKey(query.trim(), filter, digest(if (account == null) "guest" else "account:$account"), locale)
    }
}

internal data class StoredSearchResult(val result: SearchResult, val fetchedAt: Long) {
    fun ageAt(now: Long): Long = if (fetchedAt < 0 || fetchedAt > now) Long.MAX_VALUE else now - fetchedAt
}

internal interface SearchResultStore {
    suspend fun read(key: SearchCacheKey): StoredSearchResult?
    suspend fun write(key: SearchCacheKey, entry: StoredSearchResult)
}

/** A disposable, bounded cache. All filesystem and JSON work runs away from the UI thread. */
internal class FileSearchResultStore(private val directory: File) : SearchResultStore {
    private val directoryGeneration = generationFor(directory)
    private val epoch = directoryGeneration.get().epoch

    private fun isCurrent(): Boolean = directoryGeneration.get().let { it.epoch == epoch && !it.purging }

    override suspend fun read(key: SearchCacheKey): StoredSearchResult? = disk {
        synchronized(fileLock) {
            if (!isCurrent()) return@synchronized null
            val file = fileFor(key)
            try {
                if (!file.isFile || file.length() !in 1..MAX_ENTRY_BYTES.toLong()) return@synchronized null
                val json = JsonParser.parseString(file.readText(Charsets.UTF_8)).asJsonObject
                if (json.get("version")?.asInt != VERSION || json.get("key")?.asString != keyHash(key)) {
                    return@synchronized null
                }
                val items = json.getAsJsonArray("items") ?: return@synchronized null
                if (items.size() > MAX_ITEMS) return@synchronized null
                val result = SearchResult(items.map(::decodeItem), json.get("continuation")?.asString)
                if (!isCurrent()) null else StoredSearchResult(result, json.get("fetchedAt").asLong)
            } catch (_: Exception) {
                // An interrupted write or an old schema must never prevent a real search.
                null
            }
        }
    }

    override suspend fun write(key: SearchCacheKey, entry: StoredSearchResult) = disk {
        synchronized(fileLock) {
            if (!isCurrent()) return@synchronized
            if (entry.result.items.size > MAX_ITEMS) return@synchronized
            var temporary: File? = null
            try {
                val json = JsonObject().apply {
                    addProperty("version", VERSION)
                    addProperty("key", keyHash(key))
                    addProperty("fetchedAt", entry.fetchedAt)
                    entry.result.continuation?.let { addProperty("continuation", it) }
                    add("items", JsonArray().apply { entry.result.items.forEach { add(encodeItem(it)) } })
                }
                val bytes = json.toString().toByteArray(Charsets.UTF_8)
                if (bytes.size > MAX_ENTRY_BYTES || !isCurrent()) return@synchronized
                if (!directory.isDirectory && !directory.mkdirs()) return@synchronized
                // A process kill can bypass finally. No earlier writer is active on this lane.
                directory.listFiles { file -> file.name.endsWith(".json.tmp") }?.forEach { it.delete() }
                val destination = fileFor(key)
                temporary = File(directory, destination.name + ".tmp")
                temporary.writeBytes(bytes)
                // Reads and writes share this lock across ViewModel/store instances.
                if (!isCurrent()) return@synchronized
                if (destination.exists() && !destination.delete()) return@synchronized
                if (!temporary.renameTo(destination)) return@synchronized
                prune(destination)
            } catch (_: Exception) {
                // Full/unavailable storage leaves the network path available.
            } finally {
                temporary?.delete()
            }
        }
    }

    private suspend fun <T> disk(block: () -> T): T {
        // Awaiting an independent, single-lane worker can be cancelled without waiting for a
        // blocked filesystem operation. A cache deadline must not hold up the network path.
        val work = diskScope.async { block() }
        return try { work.await() } finally { work.cancel() }
    }

    private fun fileFor(key: SearchCacheKey) = File(directory, keyHash(key) + ".json")

    private fun keyHash(key: SearchCacheKey): String = digest(gson.toJson(listOf(
        VERSION.toString(), key.query, key.filter?.name, key.accountHash, key.locale
    )))

    private fun encodeItem(item: SearchItem): JsonObject = JsonObject().apply {
        if (item.topResult) addProperty("topResult", true)
        when (item) {
            is SearchItem.Song -> { addProperty("type", "song"); add("data", gson.toJsonTree(item.song)) }
            is SearchItem.Album -> { addProperty("type", "album"); add("data", gson.toJsonTree(item.album)) }
            is SearchItem.Artist -> { addProperty("type", "artist"); add("data", gson.toJsonTree(item.artist)) }
            is SearchItem.Playlist -> { addProperty("type", "playlist"); add("data", gson.toJsonTree(item.playlist)) }
        }
    }

    private fun decodeItem(element: com.google.gson.JsonElement): SearchItem {
        val item = element.asJsonObject
        val data = item.getAsJsonObject("data")
        fun requireStrings(vararg names: String) {
            names.forEach { name ->
                val value = data.get(name)
                require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString)
            }
        }
        return when (item.get("type").asString) {
            "song" -> {
                requireStrings("videoId", "title", "artist")
                SearchItem.Song(gson.fromJson(data, OnlineSong::class.java), item.get("topResult")?.asBoolean == true)
            }
            "album" -> {
                requireStrings("browseId", "title")
                val artists = data.getAsJsonArray("artists") ?: error("Missing artists")
                require(artists.all { it.isJsonObject && it.asJsonObject.get("name")?.isJsonPrimitive == true })
                SearchItem.Album(gson.fromJson(data, OnlineAlbum::class.java), item.get("topResult")?.asBoolean == true)
            }
            "artist" -> {
                requireStrings("browseId", "title")
                SearchItem.Artist(gson.fromJson(data, OnlineArtist::class.java), item.get("topResult")?.asBoolean == true)
            }
            "playlist" -> {
                requireStrings("playlistId", "title")
                val author = data.get("author")
                if (author != null && !author.isJsonNull) {
                    require(author.isJsonObject)
                    val name = author.asJsonObject.get("name")
                    require(name != null && name.isJsonPrimitive && name.asJsonPrimitive.isString)
                }
                SearchItem.Playlist(gson.fromJson(data, OnlinePlaylist::class.java), item.get("topResult")?.asBoolean == true)
            }
            else -> error("Unknown cached search item")
        }
    }

    private fun prune(newest: File) {
        val files = directory.listFiles { file -> file.extension == "json" }
            ?.sortedWith(compareByDescending<File> { it == newest }.thenByDescending { it.lastModified() }).orEmpty()
        var bytes = 0L
        files.forEachIndexed { index, file ->
            bytes += file.length()
            if (index >= MAX_ENTRIES || bytes > MAX_TOTAL_BYTES) file.delete()
        }
    }

    companion object {
        const val DIRECTORY_NAME = "search_results_v1"
        private data class DirectoryGeneration(val epoch: Long = 0L, val purging: Boolean = false)
        private val generations = ConcurrentHashMap<String, AtomicReference<DirectoryGeneration>>()
        private val fileLock = Any()
        private val diskScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        private val gson = com.lumen.audio.util.SharedJson.gson
        private const val VERSION = 1
        private const val MAX_ITEMS = 100
        private const val MAX_ENTRY_BYTES = 256 * 1024
        private const val MAX_TOTAL_BYTES = 2 * 1024 * 1024
        private const val MAX_ENTRIES = 24

        private fun generationFor(directory: File): AtomicReference<DirectoryGeneration> =
            generations.getOrPut(directory.absoluteFile.normalize().path) { AtomicReference(DirectoryGeneration()) }

        /** Invalidate immediately; delete on the disk lane without blocking logout on storage. */
        fun purgeDirectory(directory: File): Deferred<Unit> {
            val generation = generationFor(directory)
            val invalidated = generation.updateAndGet { DirectoryGeneration(it.epoch + 1L, purging = true) }
            return diskScope.async {
                synchronized(fileLock) {
                    // Existing operations finish before deletion; queued and late old-store writes
                    // fail their epoch check. Fresh stores cannot read during the pending purge.
                    if (directory.exists() && !directory.deleteRecursively()) {
                        throw IOException("Unable to delete search result cache")
                    }
                    generation.updateAndGet { current ->
                        if (current.epoch == invalidated.epoch) current.copy(purging = false) else current
                    }
                    Unit
                }
            }
        }
    }
}

private fun digest(value: String): String {
    val hex = "0123456789abcdef"
    val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return buildString(bytes.size * 2) {
        bytes.forEach { byte ->
            val value = byte.toInt() and 0xff
            append(hex[value ushr 4]); append(hex[value and 15])
        }
    }
}
