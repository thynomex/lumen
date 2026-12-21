package com.lumen.audio.data.innertube

import android.util.Log
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Account telemetry reads cached WEB_REMIX metadata without resolving an audio stream. */
class YouTubeTelemetryManager(
    context: Context?,
    private val httpClient: OkHttpClient,
    private val clientProvider: () -> InnerTubeClient
) {
    internal constructor(httpClient: OkHttpClient, clientProvider: () -> InnerTubeClient) :
        this(null, httpClient, clientProvider)

    private val settings = context?.applicationContext?.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
    private val historyPaused get() = settings?.getBoolean("pause_history", false) == true

    private class Session(val videoId: String, @Volatile var durationMs: Long, val cookie: String) {
        val cpn = (1..16).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".random() }.joinToString("")
        val startedAtMs = System.currentTimeMillis()
        @Volatile var positionMs = 0L
        @Volatile var reportedMs = 0L
        @Volatile var playbackUrl: String? = null
        @Volatile var watchtimeUrl: String? = null
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var fetchJob: Job? = null
    @Volatile private var current: Session? = null
    @Volatile private var isPlaying = false
    @Volatile private var destroyed = false

    private val historyListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if ((key == null || key == "pause_history") && historyPaused) {
            // Drop unfinished events as well as the final watch-time ping for this session.
            current = null
            scope.coroutineContext.cancelChildren()
        }
    }

    init { settings?.registerOnSharedPreferenceChangeListener(historyListener) }

    fun onSongChanged(videoId: String, durationMs: Long) {
        if (destroyed || historyPaused || current?.videoId == videoId) return
        stopTelemetry()
        val cookie = clientProvider().cookie?.takeIf { it.isNotBlank() } ?: return
        val session = Session(videoId, durationMs, cookie)
        current = session
        fetchJob = scope.launch {
            if (historyPaused) return@launch
            val metadata = YouTubeMusic.playbackMetadata(videoId).getOrNull()
            ensureActive()
            if (current !== session || clientProvider().cookie != session.cookie) return@launch
            session.playbackUrl = metadata?.playbackUrl
            session.watchtimeUrl = metadata?.watchtimeUrl
            val url = trackingUrl(session, session.playbackUrl, "playback")
                .addQueryParameter("rt", elapsedSeconds(session).toString()).build()
            sendPing(session, url)
        }
    }

    fun onPlaybackStateChanged(playing: Boolean) {
        isPlaying = playing
    }

    fun updateProgress(positionMs: Long, durationMs: Long = 0) {
        if (historyPaused) return
        val session = current ?: return
        if (kotlin.math.abs(positionMs - session.positionMs) > 2_000L) {
            if (session.positionMs / 1000 > session.reportedMs / 1000) {
                sendWatchtime(session, session.reportedMs / 1000, session.positionMs / 1000)
            }
            session.reportedMs = positionMs
        }
        session.positionMs = positionMs
        if (durationMs > 0 && session.durationMs <= 0) session.durationMs = durationMs
        if (!isPlaying || session.durationMs <= 0 || fetchJob?.isActive == true) return
        val seconds = positionMs / 1000
        val reported = session.reportedMs / 1000
        val first = reported == 0L && seconds >= 1L
        val interval = seconds - reported >= 30L
        val completed = positionMs.toDouble() / session.durationMs >= 0.96 &&
            session.reportedMs.toDouble() / session.durationMs < 0.96
        if (first || interval || completed) {
            sendWatchtime(session, reported, seconds)
            session.reportedMs = positionMs
        }
    }

    private fun sendWatchtime(session: Session, start: Long, end: Long, final: Boolean = false) {
        val length = session.durationMs / 1000
        val state = if (end >= length * 0.95) "ended" else if (final) "paused" else "playing"
        val url = trackingUrl(session, session.watchtimeUrl, "watchtime")
            .addQueryParameter("state", state)
            .addQueryParameter("st", start.toString()).addQueryParameter("et", end.toString())
            .addQueryParameter("cmt", end.toString()).addQueryParameter("rt", elapsedSeconds(session).toString())
            .addQueryParameter("lact", "1").addQueryParameter("len", length.toString())
            .addQueryParameter("afmt", "251").addQueryParameter("muted", "0")
            .addQueryParameter("volume", "100").build()
        sendPing(session, url)
    }

    private fun trackingUrl(session: Session, signedUrl: String?, endpoint: String): HttpUrl.Builder {
        val fallback = "https://music.youtube.com/api/stats/$endpoint?ns=yt&el=detailpage&docid=${session.videoId}"
        val parsed = signedUrl?.toHttpUrlOrNull() ?: fallback.toHttpUrl()
        return parsed.newBuilder().apply {
            if (parsed.host == "s.youtube.com") host("music.youtube.com")
            setQueryParameter("cpn", session.cpn)
            if (parsed.queryParameter("ver") == null) addQueryParameter("ver", "2")
            if (parsed.queryParameter("c") == null) {
                addQueryParameter("c", "WEB_REMIX")
                addQueryParameter("cver", "1.20260531.05.00")
                addQueryParameter("cplayer", "UNIPLAYER")
            }
        }
    }

    private fun elapsedSeconds(session: Session) = (System.currentTimeMillis() - session.startedAtMs) / 1000

    private fun sendPing(session: Session, url: HttpUrl) {
        if (destroyed || historyPaused) return
        scope.launch {
            try {
                val client = clientProvider()
                if (historyPaused || client.cookie != session.cookie) return@launch
                val request = Request.Builder().url(url).get().apply {
                    client.buildHeaders(InnerTubeClient.ClientType.WEB_REMIX).forEach { (key, value) -> header(key, value) }
                    header("Cookie", session.cookie)
                }.build()
                httpClient.newCall(request).awaitResponseText()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.d("YouTubeTelemetry", "Telemetry request failed: ${error.message}")
            }
        }
    }

    fun stopTelemetry() {
        fetchJob?.cancel()
        fetchJob = null
        val previous = current
        current = null
        if (previous != null && previous.durationMs > 0 && previous.positionMs > previous.reportedMs) {
            // The final ping uses the captured track even when another track is already starting.
            sendWatchtime(previous, previous.reportedMs / 1000, previous.positionMs / 1000, final = true)
        }
    }

    /** Idempotent and cancels pending metadata, ping headers, and response-body reads. */
    fun destroy() {
        destroyed = true
        settings?.unregisterOnSharedPreferenceChangeListener(historyListener)
        current = null
        fetchJob?.cancel()
        fetchJob = null
        scope.cancel()
    }
}
