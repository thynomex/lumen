package com.lumen.audio.data.lastfm

import com.lumen.audio.data.db.PendingScrobbleEntity
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

object LastFmJsonParser {
    fun root(json: String): JsonObject {
        val value = try {
            JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: RuntimeException) { null }
        if (value == null) throw LastFmApiException(isTransient = true, message = "Last.fm returned an unreadable response.")
        if (value.has("error")) throw lastFmError(value.text("error").toIntOrNull())
        return value
    }

    fun session(json: String): LastFmSession {
        val session = root(json).objectOrNull("session") ?: throw lastFmError(9)
        if (session.text("name").isBlank() || session.text("key").isBlank()) throw lastFmError(9)
        return LastFmSession(session.text("name"), session.text("key"))
    }

    fun user(json: String): LastFmUser {
        val user = root(json).objectOrNull("user") ?: throw LastFmApiException(isTransient = true)
        if (user.text("name").isBlank()) throw LastFmApiException(isTransient = true)
        return LastFmUser(user.text("name"), user.text("realname"), user.artwork(), user.text("playcount").toLongOrNull() ?: 0, user.text("url"))
    }

    fun recentTracks(json: String): List<LastFmTrack> = tracks(json, "recenttracks")
    fun lovedTracks(json: String): List<LastFmTrack> = tracks(json, "lovedtracks")
    fun topTracks(json: String): List<LastFmTrack> = tracks(json, "toptracks")

    private fun tracks(json: String, container: String): List<LastFmTrack> {
        val parent = root(json).objectOrNull(container) ?: throw LastFmApiException(isTransient = true)
        return elements(parent.get("track")).mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val track = element.asJsonObject
            val name = track.text("name")
            if (name.isBlank()) return@mapNotNull null
            LastFmTrack(
                name = name,
                artist = track.text("artist"),
                album = track.text("album"),
                artworkUrl = track.artwork(),
                url = track.text("url"),
                playCount = track.text("playcount").toLongOrNull() ?: 0,
                playedAtSec = track.objectOrNull("date")?.text("uts")?.toLongOrNull(),
                isNowPlaying = track.objectOrNull("@attr")?.text("nowplaying") == "true",
                isLoved = container == "lovedtracks" || track.text("loved") in setOf("1", "true")
            )
        }
    }

    fun batch(json: String, submitted: List<PendingScrobbleEntity>): LastFmBatchResult {
        val container = root(json).objectOrNull("scrobbles")
        val receipts = elements(container?.get("scrobble"))
        if (receipts.size != submitted.size) return LastFmBatchResult(emptyList(), retryIds = submitted.map { it.id })
        val accepted = mutableListOf<Long>()
        val rejected = mutableListOf<Long>()
        val retry = mutableListOf<Long>()
        receipts.zip(submitted).forEach { (element, track) ->
            val receipt = element.takeIf { it.isJsonObject }?.asJsonObject
            val timestamp = receipt?.text("timestamp")?.toLongOrNull()
            val code = receipt?.objectOrNull("ignoredMessage")?.text("code")?.toIntOrNull()
            if (timestamp != track.timestampSec || !matches(receipt, "track", track.track) || !matches(receipt, "artist", track.artist)) {
                retry += track.id
            } else when (code) {
                0 -> accepted += track.id
                in 1..4 -> rejected += track.id
                else -> retry += track.id
            }
        }
        return LastFmBatchResult(accepted, rejected, retry)
    }

    private fun matches(receipt: JsonObject?, key: String, original: String): Boolean {
        val value = receipt?.get(key) ?: return false
        return (value.isJsonObject && value.asJsonObject.text("corrected") == "1") || receipt.text(key) == original
    }

    private fun JsonObject.artwork(): String? = elements(get("image")).asReversed()
        .firstNotNullOfOrNull { image ->
            image.takeIf { it.isJsonObject }?.asJsonObject?.text("#text")?.takeIf { it.startsWith("https://") }
        }

    private fun elements(value: JsonElement?): List<JsonElement> = when {
        value == null || value.isJsonNull -> emptyList()
        value.isJsonArray -> value.asJsonArray.toList()
        value.isJsonObject -> listOf(value)
        else -> emptyList()
    }

    private fun JsonObject.objectOrNull(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.text(key: String): String {
        val value = get(key) ?: return ""
        return when {
            value.isJsonPrimitive -> value.asString
            value.isJsonObject -> value.asJsonObject.text("#text").ifBlank { value.asJsonObject.text("name") }
            else -> ""
        }
    }
}
