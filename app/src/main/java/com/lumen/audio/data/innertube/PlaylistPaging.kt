package com.lumen.audio.data.innertube

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private fun JsonElement?.pageToken(): String? {
    val endpoint = path("continuationEndpoint") ?: this
    return (endpoint.path("continuationCommand.token") ?: endpoint.path("nextContinuationData.continuation")
        ?: endpoint.path("browseContinuationEndpoint.continuation") ?: endpoint.path("reloadContinuationData.continuation")
        ?: endpoint.path("nextRadioContinuationData.continuation")).textValue()?.takeIf(String::isNotBlank)
}

internal fun continuationToken(container: JsonElement?, rows: JsonArray?): String? =
    rows?.lastOrNull()?.path("continuationItemRenderer").pageToken()
        ?: container.path("continuations")?.takeIf { it.isJsonArray }?.asJsonArray?.firstNotNullOfOrNull { it.pageToken() }
        ?: container.pageToken()
        ?: rows?.firstNotNullOfOrNull { it.path("continuationItemRenderer").pageToken() }

/** Keep repeated track occurrences. Only the control tokens must be unique. */
internal suspend fun loadPlaylistPages(
    initial: PlaylistPage,
    fetch: suspend (String) -> Pair<List<OnlineSong>, String?>,
    onPage: (PlaylistPage) -> Unit = {}
): PlaylistPage {
    var page = initial
    val seen = hashSetOf<String>()
    while (true) {
        val token = page.continuation?.takeIf { it.isNotBlank() } ?: return page
        check(seen.size < 250 && seen.add(token)) { "Playlist paging limit reached" }
        val (songs, next) = fetchWithRetry(token, fetch)
        page = page.copy(songs = page.songs + songs, continuation = next?.takeUnless { it.isBlank() || it in seen })
        onPage(page)
    }
}


private suspend fun fetchWithRetry(token: String, fetch: suspend (String) -> Pair<List<OnlineSong>, String?>): Pair<List<OnlineSong>, String?> {
    var failures = 0
    while (true) {
        try {
            return fetch(token)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (++failures >= 3) throw error
            delay(300L * failures)
        }
    }
}
