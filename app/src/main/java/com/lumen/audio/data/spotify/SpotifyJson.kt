package com.lumen.audio.data.spotify

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.lumen.audio.model.ArtistCredit

@androidx.annotation.Keep
data class SpotifyPage<T>(
    @com.google.gson.annotations.SerializedName("items") val items: List<T>,
    @com.google.gson.annotations.SerializedName("next") val next: String?,
    @com.google.gson.annotations.SerializedName("total") val total: Int = 0,
    @com.google.gson.annotations.SerializedName("rawCount") val rawCount: Int = items.size,
)

object SpotifyJson {
    fun parse(text: String): JsonElement? = try {
        JsonParser.parseString(text)
    } catch (_: Exception) { null }

    fun profile(root: JsonElement?): SpotifyProfile? {
        val raw = root.obj() ?: return null
        val pathfinderProfile = raw.get("data").obj()?.get("me").obj()?.get("profile").obj()
        val value = pathfinderProfile ?: raw
        val id = value.text("id")
            ?: value.text("uri")?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
            ?: return null
        return SpotifyProfile(
            id,
            value.text("display_name") ?: value.text("name") ?: value.text("accountName") ?: id,
            image(value) ?: value.text("accountAvatarUrl"),
        )
    }

    fun track(root: JsonElement?): SpotifyTrack? = parseTrack(root, allowMissingTitle = false)

    private fun parseTrack(root: JsonElement?, allowMissingTitle: Boolean): SpotifyTrack? {
        val node = root.obj() ?: return null
        val rawTrack = when {
            node.has("track") -> node.get("track").obj() ?: return null
            node.has("itemV2") -> node.getAsJsonObjectSafe("itemV2")?.get("data").obj() ?: return null
            else -> node
        }
        val value = rawTrack.get("data").obj() ?: rawTrack
        if (value.get("is_local")?.bool() == true || value.get("is_playable")?.bool() == false) return null
        val uri = value.text("uri") ?: rawTrack.text("_uri") ?: rawTrack.text("uri") ?: node.text("_uri")
        val id = value.text("id") ?: uri?.takeIf { it.startsWith("spotify:track:") }?.substringAfterLast(':') ?: return null
        val title = value.text("name") ?: value.text("title") ?: if (allowMissingTitle) "" else return null
        val artist = value.trackArtist() ?: rawTrack.takeUnless { it === value }?.trackArtist()
        val album = value.get("album").obj() ?: value.get("albumOfTrack").obj()
        val duration = value.get("duration_ms").long() ?: value.get("durationMs").long()
            ?: value.get("duration").obj()?.get("totalMilliseconds").long()
            ?: value.get("trackDuration").obj()?.get("totalMilliseconds").long() ?: 0
        return SpotifyTrack(id, title, artist.orEmpty(), duration.coerceAtLeast(0),
            image(album) ?: image(value) ?: value.text("imageUrl"),
            album?.text("name") ?: value.text("albumName"),
            value.get("external_ids").obj()?.text("isrc") ?: value.text("isrc"))
    }

    private fun JsonObject.trackArtist(): String? =
        artistNames(get("artists")) ?: artistNames(get("artist")) ?: artistNames(get("firstArtist"))

    private fun artistNames(field: JsonElement?): String? {
        if (field == null || field.isJsonNull) return null
        val items = field.obj()?.get("items") ?: field
        val entries = if (items.isJsonArray) items.asJsonArray.toList() else listOf(items)
        return entries.mapNotNull { entry ->
            if (entry.isJsonPrimitive && entry.asJsonPrimitive.isString) return@mapNotNull ArtistCredit.known(entry.asString)
            val artist = entry.obj() ?: return@mapNotNull null
            val data = artist.get("data").obj() ?: artist
            ArtistCredit.known(data.get("profile").obj()?.text("name")) ?: ArtistCredit.known(data.text("name"))
        }.distinct().joinToString(", ").ifEmpty { null }
    }

