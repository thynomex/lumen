package com.codetrio.spatialflow.viewmodel

import androidx.annotation.MainThread
import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.codetrio.spatialflow.data.innertube.SearchResult
import com.codetrio.spatialflow.data.innertube.stableKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

enum class ExploreSearchStatus {
    IDLE, LOADING, COMPLETE, FAILED, PAGE_FAILED, EMPTY_PAGE
}

internal val SearchItem.searchSongId: String?
    get() = when (this) {
        is SearchItem.Song -> song.videoId
        is SearchItem.TopResult -> song?.videoId
        else -> null
    }

/** UI events and completions run on the main thread. The provider dispatches its own network work. */
@MainThread
internal class ExploreSearchController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<ExploreUiState>,
    private val fetchSearch: suspend (String, SearchFilter?) -> Result<SearchResult>,
    private val fetchPage: suspend (String) -> Result<SearchResult>,
    private val fetchSuggestions: suspend (String) -> Result<List<String>>,
    private val sessionGeneration: () -> Int,
    private val recordHistory: (String) -> Unit,
    private val prefetch: (List<SearchItem>, Boolean) -> Unit,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val locale: () -> Locale = { Locale.getDefault() },
) {
    private data class Key(val query: String, val filter: SearchFilter?)
    private data class CachedPage(val result: SearchResult, val fetchedAt: Long)

    private val cache = object : LinkedHashMap<Key, CachedPage>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, CachedPage>) = size > 32
    }
    private var session = sessionGeneration()
    private var language = locale()
    private var submitted: Key? = null
    private var continuation: String? = null
    private val consumedTokens = mutableSetOf<String>()
    private val seenKeys = mutableSetOf<String>()
    private var generation = 0L
    private var job: Job? = null

    fun setQuery(query: String) {
        checkSession()
        if (state.value.searchQuery == query) return
        reset(query, state.value.searchFilter)
        val trimmed = query.trim()
        if (trimmed.length < 2) return

        request(
            fetch = {
                delay(150)
                state.update { it.copy(isLoadingSuggestions = true) }
                fetchSuggestions(trimmed)
            },
            complete = { result ->
                val suggestions = result.getOrNull().orEmpty().filter { it.isNotBlank() }.distinct().take(8)
                state.update { it.copy(suggestions = suggestions, isLoadingSuggestions = false) }
            }
        )
    }

    fun setFilter(filter: SearchFilter?) {
        checkSession()
        val current = state.value
        if (current.searchFilter == filter) return
        if (current.searchQuery.isBlank()) reset(current.searchQuery, filter)
        else submit(current.searchQuery, filter)
    }

    fun search(query: String) {
        checkSession()
        if (query.isBlank()) clear() else submit(query, state.value.searchFilter)
    }

    private fun submit(query: String, filter: SearchFilter?) {
        val key = Key(query.trim(), filter)
        if (submitted == key && state.value.searchStatus == ExploreSearchStatus.LOADING) return
        val cached = cache[key]?.takeIf { nowMillis() - it.fetchedAt in 0 until CACHE_TTL_MS }
        reset(query, filter, key, cached?.result)
        recordHistory(key.query)
        if (cached != null) return

        request({ fetchSearch(key.query, key.filter) }) { response ->
            val page = response.getOrNull()
            if (page == null) {
                state.update { it.copy(searchStatus = ExploreSearchStatus.FAILED) }
                return@request
            }
            val items = uniqueItems(page.items)
            cache[key] = CachedPage(page, nowMillis())
            continuation = page.continuation?.takeIf { it.isNotBlank() }
            state.update { it.copy(searchResults = items, searchStatus = pageStatus(items)) }
            prefetch(items, false)
        }
    }

    fun loadMore() {
        checkSession()
        val token = continuation ?: return
        if (state.value.searchStatus == ExploreSearchStatus.LOADING) return
        state.update { it.copy(searchStatus = ExploreSearchStatus.LOADING) }
        request({ fetchPage(token) }) { response ->
            val page = response.getOrNull()
            if (page == null) {
                // Keep the token available for a retry after a transient failure.
                state.update { it.copy(searchStatus = ExploreSearchStatus.PAGE_FAILED) }
                return@request
            }
            consumedTokens.add(token)
            continuation = page.continuation?.takeIf { it.isNotBlank() && it !in consumedTokens }
            val added = uniqueItems(page.items)
            state.update { it.copy(searchResults = it.searchResults + added, searchStatus = pageStatus(added)) }
            prefetch(added, true)
        }
    }

    fun clear() = reset("", null)

    fun checkSession() {
        val currentSession = sessionGeneration()
        val currentLocale = locale()
        if (currentSession == session && currentLocale == language) return
        session = currentSession
        language = currentLocale
        cache.clear()
        clear()
    }

    private fun reset(query: String, filter: SearchFilter?, key: Key? = null, cached: SearchResult? = null) {
        generation++
        job?.cancel()
        job = null
        submitted = key
        consumedTokens.clear()
        seenKeys.clear()
        continuation = cached?.continuation?.takeIf { it.isNotBlank() }
        val items = cached?.let { uniqueItems(it.items) }.orEmpty()
        state.update {
            it.copy(
                searchQuery = query,
                searchFilter = filter,
                searchResults = items,
                searchStatus = when {
                    key == null -> ExploreSearchStatus.IDLE
                    cached != null -> pageStatus(items)
                    else -> ExploreSearchStatus.LOADING
                },
                suggestions = emptyList(),
                isLoadingSuggestions = false,
            )
        }
    }

    // Typing, submitting and paging are mutually exclusive. Only the current request may
    // publish a result, including failures and the transition out of the loading state.
    private fun <T> request(fetch: suspend () -> Result<T>, complete: (Result<T>) -> Unit) {
        val owner = generation
        job = scope.launch {
            val response = try {
                fetch()
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            if (!isActive || owner != generation) return@launch
            checkSession()
            if (owner == generation) complete(response)
        }
    }

    // A new token without new rows needs an explicit tap. Auto-loading it can loop indefinitely.
    private fun pageStatus(added: List<SearchItem>): ExploreSearchStatus =
        if (added.isEmpty() && continuation != null) ExploreSearchStatus.EMPTY_PAGE
        else ExploreSearchStatus.COMPLETE

    private fun uniqueItems(items: List<SearchItem>): List<SearchItem> {
        val excluded = state.value.notInterestedIds
        return buildList {
            var header: SearchItem.Header? = null
            for (item in items) {
                if (item is SearchItem.Header) {
                    header = item
                } else if (item.searchSongId !in excluded && seenKeys.add(item.stableKey)) {
                    // Only render a section heading if at least one result survived filtering.
                    header?.let { if (seenKeys.add(it.stableKey)) add(it) }
                    header = null
                    add(item)
                }
            }
        }
    }

    private companion object {
        const val CACHE_TTL_MS = 3 * 60_000L
    }
}
