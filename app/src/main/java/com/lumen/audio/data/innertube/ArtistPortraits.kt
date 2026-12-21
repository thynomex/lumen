package com.lumen.audio.data.innertube

import android.content.Context
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.data.personalization.ContentFilterStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

/** Only artist results provide portraits. An album image remains a separate UI fallback. */
internal object ArtistPortraits {
    private const val LIMIT = 100
    private val locks = Array(8) { Mutex() }
    private val cacheLock = Any()
    private val creditsSeparator = Regex("""\s+(?:feat\.?|ft\.?)\s+|,\s*|\s+/\s+""", RegexOption.IGNORE_CASE)

    suspend fun resolve(context: Context, artist: String, allowNetwork: Boolean = true): String? = withContext(Dispatchers.IO) {
        val fullName = ArtistCredit.known(artist) ?: return@withContext null
        val key = fullName.lowercase(Locale.ROOT)
        val prefs = context.getSharedPreferences("artist_portraits", Context.MODE_PRIVATE)
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            val cached = prefs.getString(key, null)?.let { runCatching { JSONObject(it).optString("url") }.getOrNull() }
            if (!cached.isNullOrBlank()) return@withLock cached
            if (!allowNetwork || ContentFilterStore.getInstance(context).state.value.offlineOnlyMode) return@withLock null
            val names = listOf(fullName, fullName.split(creditsSeparator, limit = 2).first()).distinct()
            for (name in names) {
                val result = YouTubeMusic.search(name, SearchFilter.ARTISTS).getOrElse {
                    if (it is CancellationException) throw it
                    return@withLock null
                }
                val match = result.items.filterIsInstance<SearchItem.Artist>().firstOrNull { it.artist.title.trim().equals(name, true) }
                    ?.artist ?: continue
                val photo = match.thumbnailUrl?.takeIf(String::isNotBlank) ?: YouTubeMusic.artist(match.browseId)
                    .getOrElse { if (it is CancellationException) throw it else return@withLock null }.artist.thumbnailUrl
                if (photo.isNullOrBlank()) continue
                synchronized(cacheLock) {
                    val saved = prefs.all
                    val editor = prefs.edit()
                    if (saved.size >= LIMIT && key !in saved) {
                        val oldest = saved.minByOrNull { (_, entry) ->
                            runCatching { JSONObject(entry as String).optLong("time") }.getOrDefault(0)
                        }
                        oldest?.let { editor.remove(it.key) }
                    }
                    editor.putString(key, JSONObject().put("url", photo).put("time", System.currentTimeMillis()).toString()).apply()
                }
                return@withLock photo
            }
            null
        }
    }
}
