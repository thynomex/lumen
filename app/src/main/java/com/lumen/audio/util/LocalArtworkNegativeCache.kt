package com.lumen.audio.util

import java.io.File

internal object LocalArtworkDiskBuckets {
    val ALL = intArrayOf(256, 512, 1024)

    fun bucketFor(maxDimPx: Int): Int = when {
        maxDimPx <= 256 -> 256
        maxDimPx <= 512 -> 512
        else -> 1024
    }

    fun cacheKey(baseCacheKey: String, bucket: Int): String = "$baseCacheKey:d$bucket"
}

/**
 * Bounded persistent negative-hit cache for local audio files known to have no artwork.
 * Keys include `(uri, filePath, version, revision)` so edited or replaced files miss automatically.
 */
internal class LocalArtworkNegativeCache(
    private val backingFile: File,
    private val maxEntries: Int = 4096
) {
    private val lock = Any()
    private val entries = LinkedHashSet<String>()
    private var loaded = false
    private var dirty = false

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!backingFile.isFile) return
        try {
            backingFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) entries.add(trimmed)
                }
            }
            trimToCapacityLocked()
        } catch (_: Exception) {
            entries.clear()
        }
    }

    private fun trimToCapacityLocked() {
        if (entries.size <= maxEntries) return
        val iterator = entries.iterator()
        while (entries.size > maxEntries && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    fun contains(key: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        entries.contains(key)
    }

    /** Returns true if the cache changed and should be flushed to disk. */
    fun markMissing(key: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        if (!entries.add(key)) return@synchronized false
        trimToCapacityLocked()
        dirty = true
        true
    }

    /** Removes all cached negative entries starting with [prefix]. Returns true if any were removed. */
    fun removeByPrefix(prefix: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        val removed = entries.removeAll { it.startsWith(prefix) }
        if (removed) dirty = true
        removed
    }

    fun clear() {
        synchronized(lock) {
            loaded = true
            entries.clear()
            dirty = false
        }
        try {
            backingFile.delete()
        } catch (_: Exception) {
        }
    }

    fun flush() {
        val snapshot: List<String> = synchronized(lock) {
            if (!dirty) return
            dirty = false
            entries.toList()
        }
        try {
            backingFile.parentFile?.mkdirs()
            val temp = File(backingFile.parentFile, "${backingFile.name}.tmp")
            temp.bufferedWriter(Charsets.UTF_8).use { writer ->
                for (key in snapshot) {
                    writer.write(key)
                    writer.newLine()
                }
            }
            if (!temp.renameTo(backingFile)) {
                temp.copyTo(backingFile, overwrite = true)
                temp.delete()
            }
        } catch (_: Exception) {
            synchronized(lock) { dirty = true }
        }
    }
}
