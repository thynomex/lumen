package com.lumen.audio.data.personalization

import android.content.SharedPreferences
import com.lumen.audio.data.innertube.HomeSection
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.SearchItem
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Locale

class ContentFilterStoreTest {
    @Test fun artistKeysAreCaseInsensitiveTrimmedAndIndependentOfDeviceLocale() {
        val oldLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val store = ContentFilterStore(FilterPreferences().api)
            store.blockArtist("  INDIGO  ")
            assertEquals(setOf("indigo"), store.state.value.blockedArtists)
            assertFalse(store.state.value.allows("Indigo", "one"))
            store.unblockArtist(" InDiGo ")
            assertTrue(store.state.value.allows("INDIGO", "one"))
        } finally { Locale.setDefault(oldLocale) }
    }

    @Test fun filteringCombinesArtistsAndVideoIdsWithoutChangingOrder() {
        val store = ContentFilterStore(FilterPreferences().api)
        val songs = listOf(OnlineSong("1", "one", "A"), OnlineSong("2", "two", "B"), OnlineSong("3", "three", "C"))
        store.blockArtist("a")
        store.markNotInterested("2")
        assertEquals(listOf(songs[2]), ContentFilterStore.filterSongs(songs, store.state.value, { it.artist }, { it.videoId }))
        store.clearNotInterested()
        assertEquals(listOf(songs[1], songs[2]), ContentFilterStore.filterSongs(songs, store.state.value, { it.artist }, { it.videoId }))
    }

    @Test fun unconfiguredFilterReturnsOriginalList() {
        val songs = listOf(OnlineSong("id", "title", "artist"))
        assertSame(songs, ContentFilterStore.filterSongs(songs, ContentFilterState(), { it.artist }, { it.videoId }))
    }

    @Test fun sectionPrioritiesAreStableIgnoreUnknownsAndDoNotDuplicateSections() {
        val sections = listOf("A", "B", "C", "B", "D").map { HomeSection(it, emptyList()) }
        assertEquals(listOf("C", "B", "B", "A", "D"),
            ContentFilterStore.reorderHomeSections(sections, listOf("missing", "C", "B", "C")).map { it.title })
        assertSame(sections, ContentFilterStore.reorderHomeSections(sections, emptyList()))
    }

    @Test fun homeFilteringDropsEmptySectionsAndRetainsOtherItems() {
        val store = ContentFilterStore(FilterPreferences().api)
        val hidden = SearchItem.Song(OnlineSong("hidden", "title", "Artist"))
        val visible = SearchItem.Song(OnlineSong("visible", "title", "Other"))
        store.blockArtist("artist")
        val sections = listOf(HomeSection("empty", listOf(hidden)), HomeSection("mixed", listOf(hidden, visible)))
        assertEquals(listOf(HomeSection("mixed", listOf(visible))), ContentFilterStore.filterHomeSections(sections, store.state.value))
    }

    @Test fun allSupportedDefaultTabsPersist() {
        val prefs = FilterPreferences()
        val store = ContentFilterStore(prefs.api)
        assertEquals("", store.state.value.defaultLibraryTab)
        assertTrue(ContentFilterStore.LIBRARY_TABS.containsAll(listOf("", "Artists", "Device Files")))
        ContentFilterStore.LIBRARY_TABS.forEach { tab ->
            store.setDefaultLibraryTab(tab)
            assertEquals(tab, ContentFilterStore(prefs.api).state.value.defaultLibraryTab)
        }
    }

    @Test fun invalidStoredTabFallsBackAndInvalidSetterDoesNotWrite() {
        val prefs = FilterPreferences()
        prefs.values["default_library_tab"] = "unknown"
        val store = ContentFilterStore(prefs.api)
        assertEquals("", store.state.value.defaultLibraryTab)
        assertThrows(IllegalArgumentException::class.java) { store.setDefaultLibraryTab("Unsupported") }
        assertEquals("unknown", prefs.values["default_library_tab"])
    }

    @Test fun genresToggleNormalizedKeysAndIgnoreBlankInput() {
        val store = ContentFilterStore(FilterPreferences().api)
        store.togglePreferredGenre(" Jazz ")
        store.togglePreferredGenre("ROCK")
        assertEquals(setOf("jazz", "rock"), store.state.value.preferredGenres)
        store.togglePreferredGenre("JAZZ")
        store.togglePreferredGenre("  ")
        assertEquals(setOf("rock"), store.state.value.preferredGenres)
    }

    @Test fun priorityAndOfflineChangesAreReactiveAndPersisted() {
        val prefs = FilterPreferences()
        val store = ContentFilterStore(prefs.api)
        store.setExploreSectionPriority(listOf(" B ", "A", "B", ""))
        assertEquals(listOf("B", "A"), store.state.value.exploreSectionPriority)
        store.setOfflineOnlyMode(true)
        assertTrue(ContentFilterStore(prefs.api).state.value.offlineOnlyMode)
        prefs.api.edit().putBoolean("offline_only_mode", false).apply()
        assertFalse(store.state.value.offlineOnlyMode)
    }

    @Test fun earlierSnapshotsAndPreferenceSetsCannotBeMutatedByLaterWrites() {
        val store = ContentFilterStore(FilterPreferences().api)
        store.blockArtist("first")
        val old = store.state.value
        store.blockArtist("second")
        assertEquals(setOf("first"), old.blockedArtists)
        assertThrows(UnsupportedOperationException::class.java) { (old.blockedArtists as MutableSet).add("bad") }
    }
}

/** Minimal preferences with real editor batches and change notifications, no Android runtime. */
internal class FilterPreferences {
    val values = mutableMapOf<String, Any?>()
    private val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()
    val api = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
        when (method.name) {
            "edit" -> editor()
            "getAll" -> values.toMap()
            "getString", "getStringSet", "getBoolean", "getLong", "getInt", "getFloat" -> values[args!![0]] ?: args[1]
            "contains" -> values.containsKey(args!![0])
            "registerOnSharedPreferenceChangeListener" -> { listeners.add(args!![0] as SharedPreferences.OnSharedPreferenceChangeListener); null }
            "unregisterOnSharedPreferenceChangeListener" -> { listeners.remove(args!![0]); null }
            else -> null
        }
    } as SharedPreferences

    private fun editor(): SharedPreferences.Editor {
        val pending = mutableMapOf<String, Any?>()
        lateinit var editor: SharedPreferences.Editor
        editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
            when {
                method.name.startsWith("put") -> { pending[args!![0] as String] = args[1]; editor }
                method.name == "remove" -> { pending[args!![0] as String] = null; editor }
                method.name == "apply" || method.name == "commit" -> {
                    pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                    pending.keys.forEach { key -> listeners.toList().forEach { it.onSharedPreferenceChanged(api, key) } }
                    if (method.name == "commit") true else null
                }
                else -> editor
            }
        } as SharedPreferences.Editor
        return editor
    }
}
