package com.lumen.audio.data.innertube

import com.google.gson.JsonElement
import com.lumen.audio.model.ArtistCredit
import java.util.Locale

/** InnerTube serves the same text either as runs, simpleText, or a string. */
internal fun JsonElement?.textValue(): String? {
    if (this == null || isJsonNull) return null
    if (isJsonPrimitive) return asString.trim().takeIf(String::isNotEmpty)
    val runs = path("runs")?.takeIf { it.isJsonArray }?.asJsonArray
    return runs?.joinToString("") { it.path("text")?.takeIf(JsonElement::isJsonPrimitive)?.asString.orEmpty() }
        ?.trim()?.takeIf(String::isNotEmpty) ?: path("simpleText")?.takeIf(JsonElement::isJsonPrimitive)?.textValue()
}

internal fun JsonElement.flexColumnTexts(): List<JsonElement?> =
    path("flexColumns")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.map { it.path("musicResponsiveListItemFlexColumnRenderer.text") }.orEmpty()

internal fun List<OnlineArtistRef>.creditText(): String = joinToString(", ") { it.name }

internal object MusicByline {
    private const val browse = "navigationEndpoint.browseEndpoint"
    private val typeLabels = setOf("song", "track", "music video", "video", "single", "ep", "album", "compilation", "playlist", "podcast")
    private val possibleCollaboration = Regex("""(?:,\s+|\s+(?:&|and|feat\.?|ft\.?)\s+)""", RegexOption.IGNORE_CASE)
    private val separators = Regex("[•·]")
    private val artistSeparators = setOf(",", "&", "and", "feat", "feat.", "ft.", "ft")
    private val statistic = Regex(
        """(?:\d+:)?\d+:\d{2}|(?:19|20)\d{2}|[\d.,]+\s*[KMB]?\s*(?:(?:monthly )?(?:plays|views|listeners|subscribers|audience)|songs?|tracks?|minutes?)""",
        RegexOption.IGNORE_CASE
    )
    private data class LinkedArtist(val artist: OnlineArtistRef, val musicPage: Boolean)

    fun performer(value: String?): String? = ArtistCredit.known(value)?.takeUnless {
        it.equals("Various Artists", true) || it.equals("Various", true)
    }

    fun singleAlbumPerformer(artists: List<OnlineArtistRef>): OnlineArtistRef? = artists.singleOrNull()?.takeIf {
        performer(it.name) != null && (it.id != null || !possibleCollaboration.containsMatchIn(it.name))
    }

    fun from(renderer: JsonElement, track: Boolean = false): List<OnlineArtistRef> {
        val columns = renderer.flexColumnTexts()
        val fields = listOf("straplineTextOne", "longBylineText", "shortBylineText", "bylineText", "subtitle")
            .map { renderer.path(it) }
        // Other columns can hold linked credits, but their plain text may be a title or album.
        return parse(fields, columns, track)
    }

    private fun linkedArtists(field: JsonElement?): List<LinkedArtist> =
        field.path("runs")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { run ->
            val endpoint = run.path(browse) ?: return@mapNotNull null
            val type = endpoint.path("browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType").textValue()
            val id = endpoint.path("browseId").textValue()
            val isArtist = type == "MUSIC_PAGE_TYPE_ARTIST"
            if (!isArtist && type != "MUSIC_PAGE_TYPE_USER_CHANNEL" &&
                !(type == null && id?.startsWith("UC") == true)) return@mapNotNull null
            ArtistCredit.known(run.path("text").textValue())?.let { LinkedArtist(OnlineArtistRef(it, id), isArtist) }
        }.orEmpty()

    fun parse(fields: List<JsonElement?>, columns: List<JsonElement?> = emptyList(), track: Boolean = false): List<OnlineArtistRef> {
        // Short and long bylines can describe a different uploader and performer. Choose one credit.
        val groups = (fields.map(::linkedArtists) + listOf(columns.flatMap(::linkedArtists))).map { group ->
            if (track) group.filter { performer(it.artist.name) != null } else group
        }
        val linked = groups.firstOrNull { group -> group.any { it.musicPage } } ?: groups.firstOrNull { it.isNotEmpty() }
        if (linked != null) return linked.map { it.artist }.distinctBy { it.name.lowercase(Locale.ROOT) }
        for (field in fields + listOf(columns.getOrNull(1))) {
            val runs = field.path("runs")?.takeIf { it.isJsonArray }?.asJsonArray
            val raw = runs?.joinToString("") { run ->
                val text = run.path("text")?.takeIf(JsonElement::isJsonPrimitive)?.asString.orEmpty()
                when {
                    run.path("navigationEndpoint") != null -> "•"
                    text.trim().lowercase(Locale.ROOT) in artistSeparators -> "\u001f"
                    else -> text
                }
            }?.trim()?.takeIf(String::isNotEmpty) ?: field.textValue() ?: continue
            val credit = raw.split(separators).map(String::trim).firstOrNull {
                it.isNotEmpty() && it.lowercase(Locale.ROOT) !in typeLabels && !statistic.matches(it) && it != "-"
            } ?: continue
            val names = credit.split('\u001f').mapNotNull { if (track) performer(it) else ArtistCredit.known(it) }
            if (names.isNotEmpty()) return names.map { OnlineArtistRef(it) }
        }
        return emptyList()
    }
}
