package com.lumen.audio.data.lyrics.providers

import com.lumen.audio.data.lyrics.SyncLrcResponse
import com.lumen.audio.data.lyrics.SyncLrcApi
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.data.lyrics.TrackMetadata

/**
 * Remote lyrics provider backed by the SyncLRC API (api.synclrc.dev).
 * Prioritized above LrcLib because it can return karaoke (word-by-word)
 * Enhanced LRC lyrics which give a much richer playback experience.
 *
 * Flow:
 *  1. Query the API with track + artist (+ optional album / duration).
 *  2. If karaoke field is present → use it as syncedLyrics and flag isWordByWord.
 *  3. Else fall back to the standard synced field.
 *  4. Plain text is always kept as a secondary fallback.
 */
class SyncLrcProvider(private val api: SyncLrcApi, private val mirror: SyncLrcApi? = null) : LyricsProvider {

    companion object {
        /** Regex that matches Enhanced LRC word-level timestamps like <00:27.60> */
        private val KARAOKE_WORD_PATTERN = Regex("""<\d+:\d{2}[.:]\d+>""")
    }

    override fun getName(): String = "SyncLRC"

    // Priority 1 — same tier as LrcLib so they race in parallel,
    // but isBetterResult() in ProviderRouter will always prefer
    // word-by-word over plain synced, so karaoke wins automatically.
    override fun getPriority(): Int = 1

    override fun search(track: TrackMetadata): LyricsResult? {
        val title = track.cleanedTitle.trim()
        val artist = track.cleanedArtist.trim()
        if (title.isEmpty() || artist.isEmpty()) return null
        val exact = Query(title, artist, track.album.takeIf { it.isNotBlank() },
            (track.durationMs / 1000).takeIf { it > 0 }?.toInt())
        val simple = title.replace(Regex("""\s*(?:\([^)]*\)|\[[^]]*])"""), "").trim()
        val primary = artist.split(Regex("""(?i)[,&]|\b(?:feat(?:uring)?|ft)\.?\s"""), limit = 2).first().trim()
        val queries = linkedSetOf(exact.copy(type = "karaoke"), exact, Query(title, artist))
        if (simple.isNotEmpty() && primary.isNotEmpty()) queries += Query(simple, primary)
        for (endpoint in listOfNotNull(api, mirror)) {
            for (query in queries) {
                if (Thread.currentThread().isInterrupted) return null
                val response = try {
                    endpoint.getLyrics(query.title, query.artist, query.album, query.seconds, query.type).execute()
                } catch (_: java.io.IOException) {
                    break
                } catch (_: com.google.gson.JsonParseException) {
                    continue
                }
                if (!response.isSuccessful) {
                    response.errorBody()?.close()
                    if (response.code() == 429 || response.code() == 401 || response.code() == 403) return null
                    if (response.code() >= 500) break
                    continue
                }
                val result = parse(response.body() ?: continue, track)
                if (result.hasLyrics() || result.isInstrumental) return result
            }
        }
        return null
    }

    private data class Query(val title: String, val artist: String, val album: String? = null,
        val seconds: Int? = null, val type: String? = null)

    private fun parse(body: SyncLrcResponse, track: TrackMetadata): LyricsResult {
        val result = LyricsResult(providerName = getName(), matchedTitle = body.track ?: track.cleanedTitle,
            matchedArtist = body.artist ?: track.cleanedArtist,
            matchedDuration = body.duration?.toFloat() ?: (track.durationMs / 1000f),
            isInstrumental = body.instrumental == true)
        if (result.isInstrumental) return result
        val timed = body.karaoke?.takeIf(KARAOKE_WORD_PATTERN::containsMatchIn) ?: body.synced
        if (!timed.isNullOrBlank()) result.setSyncedLyrics(timed)
        result.plainLyrics = body.plain?.takeIf { it.isNotBlank() }
        return result
    }
}
