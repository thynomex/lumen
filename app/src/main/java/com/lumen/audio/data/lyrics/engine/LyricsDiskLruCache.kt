package com.lumen.audio.data.lyrics.engine

import androidx.annotation.Keep
import com.lumen.audio.data.lyrics.LyricsResult
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** Accessed only by LyricsCacheManager's IO executor. No Android dependencies. */
internal class LyricsDiskLruCache(
    private val directory: File,
    private val maxBytes: Long = 12L * 1024 * 1024,
    internal val maxEntryBytes: Int = 512 * 1024,
    private val maxEntries: Int = 256,
    private val now: () -> Long = System::currentTimeMillis
) {
    @Keep
    internal data class Entry(
        @field:SerializedName("key") val key: String,
        @field:SerializedName("result") val result: LyricsResult?,
        @field:SerializedName("negativeUntil") val negativeUntil: Long = 0L
    )

    private val gson = com.lumen.audio.util.SharedJson.gson
    private var initialized = false
    private var lastAccess = 0L
    private val entrySizes = LinkedHashMap<String, Long>()
    private var totalBytes = 0L

    init {
        require(maxBytes > 0 && maxEntryBytes > 0 && maxEntries > 0)
    }

    private fun initialize() {
        if (initialized && directory.isDirectory) return
        check(directory.isDirectory || directory.mkdirs())
        entrySizes.clear()
        totalBytes = 0L
        directory.listFiles().orEmpty().forEach { file ->
            when {
                file.name.endsWith(".tmp") -> file.delete()
                file.name.endsWith(".bak") -> {
                    val original = File(directory, file.name.removeSuffix(".bak"))
                    if (original.exists()) file.delete() else file.renameTo(original)
                }
            }
        }
        directory.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }.forEach { file ->
            if (file.length() in 1..maxEntryBytes.toLong()) {
                entrySizes[file.name] = file.length()
                totalBytes += file.length()
                lastAccess = maxOf(lastAccess, file.lastModified())
            } else file.delete()
        }
        initialized = true
        trim()
    }

    internal fun fileFor(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val name = hash.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        return File(directory, name + ".json")
    }

    fun get(key: String): Entry? = runCatching {
        initialize()
        val file = fileFor(key)
        if (!file.isFile) return null
        if (file.length() !in 1..maxEntryBytes.toLong()) {
            deleteTracked(file)
            return null
        }
        try {
            // A bounded read also tolerates a corrupt file that changes size after length().
            val length = file.length().toInt()
            val bytes = ByteArray(length)
            file.inputStream().use { input ->
                var offset = 0
                while (offset < bytes.size) {
                    val read = input.read(bytes, offset, bytes.size - offset)
                    if (read < 0) break
                    offset += read
                }
                check(offset == bytes.size)
            }
            val entry = gson.fromJson(String(bytes, Charsets.UTF_8), Entry::class.java)
            check(entry != null && entry.key == key)
            check(entry.result?.let { it.hasLyrics() || it.isInstrumental } == true || entry.negativeUntil > now())
            touch(file)
            entry
        } catch (_: Exception) {
            deleteTracked(file)
            null
        }
    }.getOrNull()

    fun put(entry: Entry): Boolean = runCatching {
        initialize()
        if ((entry.result?.syncedLyrics?.length ?: 0).toLong() +
            (entry.result?.plainLyrics?.length ?: 0) > maxEntryBytes) {
            remove(entry.key)
            return false
        }
        val bytes = gson.toJson(entry).toByteArray(Charsets.UTF_8)
        if (bytes.size > maxEntryBytes || bytes.size > maxBytes) {
            remove(entry.key)
            return false
        }
        val target = fileFor(entry.key)
        val temporary = File.createTempFile("lyrics-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            // renameTo replaces atomically on Android. The backup supports platforms which
            // cannot replace an existing file and is recovered after an interrupted write.
            if (!temporary.renameTo(target)) {
                val backup = File(directory, target.name + ".bak")
                check(!target.exists() || target.renameTo(backup))
                if (!temporary.renameTo(target)) {
                    backup.renameTo(target)
                    error("Could not commit lyrics cache entry")
                }
                backup.delete()
            }
            val oldSize = entrySizes.put(target.name, bytes.size.toLong()) ?: 0L
            totalBytes += bytes.size - oldSize
            touch(target)
            trim()
            true
        } finally {
            temporary.delete()
        }
    }.getOrDefault(false)

    fun remove(key: String) {
        runCatching {
            initialize()
            val target = fileFor(key)
            deleteTracked(target)
            File(directory, target.name + ".bak").delete()
        }
    }

    private fun deleteTracked(file: File) {
        if (file.delete()) totalBytes -= entrySizes.remove(file.name) ?: 0L
        else entrySizes.remove(file.name)?.let { totalBytes -= it }
    }

    private fun touch(file: File) {
        lastAccess = maxOf(now(), lastAccess + 1)
        file.setLastModified(lastAccess)
    }

    private fun trim() {
        if (totalBytes <= maxBytes && entrySizes.size <= maxEntries) return
        val files = entrySizes.keys.map { File(directory, it) }.filter(File::isFile)
            .sortedBy { it.lastModified() }
        files.forEach { file ->
            if (totalBytes > maxBytes || entrySizes.size > maxEntries) {
                if (file.delete()) {
                    totalBytes -= entrySizes.remove(file.name) ?: 0L
                }
            }
        }
    }
}
