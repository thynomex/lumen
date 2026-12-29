package com.codetrio.spatialflow.util

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** One writer owns serialization, migration and atomic replacement. Callers only capture a snapshot. */
internal class AsyncSnapshotFile<T : Any>(
    private val file: File,
    private val encode: (T) -> String,
    private val decode: (String) -> T,
    private val legacy: () -> T? = { null },
    private val migrated: () -> Unit = {},
    private val onError: (Exception) -> Unit = {},
    private val debounceMs: Long = 350L,
    private val writer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "playback-persistence").apply { isDaemon = true }
    }
) {
    private val lock = Any()
    private var loaded = false
    private var snapshot: T? = null
    private var pending: ScheduledFuture<*>? = null
    private var revision = 0L

    fun save(value: T, immediate: Boolean = false) = synchronized(lock) {
        loaded = true
        snapshot = value
        val version = ++revision
        pending?.cancel(false)
        pending = writer.schedule({
            try {
                // An already-running serialization may finish, but the newer snapshot is written next.
                if (synchronized(lock) { version == revision }) {
                    writeAtomic(encode(value))
                    migrated()
                }
            } catch (error: Exception) { onError(error) }
        }, if (immediate) 0L else debounceMs, TimeUnit.MILLISECONDS)
    }

    /** Disk restoration is called from IO. Pending snapshots are visible before their debounce expires. */
    fun read(): T? {
        synchronized(lock) { if (loaded) return snapshot }
        return writer.submit<T?> {
            synchronized(lock) { if (loaded) return@submit snapshot }
            val value = try {
                val backup = File(file.path + ".bak")
                if (backup.exists()) {
                    file.delete()
                    check(backup.renameTo(file)) { "Cannot restore playback backup" }
                }
                if (file.exists()) decode(file.readText()) else null
            } catch (error: Exception) { onError(error); null }
            val restored = value ?: legacy()?.also {
                // Never remove legacy data until the replacement is durable.
                try { writeAtomic(encode(it)); migrated() } catch (error: Exception) { onError(error) }
            }
            if (value != null) migrated()
            synchronized(lock) {
                if (!loaded) { snapshot = restored; loaded = true }
                snapshot
            }
        }.get()
    }

    fun execute(action: () -> Unit) { writer.execute { try { action() } catch (error: Exception) { onError(error) } } }
    fun <R> query(action: () -> R): R = writer.submit<R> { action() }.get()

    fun clear() = synchronized(lock) {
        ++revision
        loaded = true
        snapshot = null
        pending?.cancel(false)
        pending = null
        writer.execute {
            file.delete()
            File(file.path + ".bak").delete()
            File(file.path + ".tmp").delete()
        }
    }

    internal fun awaitWrites() {
        val task = synchronized(lock) { pending }
        try { task?.get() } catch (_: java.util.concurrent.CancellationException) {}
        writer.submit {}.get()
    }

    internal fun close() { awaitWrites(); writer.shutdown() }

    private fun writeAtomic(json: String) {
        check(file.parentFile?.let { it.isDirectory || it.mkdirs() } != false)
        val temporary = File(file.path + ".tmp")
        val backup = File(file.path + ".bak")
        if (backup.exists()) {
            file.delete()
            check(backup.renameTo(file)) { "Cannot restore playback backup" }
        }
        FileOutputStream(temporary).use { output ->
            output.write(json.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        if (file.exists()) check(file.renameTo(backup)) { "Cannot back up playback snapshot" }
        if (!temporary.renameTo(file)) {
            backup.renameTo(file)
            error("Cannot replace playback snapshot")
        }
        backup.delete()
    }
}