    private fun mergeTrack(first: SpotifyTrack, other: SpotifyTrack): SpotifyTrack {
        val artist = ArtistCredit.known(first.artist)
        val otherArtist = ArtistCredit.known(other.artist)
        return first.copy(
            title = first.title.takeUnless { it.isBlank() || it.equals("Unknown Title", true) }
                ?: other.title.ifBlank { first.title },
            artist = when {
                artist == null -> otherArtist.orEmpty()
                otherArtist?.startsWith("$artist, ", ignoreCase = true) == true -> otherArtist
                else -> artist
            },
            durationMs = first.durationMs.takeIf { it > 0 } ?: other.durationMs,
            imageUrl = first.imageUrl ?: other.imageUrl,
            albumName = first.albumName ?: other.albumName,
            isrc = first.isrc ?: other.isrc,
        )
    }

    fun playlist(root: JsonElement?): SpotifyPlaylist? {
        val raw = root.obj() ?: return null
        val unwrapped = raw.get("data").obj()?.get("playlistV2").obj()
            ?: raw.get("item").obj()?.get("data").obj()
            ?: raw.get("data").obj()?.takeIf { it.has("uri") || it.has("name") }
            ?: raw
        val uri = unwrapped.text("uri") ?: raw.text("_uri") ?: raw.text("uri")
        val id = unwrapped.text("id") ?: uri?.takeIf { it.startsWith("spotify:playlist:") }?.substringAfterLast(':') ?: return null
        val name = unwrapped.text("name") ?: return null
        val owner = unwrapped.get("owner").obj()?.let { it.text("display_name") ?: it.text("name") ?: it.text("id") }
            ?: unwrapped.get("ownerV2").obj()?.get("data").obj()?.let { it.text("name") ?: it.text("username") }
            ?: unwrapped.text("ownerName")
        val count = unwrapped.get("tracks").obj()?.get("total").long()
            ?: unwrapped.get("content").obj()?.get("totalCount").long()
            ?: unwrapped.get("trackCount").long() ?: 0
        return SpotifyPlaylist(
            id,
            name,
            image(unwrapped) ?: unwrapped.text("imageUrl"),
            owner,
            unwrapped.text("description") ?: "",
            count.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
        )
    }

    fun tracks(root: JsonElement?): SpotifyPage<SpotifyTrack> {
        val obj = root.obj()
        val pathfinderContainer = obj?.get("data").obj()?.get("me").obj()?.get("library").obj()?.get("tracks").obj()
            ?: obj?.get("data").obj()?.get("playlistV2").obj()?.get("content").obj()
        return page(pathfinderContainer ?: root, ::track)
    }

    fun playlists(root: JsonElement?): SpotifyPage<SpotifyPlaylist> {
        val obj = root.obj()
        val pathfinderContainer = obj?.get("data").obj()?.get("me").obj()?.get("libraryV3").obj()
        return page(pathfinderContainer ?: root, ::playlist)
    }

