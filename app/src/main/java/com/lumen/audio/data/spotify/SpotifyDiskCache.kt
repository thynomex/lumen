package com.lumen.audio.data.spotify

import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

@Keep
data class SpotifyCacheEntry(
    @SerializedName("payload") val payload: JsonElement,
    @SerializedName("savedAtMs") val savedAtMs: Long,
    @SerializedName("etag") val etag: String? = null,
) {
    fun isFresh(nowMs: Long, ttlMs: Long): Boolean = nowMs >= savedAtMs && nowMs - savedAtMs < ttlMs
}

class SpotifyDiskCache(
    cacheDir: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val directory = File(cacheDir, "spotify_cache")
    private val memory = object : LinkedHashMap<String, SpotifyCacheEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpotifyCacheEntry>?): Boolean = size > 32
    }
    private val keyLocks = Array(16) { Mutex() }
    private val pruneLock = Mutex()
    private val writesSincePrune = java.util.concurrent.atomic.AtomicInteger(0)
    private val gson = com.lumen.audio.util.SharedJson.gson

    private fun lockFor(key: String): Mutex = keyLocks[(key.hashCode() and Int.MAX_VALUE) % keyLocks.size]

    fun peek(key: String): SpotifyCacheEntry? = synchronized(memory) { memory[key] }

    suspend fun read(key: String): SpotifyCacheEntry? {
        peek(key)?.let { return it }
        return withContext(dispatcher) {
            lockFor(key).withLock {
                peek(key)?.let { return@withLock it }
                val file = fileFor(key)
                val entry = try {
                    if (!file.isFile || file.length() > 8 * 1024 * 1024) null else {
                        val root = SpotifyJson.parse(file.readText())?.takeIf { it.isJsonObject }?.asJsonObject
                        val payload = root?.get("payload")?.takeUnless { it.isJsonNull }
                        val savedAt = root?.get("savedAtMs")?.asLong
                        if (payload == null || savedAt == null || savedAt < 0) null else SpotifyCacheEntry(
                            payload, savedAt, root.get("etag")?.takeUnless { it.isJsonNull }?.asString,
                        )
                    }
                } catch (_: Exception) { null }
                if (entry != null) synchronized(memory) { memory[key] = entry }
                entry
            }
        }
    }

    suspend fun write(key: String, payload: JsonElement, etag: String? = null): SpotifyCacheEntry = withContext(dispatcher) {
        val entry = lockFor(key).withLock {
            val created = SpotifyCacheEntry(payload, clock(), etag)
            SpotifyAtomicFiles.write(fileFor(key), gson.toJson(created).toByteArray(Charsets.UTF_8))
            synchronized(memory) { memory[key] = created }
            created
        }
        if (writesSincePrune.incrementAndGet() >= 8) {
            pruneLock.withLock {
                if (writesSincePrune.getAndSet(0) >= 8) prune()
            }
        }
        entry
    }

    suspend fun clear() = withContext(dispatcher) {
        pruneLock.withLock {
            suspend fun clearFrom(index: Int) {
                if (index == keyLocks.size) {
                    synchronized(memory) { memory.clear() }
                    writesSincePrune.set(0)
                    directory.listFiles()?.filter { it.isFile && (it.extension == "json" || it.extension == "tmp") }
                        ?.forEach { if (!it.delete() && it.exists()) throw java.io.IOException("Cannot clear Spotify cache") }
                } else {
                    keyLocks[index].withLock { clearFrom(index + 1) }
                }
            }
            clearFrom(0)
        }
    }

    private fun fileFor(key: String): File {
        val bytes = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = HEX[v ushr 4]
            chars[i * 2 + 1] = HEX[v and 0x0F]
        }
        return File(directory, "${String(chars)}.json")
    }

    private fun prune() {
        val files = directory.listFiles { f -> f.isFile && f.extension == "json" } ?: return
        if (files.size <= 32) return
        files.sortedByDescending(File::lastModified).drop(32).forEach(File::delete)
    }

    companion object {
        private val HEX = "0123456789abcdef".toCharArray()
        const val HOME_TTL_MS = 5 * 60 * 1000L
        const val PLAYLISTS_TTL_MS = 10 * 60 * 1000L
        const val LIKED_TTL_MS = 5 * 60 * 1000L
    }
}
