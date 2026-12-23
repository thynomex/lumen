package com.lumen.audio.service.quality

import android.content.Context
import android.util.Log
import com.lumen.audio.data.sourcepool.HiFiStreams
import com.lumen.audio.model.SongItem
import com.lumen.audio.util.ConsoleLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Realtime Quality Upgrade supervisor ported from BitChord 1.9.1.
 *
 * Automatically conducts the "second look" for tracks that started on fast
 * lossy fallbacks (e.g. YouTube Opus/AAC 160kbps) while the listener is already
 * hearing audio. Searches for genuine Lossless FLAC / Hi-Res copies across MLS,
 * Qobuz, Tidal, Deezer, and JioSaavn and prepares seamless hot-swapping into ExoPlayer.
 */
object QualityUpgradeManager {

    private const val TAG = "QualityUpgradeManager"
    const val DEFAULT_SLACK_SECONDS = 5
    const val MIN_REMAINING_DURATION_MS = 15_000L

    data class Pending(
        val videoId: String,
        val title: String,
        val artist: String,
        val durationSec: Long?,
        val currentFormatTag: String?,
        val currentUrl: String?,
        val servedBy: String? = null
    )

    private val pending = ConcurrentHashMap<String, Pending>()
    private val asked = ConcurrentHashMap.newKeySet<String>()
    private val refused = ConcurrentHashMap.newKeySet<String>()
    data class UpgradeCandidate(
        val videoId: String,
        val url: String,
        val formatTag: String,
        val providerName: String,
        val bitrateBps: Int?,
        val contentLengthBytes: Long?
    )

    private val shelved = ConcurrentHashMap<String, UpgradeCandidate>()
    private val handAsked = ConcurrentHashMap.newKeySet<String>()

    fun isPending(videoId: String?): Boolean = videoId != null && pending.containsKey(videoId)

    fun isUpgrading(videoId: String?): Boolean = videoId != null && (pending.containsKey(videoId) || videoId in handAsked)

    fun isLosslessFormat(formatTag: String?): Boolean {
        if (formatTag.isNullOrBlank()) return false
        val upper = formatTag.uppercase()
        return upper.contains("FLAC") || upper.contains("HI-RES") || upper.contains("LOSSLESS") || upper.contains("24-BIT")
    }

    /**
     * Records that [videoId] started playing on a lossy or fallback stream and is eligible
     * for a background second look.
     */
    fun settledForLess(
        videoId: String,
        title: String,
        artist: String,
        durationSec: Long?,
        currentFormatTag: String?,
        currentUrl: String?
    ): Boolean {
        if (videoId.isBlank() || title.isBlank()) return false
        if (isLosslessFormat(currentFormatTag)) return false
        if (videoId in refused && videoId !in handAsked) return false
        if (videoId in asked && videoId !in handAsked) return false

        pending[videoId] = Pending(
            videoId = videoId,
            title = title,
            artist = artist,
            durationSec = durationSec,
            currentFormatTag = currentFormatTag,
            currentUrl = currentUrl
        )
        Log.d(TAG, "'$title' ($videoId) started on fallback ($currentFormatTag); queued for realtime quality upgrade")
        ConsoleLogger.stream("⚡ '$title' queued for realtime lossless upgrade search")
        return true
    }

    /**
     * User explicitly requested an upgrade from the Player Options menu.
     */
    fun askByHand(
        videoId: String,
        title: String,
        artist: String,
        durationSec: Long?,
        currentFormatTag: String?,
        currentUrl: String?
    ) {
        handAsked += videoId
        asked -= videoId
        refused -= videoId
        pending[videoId] = Pending(
            videoId = videoId,
            title = title,
            artist = artist,
            durationSec = durationSec,
            currentFormatTag = currentFormatTag,
            currentUrl = currentUrl
        )
        Log.d(TAG, "Manual upgrade requested for '$title' ($videoId)")
    }

    /**
     * Searches for a lossless upgrade candidate stream.
     */
    suspend fun lookAgain(
        videoId: String,
        playingDurationSec: Long?,
        context: Context
    ): UpgradeCandidate? = withContext(Dispatchers.IO) {
        val waiting = pending[videoId] ?: return@withContext null
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        val isManual = videoId in handAsked
        if (!prefs.getBoolean("realtime_quality_upgrade", true) && !isManual) {
            pending.remove(videoId)
            QualityUpgradeUiState.notifyUpgradeFailed("Realtime upgrade disabled in settings")
            return@withContext null
        }

        QualityUpgradeUiState.notifyUpgradeStarted(initialMessage = "Searching enabled Source Pool providers")
        QualityUpgradeUiState.updateProgress(1, "Searching enabled Source Pool providers")
        var foundResult: UpgradeCandidate? = null
        try {
            val duration = playingDurationSec ?: waiting.durationSec ?: 0L
            val song = SongItem.createOnlineSong(
                videoId = videoId,
                title = waiting.title,
                artist = waiting.artist,
                streamUrl = waiting.currentUrl,
                durationMs = duration * 1000L,
                thumbnailUrl = null
            )
            val stream = HiFiStreams.resolve(context, song, forLosslessDownload = true)
            val format = stream?.mimeType?.substringBefore(';')?.uppercase().orEmpty()
            if (stream != null && stream.url.isNotBlank() && isLosslessFormat(format)) {
                foundResult = UpgradeCandidate(
                    videoId = videoId,
                    url = stream.url,
                    formatTag = format,
                    providerName = stream.audioQuality?.takeIf { it.isNotBlank() }
                        ?: HiFiStreams.providerFor(stream.url) ?: "Source Pool",
                    bitrateBps = stream.bitrate.takeIf { it > 0 },
                    contentLengthBytes = stream.contentLength?.takeIf { it > 0L }
                )
                Log.d(TAG, "Found lossless upgrade stream for " + videoId + " -> " + format)
            } else {
                QualityUpgradeUiState.notifyUpgradeFailed("No lossless match was found in the enabled Source Pool providers")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error resolving upgrade stream for " + videoId + ": " + e.message)
            val detail = e.message?.takeIf { it.isNotBlank() && !it.contains("Exception") && it.length <= 64 }
                ?: "Could not reach lossless sources right now"
            QualityUpgradeUiState.notifyUpgradeFailed(detail)
        } finally {
            pending.remove(videoId)
            handAsked -= videoId
            asked += videoId
        }
        foundResult
    }
    fun refuseUpgrades(videoId: String) {
        refused += videoId
        pending.remove(videoId)
        shelved.remove(videoId)
        handAsked -= videoId
        Log.d(TAG, "Upgrades refused for $videoId after failure")
    }

    fun shelve(videoId: String, result: UpgradeCandidate) {
        shelved[videoId] = result
        asked -= videoId
        Log.d(TAG, "Upgrade shelved for $videoId against return visit")
    }

    fun shelvedFor(videoId: String): UpgradeCandidate? = shelved[videoId]

    fun unshelve(videoId: String) {
        shelved.remove(videoId)
    }

    fun forget(videoId: String) {
        pending.remove(videoId)
        shelved.remove(videoId)
        handAsked -= videoId
    }

    fun forgetLastSession() {
        pending.clear()
        shelved.clear()
        asked.clear()
        refused.clear()
        handAsked.clear()
        QualityUpgradeUiState.reset()
    }
}



