package com.lumen.audio.data.lastfm

import android.util.AtomicFile
import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.File

@Keep
data class LastFmCacheSnapshot(
    @SerializedName("version") val version: Int = 1,
    @SerializedName("username") val username: String,
    @SerializedName("savedAtMs") val savedAtMs: Long,
    @SerializedName("user") val user: LastFmUser? = null,
    @SerializedName("recent") val recent: List<LastFmTrack> = emptyList(),
    @SerializedName("loved") val loved: List<LastFmTrack> = emptyList(),
    @SerializedName("top") val top: Map<String, List<LastFmTrack>> = emptyMap()
)

interface LastFmCacheStorage {
    fun read(): String?
    fun write(json: String)
    fun clear()
}

class LastFmDiskCacheStorage(cacheDir: File) : LastFmCacheStorage {
    private val directory = File(cacheDir, "lastfm_cache")
    private val file = AtomicFile(File(directory, "profile.v1.json"))

    override fun read(): String? {
        if (!file.baseFile.exists()) return null
        if (file.baseFile.length() > 2_000_000) { clear(); return null }
        return file.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    override fun write(json: String) {
        check(directory.isDirectory || directory.mkdirs())
        val stream = file.startWrite()
        try {
            stream.write(json.toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (exception: Exception) {
            file.failWrite(stream)
            throw exception
        }
    }

    override fun clear() = file.delete()
}

class LastFmCache(private val storage: LastFmCacheStorage, private val gson: Gson = com.lumen.audio.util.SharedJson.gson) {
    private var memory: LastFmCacheSnapshot? = null
    private var loaded = false

    @Synchronized
    fun read(username: String): LastFmCacheSnapshot? {
        if (!loaded) {
            memory = try {
                storage.read()?.let { gson.fromJson(it, LastFmCacheSnapshot::class.java) }
                    ?.takeIf { it.version == 1 && it.username.isNotBlank() && it.recent.size <= 50 && it.loved.size <= 50 && it.top.size <= 6 && it.top.values.all { tracks -> tracks.size <= 50 } }
            } catch (_: Exception) { null }
            loaded = true
        }
        return memory?.takeIf { it.username.equals(username, ignoreCase = true) }
    }

    @Synchronized
    fun write(snapshot: LastFmCacheSnapshot) {
        val json = gson.toJson(snapshot)
        // Quick lower-bound / UTF-8 check without double-encoding on the common path.
        require(json.length <= 2_000_000 && (json.length <= 500_000 || json.toByteArray(Charsets.UTF_8).size <= 2_000_000))
        storage.write(json)
        memory = snapshot
        loaded = true
    }

    @Synchronized
    fun clear() {
        memory = null
        loaded = true
        storage.clear()
    }
}
