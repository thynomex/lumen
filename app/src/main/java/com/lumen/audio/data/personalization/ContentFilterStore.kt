package com.lumen.audio.data.personalization

import android.content.Context
import android.content.SharedPreferences
import com.lumen.audio.data.innertube.HomeSection
import com.lumen.audio.data.innertube.SearchItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.Locale

data class ContentFilterState(
    val blockedArtists: Set<String> = emptySet(),
    val notInterestedIds: Set<String> = emptySet(),
    val defaultLibraryTab: String = "",
    val exploreSectionPriority: List<String> = emptyList(),
    val preferredGenres: Set<String> = emptySet(),
    val offlineOnlyMode: Boolean = false
) {
    fun allows(artist: String, songId: String?): Boolean =
        (blockedArtists.isEmpty() || normalizeArtist(artist) !in blockedArtists) && songId !in notInterestedIds
}

fun normalizeArtist(artist: String): String = artist.trim().lowercase(Locale.ROOT)

/** App-scoped observer; isolated preferences can be supplied by JVM tests. */
class ContentFilterStore(private val prefs: SharedPreferences) {
    private val mutableState = MutableStateFlow(readState())
    val state = mutableState.asStateFlow()
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in KEYS) synchronized(this) { mutableState.value = readState() }
    }
    init { prefs.registerOnSharedPreferenceChangeListener(listener) }

    private fun strings(key: String): Set<String> = prefs.getStringSet(key, emptySet()).orEmpty()
    private fun frozen(values: Collection<String>): Set<String> = Collections.unmodifiableSet(HashSet(values))
    private fun readState() = ContentFilterState(
        blockedArtists = frozen(strings("blocked_artists").map(::normalizeArtist).filter(String::isNotEmpty)),
        notInterestedIds = frozen(strings("not_interested_ids")),
        defaultLibraryTab = prefs.getString("default_library_tab", "").orEmpty().takeIf { it in LIBRARY_TABS } ?: "",
        exploreSectionPriority = Collections.unmodifiableList(prefs.getString("explore_section_priority", "").orEmpty().takeUnless { it == "spotify" || it == "yt" }.orEmpty().split('\n').filter(String::isNotBlank).distinct()),
        preferredGenres = frozen(strings("preferred_genres").map(::normalizeArtist)),
        offlineOnlyMode = prefs.getBoolean("offline_only_mode", false)
    )
    @Synchronized private fun edit(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
        mutableState.value = readState()
    }
    @Synchronized fun blockArtist(artist: String) {
        val key = normalizeArtist(artist)
        if (key.isNotEmpty()) edit { putStringSet("blocked_artists", state.value.blockedArtists + key) }
    }
    @Synchronized fun unblockArtist(artist: String) = edit { putStringSet("blocked_artists", state.value.blockedArtists - normalizeArtist(artist)) }
    @Synchronized fun markNotInterested(songId: String) {
        if (songId.isNotBlank()) edit { putStringSet("not_interested_ids", state.value.notInterestedIds + songId) }
    }
    fun clearNotInterested() = edit { remove("not_interested_ids") }
    fun setDefaultLibraryTab(tab: String) {
        require(tab in LIBRARY_TABS) { "Unsupported library tab: $tab" }
        edit { putString("default_library_tab", tab) }
    }
    fun setExploreSectionPriority(order: List<String>) = edit {
        putString("explore_section_priority", order.map(String::trim).filter { it.isNotEmpty() && '\n' !in it }.distinct().joinToString("\n"))
    }
    @Synchronized fun togglePreferredGenre(genre: String) {
        val key = normalizeArtist(genre)
        if (key.isEmpty()) return
        val genres = state.value.preferredGenres
        edit { putStringSet("preferred_genres", if (key in genres) genres - key else genres + key) }
    }
    fun setOfflineOnlyMode(enabled: Boolean) = edit { putBoolean("offline_only_mode", enabled) }

    companion object {
        val LIBRARY_TABS = setOf("", "Playlists", "Spotify", "Recap", "Podcasts", "Songs", "Albums", "Artists", "Device Files")
        private val KEYS = setOf("blocked_artists", "not_interested_ids", "default_library_tab", "explore_section_priority", "preferred_genres", "offline_only_mode")
        @Volatile private var instance: ContentFilterStore? = null
        fun getInstance(context: Context): ContentFilterStore = instance ?: synchronized(this) {
            instance ?: ContentFilterStore(context.applicationContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)).also { instance = it }
        }
        fun <T> filterSongs(songs: List<T>, state: ContentFilterState, artist: (T) -> String, songId: (T) -> String?): List<T> =
            if (state.blockedArtists.isEmpty() && state.notInterestedIds.isEmpty()) songs
            else songs.filter { state.allows(artist(it), songId(it)) }

        /** Stable bucket ordering takes O(sections + configured priorities). */
        fun reorderHomeSections(sections: List<HomeSection>, order: List<String>): List<HomeSection> {
            if (order.isEmpty()) return sections
            val buckets = sections.groupBy { it.title }
            val selected = HashSet<String>()
            return buildList {
                order.forEach { title -> if (selected.add(title)) addAll(buckets[title].orEmpty()) }
                sections.forEach { if (it.title !in selected) add(it) }
            }
        }
        fun filterHomeSections(sections: List<HomeSection>, state: ContentFilterState): List<HomeSection> =
            reorderHomeSections(sections.mapNotNull { section ->
                val items = section.items.filter { it !is SearchItem.Song || state.allows(it.song.artist, it.song.videoId) }
                if (items.isEmpty()) null else if (items.size == section.items.size) section else section.copy(items = items)
            }, state.exploreSectionPriority)
    }
}
