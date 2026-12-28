package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.SearchResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreSearchControllerTest {
    @Test
    fun lateSuccessAndFailureCannotFinishOrOverwriteANewerSearchForTheSameText() = runTest {
        val fixture = Fixture(this)
        fixture.search = { _, _ ->
            when (fixture.searches.size) {
                1 -> late(100, page("old"))
                2 -> late(150, Result.failure(IOException()))
                else -> late(300, page("current"))
            }
        }
        val controller = fixture.controller
        controller.search("first")
        runCurrent()
        controller.search("second")
        runCurrent()
        controller.search("first")
        controller.search("first")
        advanceTimeBy(200)
        assertEquals(ExploreSearchStatus.LOADING, fixture.ui.searchStatus)
        assertTrue(fixture.ui.searchResults.isEmpty())
        assertTrue(fixture.prefetched.isEmpty())
        advanceUntilIdle()
        assertEquals(listOf("first", "second", "first"), fixture.searches)
        assertEquals(listOf(song("current")), fixture.ui.searchResults)
        assertEquals(fixture.ui.searchResults, fixture.prefetched)
        assertEquals(ExploreSearchStatus.COMPLETE, fixture.ui.searchStatus)
    }

    @Test
    fun retryKeepsTheQueryAndFilterAndDistinguishesFailureFromAnEmptyResponse() = runTest {
        val fixture = Fixture(this)
        fixture.search = { query, filter ->
            assertEquals("night train", query)
            assertEquals(SearchFilter.ALBUMS, filter)
            if (fixture.searches.size == 1) Result.failure(IOException())
            else Result.success(SearchResult(emptyList()))
        }
        fixture.controller.setQuery("night train")
        assertEquals(ExploreSearchStatus.IDLE, fixture.ui.searchStatus)
        fixture.controller.setFilter(SearchFilter.ALBUMS)
        advanceUntilIdle()
        assertEquals(ExploreSearchStatus.FAILED, fixture.ui.searchStatus)
        fixture.controller.search(fixture.ui.searchQuery)
        assertEquals(ExploreSearchStatus.LOADING, fixture.ui.searchStatus)
        advanceUntilIdle()
        assertEquals(2, fixture.searches.size)
        assertEquals(ExploreSearchStatus.COMPLETE, fixture.ui.searchStatus)
        assertTrue(fixture.ui.searchResults.isEmpty())
    }

    @Test
    fun clearDiscardsAnInFlightSearchAndItsContinuationWithoutClearingHomeState() = runTest {
        val fixture = Fixture(this)
        fixture.state.value = ExploreUiState(error = "Home unavailable", searchHistory = listOf("saved"))
        fixture.search = { _, _ -> late(100, page("old", "more")) }
        fixture.controller.setFilter(SearchFilter.SONGS)
        fixture.controller.search("old")
        runCurrent()
        fixture.controller.clear()
        advanceUntilIdle()
        fixture.controller.loadMore()
        advanceUntilIdle()
        assertEquals(ExploreUiState(error = "Home unavailable", searchHistory = listOf("saved")), fixture.ui)
        assertTrue(fixture.pages.isEmpty())
        assertTrue(fixture.prefetched.isEmpty())
        fixture.controller.search("old")
        advanceUntilIdle()
        assertEquals(2, fixture.searches.size)
    }

    @Test
    fun shortInputAndSubmissionDismissPendingSuggestionsEvenWhenTheyArriveLate() = runTest {
        val fixture = Fixture(this)
        fixture.suggest = { query -> late(if (query == "old") 500 else 200, Result.success(listOf(query))) }
        fixture.controller.setQuery("old")
        advanceTimeBy(160)
        fixture.controller.setQuery("new")
        advanceUntilIdle()
        assertEquals(listOf("new"), fixture.ui.suggestions)
        fixture.controller.setQuery("one")
        advanceTimeBy(160)
        assertTrue(fixture.ui.isLoadingSuggestions)
        fixture.controller.setQuery("o")
        advanceUntilIdle()
        assertFalse(fixture.ui.isLoadingSuggestions)
        assertTrue(fixture.ui.suggestions.isEmpty())
        fixture.controller.setQuery("two")
        advanceTimeBy(160)
        fixture.controller.search("two")
        advanceUntilIdle()
        assertEquals(listOf(song("two")), fixture.ui.searchResults)
        assertTrue(fixture.ui.suggestions.isEmpty())
        assertFalse(fixture.ui.isLoadingSuggestions)
    }

    @Test
    fun switchingBackToACachedFilterDiscardsTheOtherFiltersPageAndToken() = runTest {
        val fixture = Fixture(this)
        fixture.search = { _, filter -> if (filter == null) page("all", "first") else page("songs", "other") }
        fixture.more = { token -> late(100, page(token, token)) }
        fixture.controller.search("query")
        advanceUntilIdle()
        fixture.controller.setFilter(SearchFilter.SONGS)
        advanceUntilIdle()
        fixture.controller.loadMore()
        runCurrent()
        fixture.controller.setFilter(null)
        assertEquals(ExploreSearchStatus.COMPLETE, fixture.ui.searchStatus)
        advanceUntilIdle()
        assertEquals(listOf(song("all")), fixture.ui.searchResults)
        fixture.controller.loadMore()
        advanceUntilIdle()
        fixture.controller.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("other", "first"), fixture.pages)
        assertEquals(listOf(song("all"), song("first")), fixture.ui.searchResults)
        assertEquals(2, fixture.searches.size)
    }

    @Test
    fun paginationRetriesFailuresDeduplicatesAndStopsWhenTokensCycle() = runTest {
        val fixture = Fixture(this)
        val firstWithoutId = SearchItem.Song(OnlineSong("", "second title", "artist"))
        val secondWithoutId = SearchItem.Song(OnlineSong("", "third title", "artist"))
        fixture.search = { _, _ -> page("one", "a") }
        fixture.more = { token ->
            when {
                fixture.pages.size == 1 -> throw IOException()
                token == "a" -> Result.success(SearchResult(listOf(SearchItem.Header("Songs"), song("one")), "b"))
                token == "b" -> Result.success(SearchResult(listOf(firstWithoutId, firstWithoutId, secondWithoutId), "c"))
                else -> page("three", "a")
            }
        }
        fixture.controller.search("query")
        advanceUntilIdle()
        fixture.controller.loadMore()
        advanceUntilIdle()
        assertEquals(ExploreSearchStatus.PAGE_FAILED, fixture.ui.searchStatus)
        assertEquals(listOf(song("one")), fixture.ui.searchResults)
        fixture.controller.loadMore()
        advanceUntilIdle()
        assertEquals(ExploreSearchStatus.EMPTY_PAGE, fixture.ui.searchStatus)
        assertEquals(listOf(song("one")), fixture.ui.searchResults)
        repeat(3) {
            fixture.controller.loadMore()
            fixture.controller.loadMore()
            advanceUntilIdle()
        }
        assertEquals(listOf("a", "a", "b", "c"), fixture.pages)
        assertEquals(listOf(song("one"), firstWithoutId, secondWithoutId, song("three")), fixture.ui.searchResults)
        assertEquals(ExploreSearchStatus.COMPLETE, fixture.ui.searchStatus)
    }

    @Test
    fun cachedResultsRespectExclusionsFreshnessLocaleAndSessionChanges() = runTest {
        val fixture = Fixture(this)
        val top = SearchItem.TopResult("song", "artist", "Song", null, song = song("song").song)
        fixture.search = { _, _ -> Result.success(SearchResult(listOf(top, song("song")))) }
        fixture.controller.search("song")
        advanceUntilIdle()
        assertEquals(listOf(top, song("song")), fixture.ui.searchResults)
        fixture.state.value = fixture.ui.copy(notInterestedIds = setOf("song"))
        fixture.controller.search(" song ")
        assertTrue(fixture.ui.searchResults.isEmpty())
        assertEquals(1, fixture.searches.size)
        advanceTimeBy(4 * 60_000)
        fixture.controller.search("song")
        advanceUntilIdle()
        fixture.locale = Locale.FRANCE
        fixture.controller.search("song")
        advanceUntilIdle()
        fixture.session++
        fixture.controller.search("song")
        advanceUntilIdle()
        assertEquals(4, fixture.searches.size)
        fixture.search = { _, _ -> late(100, page("previous session")) }
        fixture.controller.search("pending")
        runCurrent()
        fixture.session++
        advanceUntilIdle()
        assertTrue(fixture.ui.searchResults.isEmpty())
        assertEquals(ExploreSearchStatus.IDLE, fixture.ui.searchStatus)
    }

    private class Fixture(scope: TestScope) {
        val state = MutableStateFlow(ExploreUiState())
        val ui get() = state.value
        var session = 1
        var locale = Locale.US
        val searches = mutableListOf<String>()
        val pages = mutableListOf<String>()
        val prefetched = mutableListOf<SearchItem>()
        var search: suspend (String, SearchFilter?) -> Result<SearchResult> = { query, _ -> page(query) }
        var more: suspend (String) -> Result<SearchResult> = { page(it) }
        var suggest: suspend (String) -> Result<List<String>> = { Result.success(listOf(it)) }
        val controller = ExploreSearchController(
            scope = scope,
            state = state,
            fetchSearch = { query, filter -> searches.add(query); search(query, filter) },
            fetchPage = { pages.add(it); more(it) },
            fetchSuggestions = { suggest(it) },
            sessionGeneration = { session },
            recordHistory = {},
            prefetch = { items, _ -> prefetched.addAll(items) },
            nowMillis = { scope.testScheduler.currentTime },
            locale = { locale },
        )
    }

    private companion object {
        fun song(id: String) = SearchItem.Song(OnlineSong(id, id, "artist"))
        fun page(id: String, token: String? = null) = Result.success(SearchResult(listOf(song(id)), token))

        // Model a provider that finishes after cancellation, without using wall-clock sleeps.
        suspend fun <T> late(ms: Long, value: T): T = withContext(NonCancellable) {
            delay(ms)
            value
        }
    }
}
