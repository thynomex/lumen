package com.lumen.audio.data.lyrics.engine

import com.lumen.audio.data.lyrics.OfflineLyricsStorage
import com.lumen.audio.data.lyrics.LyricsQolPreferences
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.lumen.audio.data.lyrics.ConfidenceScorer
import com.lumen.audio.data.lyrics.LrcLibApi
import com.lumen.audio.data.lyrics.LyricsNormalizer
import com.lumen.audio.data.lyrics.LyricsCompleteness
import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.data.lyrics.MetadataRepair
import com.lumen.audio.data.lyrics.TrackMetadata
import com.lumen.audio.model.ArtistCredit
import com.lumen.audio.util.LocalTrackMetadata
import com.lumen.audio.data.lyrics.providers.EmbeddedLyricsProvider
import com.lumen.audio.data.lyrics.providers.LrcLibProvider
import com.lumen.audio.data.lyrics.providers.LyricsProvider
import com.lumen.audio.data.lyrics.CustomLyricsStorage
import com.lumen.audio.data.lyrics.providers.LyricsHttpSession
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.ArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Top-level orchestrator for the lyrics fetch pipeline.
 * Coordinates: MetadataRepair → Cache → ProviderRouter → ConfidenceScorer →
 * DecisionEngine → Cache.
 * Thread-safe. All callbacks delivered on main thread.
 */
class LyricsFetchManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val metadataRepair: MetadataRepair = MetadataRepair()
    private val normalizer: LyricsNormalizer = LyricsNormalizer()
    private val decisionEngine: LyricsDecisionEngine
    private val cacheManager: LyricsCacheManager = LyricsCacheManager(context)
    private val providerStats: ProviderStats = ProviderStats(context)
    private val telemetry: LyricsTelemetry = LyricsTelemetry()
    private val router: ProviderRouter
    private val backgroundExecutor: ExecutorService
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
    private val appSettings = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)

    // Track current search to allow cancellation
    @Volatile
    private var currentFetch: Future<*>? = null

    @Volatile
    private var currentTrackKey: String? = null
    private val cancelled = AtomicBoolean(false)
    private val requestGeneration = AtomicLong(0)
    private val httpClient = LyricsHttpSession()
    private val customLyrics = CustomLyricsStorage.getInstance(context)

    private fun isCancelled(): Boolean = cancelled.get() || Thread.currentThread().isInterrupted
    private fun dataSaverEnabled(): Boolean = appSettings.getBoolean("data_saver", false) ||
        appSettings.getString("audio_quality", "High") == "Data Saver"

    /**
     * Callback interface for lyrics results.
     * All methods called on main thread.
     */
    interface LyricsCallback {
        fun onMetadataRepaired(title: String?, artist: String?) {}

        /** Called when lyrics are ready to display */
        fun onLyricsFound(result: LyricsResult)

        /** Called when a better version is found during background search */
        fun onLyricsUpgraded(betterResult: LyricsResult)

        /** Called when all providers exhausted with no result */
        fun onLyricsNotFound(reason: String)

        /** Called when track is detected as instrumental */
        fun onInstrumental()

        /** Called when a provider completes execution */
        fun onProviderResult(providerName: String, result: LyricsResult?) {}

        /** Optional status update during search */
        fun onSearchStatus(message: String) {}
    }

    init {
        val scorer = ConfidenceScorer()
        this.decisionEngine = LyricsDecisionEngine(scorer)
        this.backgroundExecutor = Executors.newSingleThreadExecutor { r ->
            val t = Thread(r, "LyricsFetchManager")
            t.isDaemon = true
            t
        }

        // Build providers
        val providers = createProviders(httpClient)
        this.router = ProviderRouter(providers, scorer, providerStats)
    }

    companion object {
        private const val TAG = "LyricsFetchManager"

        @Volatile
        private var instance: LyricsFetchManager? = null

        @JvmStatic
        fun getInstance(context: Context): LyricsFetchManager {
            return instance ?: synchronized(this) {
                instance ?: LyricsFetchManager(context.applicationContext).also { instance = it }
            }
        }

    }

    /**
     * Fetch lyrics for a song. This is the main entry point.
     * Automatically checks cache, repairs metadata, searches providers, scores
     * results.
     */
    @Synchronized
    fun fetchLyrics(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long,
        filePath: String?,
        callback: LyricsCallback,
        videoId: String? = null,
        refind: Boolean = false
    ) {
        // Cancel any ongoing fetch
        cancelCurrent()
        cancelled.set(false)
        val generation = requestGeneration.get()
        val currentCallback = object : LyricsCallback {
            private fun active() = generation == requestGeneration.get() && !cancelled.get()
            override fun onMetadataRepaired(title: String?, artist: String?) {
                if (active()) callback.onMetadataRepaired(title, artist)
            }
            override fun onLyricsFound(result: LyricsResult) { if (active()) callback.onLyricsFound(result) }
            override fun onLyricsUpgraded(betterResult: LyricsResult) { if (active()) callback.onLyricsUpgraded(betterResult) }
            override fun onLyricsNotFound(reason: String) { if (active()) callback.onLyricsNotFound(reason) }
            override fun onInstrumental() { if (active()) callback.onInstrumental() }
            override fun onProviderResult(providerName: String, result: LyricsResult?) {
                if (active()) callback.onProviderResult(providerName, result)
            }
            override fun onSearchStatus(message: String) { if (active()) callback.onSearchStatus(message) }
        }
        startFetch(title, artist, album, durationMs, filePath, currentCallback, videoId, refind)
    }

    private fun startFetch(
        title: String, artist: String, album: String?, durationMs: Long, filePath: String?,
        callback: LyricsCallback, videoId: String?, refind: Boolean
    ) {
        // Launch pipeline on background thread to prevent UI freeze during cache I/O
        currentFetch = backgroundExecutor.submit {
            if (isCancelled()) return@submit

            // Repair metadata
            val track = metadataRepair.repair(title, artist, album, durationMs, filePath, videoId)
            currentTrackKey = track.getCacheKey()
            val repairedTitle = track.rawTitle.takeIf { it.isNotBlank() && LocalTrackMetadata.knownTitle(title) == null }
            val repairedArtist = track.rawArtist.takeIf { it.isNotBlank() && ArtistCredit.known(artist) == null }
            if (repairedTitle != null || repairedArtist != null) {
                mainHandler.post { callback.onMetadataRepaired(repairedTitle, repairedArtist) }
            }

            customLyrics.awaitLoaded()
            if (isCancelled()) return@submit
            val offlineOnly = appSettings.getBoolean("offline_only_mode", false)
            if (refind && !offlineOnly) {
                cacheManager.evict(track)
                router.resetFailures()
            }
            customLyrics.loadCustomLyrics(track.getCacheKey())?.let { content ->
                val custom = LyricsResult(syncedLyrics = content, providerName = "Custom", confidence = 1f,
                    matchedTitle = track.cleanedTitle, matchedArtist = track.cleanedArtist).prepareParsedLines()
                mainHandler.post { callback.onProviderResult("Custom", custom); callback.onLyricsFound(custom) }
                if (shouldSearchProvidersForSavedLyrics(refind, offlineOnly)) {
                    launchBackgroundUpgrade(track, custom, callback, explicit = true)
                }
                return@submit
            }
            CustomLyricsStorage.findSidecarLyrics(filePath)?.let { sidecar ->
                mainHandler.post { callback.onProviderResult("Sidecar", sidecar); callback.onLyricsFound(sidecar) }
                if (shouldSearchProvidersForSavedLyrics(refind, offlineOnly)) {
                    launchBackgroundUpgrade(track, sidecar, callback, explicit = true)
                }
                return@submit
            }
            offlineKeys(track).firstNotNullOfOrNull { OfflineLyricsStorage.loadOffline(appContext, it) }?.let { offline ->
                // Keep the backup selectable even when its original provider returns no match.
                mainHandler.post {
                    callback.onProviderResult(if (refind) "Offline" else offline.providerName.orEmpty(), offline)
                    callback.onLyricsFound(offline)
                }
                val needsCompletenessReview = offline.isWordByWord &&
                    offline.lyricsQualityReviewVersion < LyricsCompleteness.CURRENT_REVIEW_VERSION
                if (shouldSearchProvidersForSavedLyrics(refind, offlineOnly) ||
                    (!offlineOnly && !dataSaverEnabled() && needsCompletenessReview)) {
                    launchBackgroundUpgrade(track, offline, callback, explicit = refind)
                }
                return@submit
            }
            telemetry.logSearchStart(track)

            // Check cache first (fully safe on background thread)
            val cached = cacheManager.get(track)
            if (cached != null) {
                val decision = decisionEngine.decideFetch(cached, false, allowBackgroundUpgrade = !offlineOnly && !dataSaverEnabled())

                when (decision) {
                    LyricsDecisionEngine.FetchDecision.USE_CACHE -> {
                        telemetry.logCacheStatus("HIT", "confidence=${cached.confidence}")
                        telemetry.logResult(cached, "CACHE_HIT")
                        mainHandler.post {
                            callback.onProviderResult(cached.providerName.orEmpty(), cached)
                            if (cached.isInstrumental && !cached.hasLyrics()) callback.onInstrumental()
                            else callback.onLyricsFound(cached)
                        }
                        return@submit
                    }

                    LyricsDecisionEngine.FetchDecision.USE_CACHE_AND_SEARCH_BACKGROUND -> {
                        telemetry.logCacheStatus("HIT_RECHECK", "showing cached, searching providers for fuller lyrics")
                        mainHandler.post {
                            callback.onProviderResult(cached.providerName.orEmpty(), cached)
                            callback.onLyricsFound(cached)
                        }
                        // Continue to background search for synced upgrade
                        launchBackgroundUpgrade(track, cached, callback)
                        return@submit
                    }

                    else -> {
                        // For FETCH or SKIP_NEGATIVE_CACHE, continue pipeline execution
                    }
                }
            }

            if (offlineOnly) {
                val embedded = EmbeddedLyricsProvider().search(track)
                mainHandler.post {
                    if (embedded == null) callback.onLyricsNotFound("No lyrics saved for offline playback")
                    else {
                        callback.onProviderResult(embedded.providerName.orEmpty(), embedded)
                        callback.onLyricsFound(embedded)
                    }
                }
                return@submit
            }
            // Check negative cache
            if (cacheManager.isNegativeCacheActive(track)) {
                telemetry.logCacheStatus("NEGATIVE_ACTIVE", "skipping search")
                telemetry.logFailure("Negative cache active")
                mainHandler.post { callback.onLyricsNotFound("Recently searched, no lyrics available") }
                return@submit
            }

            telemetry.logCacheStatus("MISS", null)

            if (isCancelled()) return@submit

            mainHandler.post { callback.onSearchStatus("Searching multiple sources…") }

            var published: LyricsResult? = null
            val initial = searchProviders(track) { provider, res ->
                mainHandler.post { callback.onProviderResult(provider, res) }
                if (res != null && res.hasLyrics() && res.confidence >= ConfidenceScorer.THRESHOLD_SHOW) {
                    val previous = published
                    val decision = decisionEngine.decide(res, previous)
                    if (decision == LyricsDecisionEngine.Decision.ACCEPT ||
                        decision == LyricsDecisionEngine.Decision.SHOW_AND_CONTINUE ||
                        decision == LyricsDecisionEngine.Decision.REPLACE_UNSYNCED ||
                        decision == LyricsDecisionEngine.Decision.REPLACE_WITH_WORD_BY_WORD) {
                        published = res
                        mainHandler.post { if (previous == null) callback.onLyricsFound(res) else callback.onLyricsUpgraded(res) }
                    }
                }
            }
            if (isCancelled()) return@submit

            val result = published ?: decisionEngine.resolveSearch(initial) { deepSearch(track) }
            if (isCancelled()) return@submit
            when (decisionEngine.decide(result, null)) {
                LyricsDecisionEngine.Decision.ACCEPT,
                LyricsDecisionEngine.Decision.SHOW_AND_CONTINUE -> {
                    val accepted = requireNotNull(result)
                    accepted.lyricsQualityReviewVersion = LyricsCompleteness.CURRENT_REVIEW_VERSION
                    cacheManager.put(track, accepted)
                    saveOffline(track, accepted)
                    telemetry.logResult(accepted, "ACCEPTED")
                    if (published == null) mainHandler.post { callback.onLyricsFound(accepted) }
                    // This cold search already ran every provider. Only an unsynced cache hit
                    // needs a background upgrade round, not a second identical cold race.
                }
                LyricsDecisionEngine.Decision.MARK_INSTRUMENTAL -> {
                    cacheManager.put(track, result)
                    telemetry.logResult(result, "INSTRUMENTAL")
                    mainHandler.post { callback.onInstrumental() }
                }
                else -> {
                    cacheManager.putNegative(track)
                    telemetry.logFailure("No matching lyrics found")
                    mainHandler.post { callback.onLyricsNotFound("No matching lyrics found") }
                }
            }
        }
    }

    /**
     * Retry lyrics search — clears negative cache and forces full refetch.
     */
    fun retryLyrics(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long,
        filePath: String?,
        callback: LyricsCallback,
        videoId: String? = null
    ) {
        fetchLyrics(title, artist, album, durationMs, filePath, callback, videoId, refind = true)
    }

    /**
     * Cancel the current fetch operation (e.g., when song changes).
     */
    @Synchronized
    fun cancelCurrent() {
        requestGeneration.incrementAndGet()
        cancelled.set(true)
        httpClient.cancelAll()
        currentFetch?.let {
            if (!it.isDone) {
                it.cancel(true)
                Log.d(TAG, "Cancelled current fetch")
            }
        }
    }

    /**
     * Deep search: retry with alternate query formulations.
     */
    private fun deepSearch(track: TrackMetadata): LyricsResult? {
        if (isCancelled()) return null

        val queries = normalizer.generateQueries(track)
        telemetry.logQueries(queries)

        // Skip first query (already tried) and try remaining
        for (i in 1 until queries.size) {
            if (isCancelled()) break
            val q = queries[i]
            val altTrack = TrackMetadata(
                rawTitle = q[1],
                rawArtist = q[0],
                cleanedTitle = q[1],
                cleanedArtist = q[0],
                durationMs = track.durationMs,
                filePath = track.filePath,
                version = track.version,
                detectedLanguage = track.detectedLanguage
            )

            val result = searchProviders(altTrack)
            if (decisionEngine.decide(result, null) == LyricsDecisionEngine.Decision.MARK_INSTRUMENTAL) {
                return result
            }
            if (result != null && result.hasLyrics()) {
                val confidence = result.confidence
                if (confidence >= ConfidenceScorer.THRESHOLD_SHOW) {
                    return result
                }
            }
        }

        return null
    }

    /**
     * Background search for better lyrics while currently showing lower-quality.
     * Handles: unsynced → synced, synced → word-by-word.
     */
    private fun launchBackgroundUpgrade(
        track: TrackMetadata,
        current: LyricsResult,
        callback: LyricsCallback,
        explicit: Boolean = false
    ) {
        if (isCancelled() || (!explicit && dataSaverEnabled()) || appSettings.getBoolean("offline_only_mode", false)) return

        Log.d(TAG, "Background upgrade search (current: synced=${current.isSynced}, wordByWord=${current.isWordByWord})...")

        // Search all providers for a better result
        val result = searchProviders(track) { provider, res ->
            mainHandler.post { callback.onProviderResult(provider, res) }
        }

        if (isCancelled()) return

        if (result != null && result.hasLyrics() && result.confidence >= ConfidenceScorer.THRESHOLD_SHOW) {
            val decision = decisionEngine.decide(result, current)
            if (decision == LyricsDecisionEngine.Decision.REPLACE_UNSYNCED ||
                decision == LyricsDecisionEngine.Decision.REPLACE_WITH_WORD_BY_WORD ||
                decision == LyricsDecisionEngine.Decision.ACCEPT
            ) {
                result.lyricsQualityReviewVersion = LyricsCompleteness.CURRENT_REVIEW_VERSION
                cacheManager.put(track, result)
                saveOffline(track, result)
                telemetry.logResult(result, "BACKGROUND_UPGRADE")
                mainHandler.post { callback.onLyricsUpgraded(result) }
                return
            }
        }
        if (current.isWordByWord && current.lyricsQualityReviewVersion < LyricsCompleteness.CURRENT_REVIEW_VERSION) {
            current.lyricsQualityReviewVersion = LyricsCompleteness.CURRENT_REVIEW_VERSION
            cacheManager.put(track, current)
            saveOffline(track, current)
        }
    }

    private fun searchProviders(
        track: TrackMetadata,
        onProviderResult: (String, LyricsResult?) -> Unit = { _, _ -> }
    ): LyricsResult? = try {
        router.searchAll(track, track.detectedLanguage, onProviderResult = onProviderResult)
    } finally {
        // Interrupting a provider Future does not reliably interrupt a socket body read.
        // The manager serializes rounds, so these calls belong to the round just completed.
        httpClient.cancelAll()
    }

    private fun offlineKeys(track: TrackMetadata) = listOf(
        OfflineLyricsStorage.trackKey(track.videoId, track.cleanedArtist, track.cleanedTitle),
        OfflineLyricsStorage.trackKey(null, track.cleanedArtist, track.cleanedTitle)
    ).distinct()

    /** A download must not replace the current player's lyric request or cancel its sockets. */
    internal suspend fun lyricsForDownload(title: String, artist: String, album: String?, durationMs: Long, videoId: String, networkAllowed: Boolean): String? {
        if (!LyricsQolPreferences.load(appSettings).offlineLyrics) return null
        return kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
            val track = metadataRepair.repair(title, artist, album, durationMs, null, videoId)
            customLyrics.awaitLoaded()
            customLyrics.loadCustomLyrics(track.getCacheKey())?.let { return@runInterruptible it }
            val cached = offlineKeys(track).firstNotNullOfOrNull { OfflineLyricsStorage.loadOffline(appContext, it) } ?: cacheManager.get(track)
            val result = if (cached != null) cached else {
                if (!networkAllowed || cacheManager.isNegativeCacheActive(track)) return@runInterruptible null
                val session = LyricsHttpSession()
                val search = ProviderRouter(createProviders(session), ConfidenceScorer(), providerStats)
                try {
                    search.searchAll(track, track.detectedLanguage)
                        ?.takeIf { it.hasLyrics() && it.confidence >= ConfidenceScorer.THRESHOLD_SHOW }
                        ?.also {
                            it.lyricsQualityReviewVersion = LyricsCompleteness.CURRENT_REVIEW_VERSION
                            cacheManager.put(track, it)
                            saveOffline(track, it)
                        }
                } finally {
                    session.cancelAll()
                    search.shutdown()
                }
            }
            result?.syncedLyrics ?: result?.plainLyrics
        }
    }

    private fun saveOffline(track: TrackMetadata, result: LyricsResult) {
        if (LyricsQolPreferences.load(appSettings).offlineLyrics && result.hasLyrics()) {
            try {
                offlineKeys(track).forEach { key ->
                    OfflineLyricsStorage.save(java.io.File(appContext.filesDir, "offline_lyrics"), key, result)
                }
            }
            catch (error: java.io.IOException) { Log.w(TAG, "Offline lyrics could not be saved", error) }
        }
    }

    private fun createProviders(client: LyricsHttpSession): List<LyricsProvider> {
        val providers = ArrayList<LyricsProvider>()

        // ═══════════════════════════════════════════
        // LOCAL PROVIDERS (no network, highest priority)
        // ═══════════════════════════════════════════
        providers.add(EmbeddedLyricsProvider())
        providers.add(com.lumen.audio.data.lyrics.providers.KouzuLyricsProvider())
        providers.add(com.lumen.audio.data.lyrics.providers.DeezerProvider(client))
        providers.add(com.lumen.audio.data.lyrics.providers.LrcRedProvider(client))
        providers.add(com.lumen.audio.data.lyrics.providers.NetEaseProvider(client))
        providers.add(com.lumen.audio.data.lyrics.providers.QQMusicProvider(client))
        val unified = com.lumen.audio.data.lyrics.providers.UnifiedLyrics(appContext)
        providers.addAll(com.lumen.audio.data.lyrics.providers.UnifiedLyrics.Source.entries.map(unified::provider))
        providers.addAll(com.lumen.audio.data.lyrics.providers.PaxsenixCaptionProvider.entries)
        providers.add(com.lumen.audio.data.lyrics.providers.UnisonLyricsProvider())
        providers.add(com.lumen.audio.data.lyrics.providers.SimpMusicProvider())
        providers.add(com.lumen.audio.data.lyrics.providers.BetterLyricsProvider())
        providers.add(com.lumen.audio.data.lyrics.providers.BiniLyricsProvider())
        providers.add(com.lumen.audio.data.lyrics.providers.KugouProvider())
        providers.add(com.lumen.audio.data.lyrics.providers.YouLyPlusProvider())

        // ═══════════════════════════════════════════
        // YOUTUBE MUSIC PROVIDER (official source, highest network priority)
        // ═══════════════════════════════════════════
        providers.add(com.lumen.audio.data.lyrics.providers.YouTubeMusicLyricsProvider())



        // ═══════════════════════════════════════════
        // LINE-BY-LINE PROVIDERS (standard sync)
        // ═══════════════════════════════════════════

        // LRCLIB — best open-source baseline
        val lrcLibApi = Retrofit.Builder()
            .baseUrl("https://lrclib.net/")
            .callFactory(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(LrcLibApi::class.java)
        providers.add(LrcLibProvider(lrcLibApi))

        // SyncLRC — alternative high-fidelity provider
        fun syncLrcApi(baseUrl: String) = Retrofit.Builder()
            .baseUrl(baseUrl)
            .callFactory(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(com.lumen.audio.data.lyrics.SyncLrcApi::class.java)
        providers.add(com.lumen.audio.data.lyrics.providers.SyncLrcProvider(
            syncLrcApi("https://api.synclrc.dev/"), syncLrcApi("https://synclrc.dev/")
        ))

        // Paxsenix Multi-Provider API
        val paxsenixApi = Retrofit.Builder()
            .baseUrl("https://lyrics.paxsenix.org/")
            .callFactory(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(com.lumen.audio.data.lyrics.PaxsenixApi::class.java)

        providers.add(com.lumen.audio.data.lyrics.providers.paxsenix.PaxsenixAppleMusicProvider(paxsenixApi))
        providers.add(com.lumen.audio.data.lyrics.providers.paxsenix.PaxsenixSpotifyProvider(paxsenixApi))
        providers.add(com.lumen.audio.data.lyrics.providers.paxsenix.PaxsenixMusixmatchProvider(paxsenixApi))
        providers.add(com.lumen.audio.data.lyrics.providers.paxsenix.PaxsenixYoutubeProvider(paxsenixApi))

        Log.d(TAG, "Initialized ${providers.size} lyrics providers")
        return providers
    }
}

internal fun shouldSearchProvidersForSavedLyrics(refind: Boolean, offlineOnly: Boolean): Boolean =
    refind && !offlineOnly
