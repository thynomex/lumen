package com.lumen.audio.util

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.collection.LruCache
import com.lumen.audio.data.innertube.SearchFilter
import com.lumen.audio.data.innertube.SearchItem
import com.lumen.audio.data.innertube.YouTubeMusic
import com.lumen.audio.data.repository.CreateShareRequest
import com.lumen.audio.data.repository.ShareSongResult
import com.lumen.audio.data.repository.SharedSongRepository
import com.lumen.audio.domain.error.DataError
import com.lumen.audio.domain.error.Result
import com.lumen.audio.domain.error.onFailure
import com.lumen.audio.domain.error.onSuccess
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.model.SongItem
import com.lumen.audio.ui.SnackbarController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

internal fun shareSearchQuery(title: String, artist: String?): String =
    listOfNotNull(title.trim().takeIf(String::isNotEmpty), ArtistCredit.known(artist)).joinToString(" ")

internal fun shareSubject(title: String?, artist: String?): String =
    listOfNotNull(title, ArtistCredit.known(artist)).joinToString(" - ")

internal fun shareText(title: String?, artist: String?, url: String): String = buildString {
    append("Listen")
    title?.let { append(" to \"$it\"") }
    ArtistCredit.known(artist)?.let { append(" by $it") }
    append(" on Lumen:\n$url")
}

private fun fallbackShareUrl(title: String, artist: String?, videoId: String?): String {
    val url = "https://music.youtube.com".toHttpUrl().newBuilder()
    if (!videoId.isNullOrBlank()) url.addPathSegment("watch").addQueryParameter("v", videoId)
    else url.addPathSegment("search").addQueryParameter("q", shareSearchQuery(title, artist))
    return url.build().toString()
}

/** If the share service rejects an artistless record, keep the provider match already resolved for it. */
internal fun CreateShareRequest.shareUrl(result: Result<ShareSongResult, DataError.Network>): String = when (result) {
    is Result.Success -> result.data.url
    is Result.Error -> fallbackShareUrl(title, artist, providerId.takeIf { provider.equals("youtube", ignoreCase = true) })
}

/**
 * Coordinates sharing a SongItem via the Cloudflare Worker API
 * and presenting the native Android share sheet.
 */
object SongShareHelper {

    private const val TAG = "SongShareHelper"
    private data class ShareKey(val id: Long, val videoId: String?, val title: String, val artist: String?)
    private val shareUrlCache = LruCache<ShareKey, String>(64)

    private fun youtubeId(song: SongItem): String? = song.videoId?.trim()?.takeIf(String::isNotEmpty)
        ?: song.contentUri.takeIf { it.scheme == "innertube" }?.host?.takeIf(String::isNotBlank)

    private suspend fun resolveProviderInfo(song: SongItem): Pair<String, String> {
        youtubeId(song)?.let { return "youtube" to it }

        // If local song or song without videoId, find matching YouTube stream so recipients can play it
        try {
            val query = shareSearchQuery(song.title, song.artist)
            if (query.isNotBlank()) {
                val searchResult = YouTubeMusic.search(query, SearchFilter.SONGS).getOrNull()
                    ?: YouTubeMusic.search(query).getOrNull()

                val matchedVideoId = searchResult?.items
                    ?.filterIsInstance<SearchItem.Song>()?.firstOrNull()?.song?.videoId


                if (!matchedVideoId.isNullOrBlank()) {
                    return "youtube" to matchedVideoId
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Error resolving YouTube provider for share", e)
        }

        // Fallback to spatialflow internal ID
        return "spatialflow" to song.id.toString()
    }

    fun getFallbackShareUrl(song: SongItem?): String {
        if (song == null) return "https://${SharedSongRepository.SHARE_HOST}"
        return fallbackShareUrl(song.title, song.artist, youtubeId(song))
    }

    suspend fun getOrGenerateShareUrl(context: Context, song: SongItem): String {
        if (context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).getBoolean("offline_only_mode", false)) return getFallbackShareUrl(song)
        val cacheKey = ShareKey(song.id, youtubeId(song), song.title, ArtistCredit.known(song.artist))
        val cachedUrl = shareUrlCache[cacheKey]
        if (cachedUrl != null) return cachedUrl

        val fallbackUrl = getFallbackShareUrl(song)

        return try {
            val (provider, providerId) = withContext(Dispatchers.IO) {
                resolveProviderInfo(song)
            }

            val durationSec = if (song.duration > 0) song.duration / 1000L else null
            val artwork = song.thumbnailUrl
                ?: song.getAlbumArtUri()?.takeIf { it.scheme?.startsWith("http") == true }?.toString()

            val request = CreateShareRequest(
                title = song.title.ifBlank { "Unknown Title" },
                artist = cacheKey.artist,
                artworkUrl = artwork,
                duration = durationSec,
                provider = provider,
                providerId = providerId
            )

            val result = withContext(Dispatchers.IO) {
                SharedSongRepository.from(context).createShare(request)
            }

            val url = request.shareUrl(result)
            result.onSuccess { shareUrlCache.put(cacheKey, url) }
            result.onFailure { error ->
                Log.w(TAG, "Failed to create share link: $error, falling back to $url")
            }
            url
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error generating share url", e)
            fallbackUrl
        }
    }

    fun shareToInstagramStory(context: Context, imageUri: android.net.Uri, shareUrl: String) {
        try {
            val intent = Intent("com.instagram.share.ADD_TO_STORY").apply {
                setDataAndType(imageUri, "image/png")
                putExtra("interactive_asset_uri", imageUri)
                putExtra("content_url", shareUrl)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
            } else {
                // Fallback to generic image share if Instagram app is not installed
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, imageUri)
                    putExtra(Intent.EXTRA_TEXT, shareUrl)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(Intent.createChooser(shareIntent, "Share Song Story").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error launching Instagram story", e)
            SnackbarController.showMessage("Instagram is not installed")
        }
    }

    fun shareStoryImage(context: Context, imageUri: android.net.Uri, song: SongItem?, shareUrl: String) {
        try {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, imageUri)
                putExtra(Intent.EXTRA_SUBJECT, shareSubject(song?.title, song?.artist))
                putExtra(Intent.EXTRA_TEXT, shareText(song?.title, song?.artist, shareUrl))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(shareIntent, "Share Song Story").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Log.e(TAG, "Error sharing story image", e)
            SnackbarController.showMessage("Could not share image")
        }
    }

    fun copyShareLink(context: Context, shareUrl: String) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            val clip = android.content.ClipData.newPlainText("Lumen Song Link", shareUrl)
            clipboard?.setPrimaryClip(clip)
            SnackbarController.showMessage("Link copied to clipboard")
        } catch (e: Exception) {
            Log.e(TAG, "Error copying link", e)
        }
    }

    fun shareLink(context: Context, song: SongItem, shareUrl: String) {
        launchShareSheet(context, song, shareUrl)
    }

    private fun launchShareSheet(context: Context, song: SongItem, shareUrl: String) {
        try {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, shareSubject(song.title, song.artist))
                putExtra(Intent.EXTRA_TEXT, shareText(song.title, song.artist, shareUrl))
            }
            val chooser = Intent.createChooser(shareIntent, "Share Song").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Log.e(TAG, "Error launching share sheet", e)
            SnackbarController.showMessage("Could not open share dialog")
        }
    }
}