    fun home(root: JsonElement?): List<SpotifyHomeSection> {
        val sections = LinkedHashMap<String, SpotifyHomeSection>()
        val tracksById = HashMap<String, SpotifyTrack>()
        walk(root) { node ->
            val title = node.text("title")
                ?: node.get("data").obj()?.get("title").obj()?.let { it.text("transformedLabel") ?: it.text("text") }
                ?: node.get("title").obj()?.let { it.text("transformedLabel") ?: it.text("text") }
            if (title != null) {
                val container = node.get("sectionItems") ?: node.get("items") ?: node.get("tracks") ?: node.get("playlists")
                if (container != null) {
                    val foundTracks = LinkedHashMap<String, SpotifyTrack>()
                    val foundPlaylists = LinkedHashMap<String, SpotifyPlaylist>()
                    fun collect(content: JsonElement?) {
                        walk(content) { entry ->
                            val uri = entry.text("uri") ?: entry.text("_uri").orEmpty()
                            val type = entry.text("__typename").orEmpty()
                            when {
                                uri.startsWith("spotify:track:") || type == "Track" || entry.has("duration_ms") || entry.has("durationMs") ->
                                    parseTrack(entry, allowMissingTitle = true)?.let { track ->
                                        tracksById[track.id] = tracksById[track.id]?.let { mergeTrack(it, track) } ?: track
                                        foundTracks[track.id] = track
                                    }
                                uri.startsWith("spotify:playlist:") || type == "Playlist" || entry.has("owner") || entry.has("ownerV2") || entry.has("trackCount") ->
                                    playlist(entry)?.let { foundPlaylists[it.id] = it }
                            }
                        }
                    }
                    collect(container)
                    if (node.has("playlists") && container !== node.get("playlists")) collect(node.get("playlists"))
                    if (node.has("tracks") && container !== node.get("tracks")) collect(node.get("tracks"))
                    if (foundTracks.isNotEmpty() || foundPlaylists.isNotEmpty()) {
                        val id = node.text("id") ?: node.text("uri") ?: "section-${sections.size}-${title.hashCode()}"
                        sections[id] = SpotifyHomeSection(id, title, foundPlaylists.values.toList(), foundTracks.values.toList())
                    }
                }
            }
        }
        return sections.values.mapNotNull { section ->
            val tracks = section.tracks.map { tracksById.getValue(it.id) }.filter { it.title.isNotBlank() }
            section.copy(tracks = tracks).takeIf { tracks.isNotEmpty() || it.playlists.isNotEmpty() }
        }
    }

    private fun <T> page(root: JsonElement?, convert: (JsonElement?) -> T?): SpotifyPage<T> {
        val value = root.obj()
        val entries = if (root?.isJsonArray == true) root.elements() else value?.get("items").elements()
        val total = value?.get("total").long()
            ?: value?.get("totalCount").long()
            ?: entries.size.toLong()
        return SpotifyPage(
            items = entries.mapNotNull(convert),
            next = value?.text("next"),
            total = total.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
            rawCount = entries.size,
        )
    }

    private fun image(value: JsonObject?): String? {
        val images = value?.get("images")
        val nodes = if (images?.isJsonArray == true) images.elements() else images.obj()?.get("items").elements()
        return nodes.firstNotNullOfOrNull { entry ->
            entry.obj()?.text("url") ?: entry.obj()?.get("sources").elements().firstNotNullOfOrNull { it.obj()?.text("url") }
        } ?: value?.get("coverArt").obj()?.get("sources").elements().firstNotNullOfOrNull { it.obj()?.text("url") }
            ?: value?.get("avatar").obj()?.get("sources").elements().firstNotNullOfOrNull { it.obj()?.text("url") }
    }

    private fun walk(root: JsonElement?, visit: (JsonObject) -> Unit) {
        if (root == null) return
        val pending = ArrayDeque<Pair<JsonElement, Int>>()
        pending.add(root to 0)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < 20_000) {
            val (value, depth) = pending.removeLast()
            if (depth > 24) continue
            when {
                value.isJsonObject -> {
                    visit(value.asJsonObject)
                    value.asJsonObject.entrySet().take(256).asReversed().forEach { pending.add(it.value to depth + 1) }
                }
                value.isJsonArray -> value.asJsonArray.take(1000).asReversed().forEach { pending.add(it to depth + 1) }
            }
        }
    }

    internal fun JsonElement?.obj(): JsonObject? = this?.takeIf { it.isJsonObject }?.asJsonObject
    internal fun JsonObject.text(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
        ?.asString?.takeIf { it.isNotBlank() }
    private fun JsonObject.getAsJsonObjectSafe(name: String): JsonObject? = get(name).obj()
    private fun JsonElement?.elements(): List<JsonElement> = this?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
    private fun JsonElement?.long(): Long? = try { this?.takeIf { it.isJsonPrimitive }?.asLong } catch (_: Exception) { null }
    private fun JsonElement?.bool(): Boolean? = this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
}
