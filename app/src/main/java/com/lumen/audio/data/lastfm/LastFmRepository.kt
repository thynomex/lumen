package com.lumen.audio.data.lastfm

import android.content.Context
import com.lumen.audio.data.db.MusicDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.URLEncoder

class LastFmRepository private constructor(context: Context) {
    private val application = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferences = application.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
    private fun readSettings() = LastFmSettings(
        preferences.getBoolean("lastfm_scrobbling_enabled", true), preferences.getBoolean("lastfm_now_playing_enabled", true),
        preferences.getBoolean("lastfm_sync_loved_tracks", true), preferences.getBoolean("lastfm_wifi_only", false),
        preferences.getInt("lastfm_threshold_percent", 50).coerceIn(30, 100))
    private val options = MutableStateFlow(readSettings())
    private val preferenceListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key.startsWith("lastfm_")) options.value = readSettings()
    }
    private val dao = MusicDatabase.getDatabase(application).pendingScrobbleDao()
    private val api: LastFmGateway = LastFmApiClient()
    private val network = LastFmNetworkMonitor(application)
    private val cache = LastFmCache(LastFmDiskCacheStorage(application.cacheDir))
    private val ready = CompletableDeferred<Unit>()
    private val authMutex = Mutex()
    private val refreshMutex = Mutex()
    private val fullRefreshMutex = Mutex()
    @Volatile private var secrets: LastFmCredentialStore? = null
    @Volatile private var revision: Long = 0
    @Volatile private var cachedTop: Map<String, List<LastFmTrack>> = emptyMap()
    private var user: LastFmUser? = null

    private val loggedIn = MutableStateFlow(false)
    val isLoggedIn = loggedIn.asStateFlow()
    private val name = MutableStateFlow("")
    val username = name.asStateFlow()
    private val avatar = MutableStateFlow<String?>(null)
    val avatarUrl = avatar.asStateFlow()
    private val count = MutableStateFlow(0L)
    val scrobbleCount = count.asStateFlow()
    private val recent = MutableStateFlow<List<LastFmTrack>>(emptyList())
    val recentTracks = recent.asStateFlow()
    private val loved = MutableStateFlow<List<LastFmTrack>>(emptyList())
    val lovedTracks = loved.asStateFlow()
    private val top = MutableStateFlow<List<LastFmTrack>>(emptyList())
    val topTracks = top.asStateFlow()
    private val period = MutableStateFlow(LastFmPeriod.MONTH)
    val topTracksPeriod = period.asStateFlow()
    val pendingScrobblesCount = dao.countFlow().stateIn(scope, SharingStarted.Eagerly, 0)
    val isScrobblingEnabled = option { it.scrobblingEnabled }
    val isNowPlayingEnabled = option { it.nowPlayingEnabled }
    val isSyncLovedTracks = option { it.syncLovedTracks }
    val isWifiOnly = option { it.wifiOnly }
    val thresholdPercent = option { it.thresholdPercent }
    private val loading = MutableStateFlow(0)
    val isLoading: StateFlow<Boolean> = loading.map { it > 0 }.stateIn(scope, SharingStarted.Eagerly, false)
    private val error = MutableStateFlow<String?>(null)
    val errorMessage = error.asStateFlow()
    private val credentialsPresent = MutableStateFlow(false)
    val hasApiCredentials = credentialsPresent.asStateFlow()

    val engine = LastFmScrobbleEngine(dao, api, {
        val store = secrets
        val credentials = store?.credentials()
        val session = store?.session()
        if (credentials != null && session != null) LastFmAccess(credentials, session) else null
    }, options, network.state, scope, onError = { error.value = it })

    init {
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        scope.launch {
            try {
                val old = application.getSharedPreferences("lastfm_settings", Context.MODE_PRIVATE)
                val previous = old.all
                if (previous.isNotEmpty()) {
                    val edit = preferences.edit()
                    for ((from, to) in mapOf("scrobbling" to "lastfm_scrobbling_enabled", "nowPlaying" to "lastfm_now_playing_enabled",
                        "loved" to "lastfm_sync_loved_tracks", "wifiOnly" to "lastfm_wifi_only", "threshold" to "lastfm_threshold_percent")) {
                        if (preferences.contains(to)) continue
                        when (val value = previous[from]) {
                            is Boolean -> edit.putBoolean(to, value)
                            is Int -> edit.putInt(to, value.coerceIn(30, 100))
                        }
                    }
                    if (edit.commit()) old.edit().clear().commit()
                    options.value = readSettings()
                }
                val defaults = runCatching { LastFmApiCredentials(com.lumen.audio.BuildConfig.LASTFM_API_KEY,
                    com.lumen.audio.BuildConfig.LASTFM_API_SECRET) }.getOrNull()
                secrets = LastFmCredentialStore(AndroidLastFmCipher(), AndroidLastFmSecretStorage(application), defaults)
                secrets?.migrateFrom(preferences)
                credentialsPresent.value = secrets?.credentials() != null
                val session = secrets?.session()?.takeIf { credentialsPresent.value }
                loggedIn.value = session != null
                name.value = session?.username.orEmpty()
                session?.let { restoreCache(it.username) }
                if (secrets?.requiresReauthentication == true) error.value = "Encrypted credentials were reset. Please set up Last.fm again."
                if (!network.hasPermission) error.value = "Network access monitoring needs ACCESS_NETWORK_STATE in the app manifest."
                ready.complete(Unit)
                engine.requestFlush()
                if (session != null) refreshAll()
            } catch (_: Exception) {
                error.value = "Last.fm secure storage could not be opened."
                ready.complete(Unit)
            }
        }
        scope.launch {
            ready.await()
            network.state.map { it.connected }.distinctUntilChanged().collect { connected ->
                if (connected && loggedIn.value) refreshAll()
            }
        }
    }

    private fun <Value> option(transform: (LastFmSettings) -> Value): StateFlow<Value> =
        options.map(transform).stateIn(scope, SharingStarted.Eagerly, transform(options.value))

    suspend fun saveCustomApiCredentials(apiKey: String, apiSecret: String) = perform {
        authMutex.withLock {
            LastFmApiCredentials(apiKey.trim(), apiSecret.trim())
            engine.resetAccount {
                revision++
                store().saveCustomApiCredentials(apiKey.trim(), apiSecret.trim())
                credentialsPresent.value = true
                clearProfile()
            }
        }
    }

    fun getCustomApiKey(): String = secrets?.getCustomApiKey().orEmpty()
    fun getCustomApiSecret(): String = secrets?.getCustomApiSecret().orEmpty()
    fun getAuthUrl(): String {
        val key = secrets?.credentials()?.apiKey.orEmpty()
        require(key.isNotBlank()) { "Set up your Last.fm API credentials first." }
        return "https://www.last.fm/api/auth/?api_key=${URLEncoder.encode(key, "UTF-8")}&cb=${URLEncoder.encode("https://www.last.fm/", "UTF-8")}"
    }

    suspend fun loginWithToken(token: String) = login { credentials -> api.getSession(credentials, token.trim()) }
    suspend fun loginWithCredentials(username: String, password: String) = login { credentials -> api.getMobileSession(credentials, username.trim(), password) }
    suspend fun loginWithSessionKey(sessionKey: String) = login { credentials -> api.loginWithSessionKey(credentials, sessionKey.trim()) }

    private suspend fun login(authenticate: suspend (LastFmApiCredentials) -> LastFmSession) {
        perform {
            authMutex.withLock {
                val session = authenticate(credentials())
                val sameAccount = store().session()?.username?.equals(session.username, ignoreCase = true) == true
                engine.resetAccount(clearQueue = !sameAccount) {
                    revision++
                    store().saveSession(session)
                    clearProfile()
                    name.value = session.username
                    loggedIn.value = true
                }
            }
        }
        if (loggedIn.value) {
            fullRefreshMutex.withLock { }
            refreshAll()
        }
    }

    suspend fun logout() = perform {
        authMutex.withLock {
            engine.resetAccount {
                revision++
                store().clearSession()
                clearProfile()
            }
        }
    }

    suspend fun flushPendingScrobbles() = perform { engine.flushPendingScrobbles() }
    suspend fun refreshAll() {
        if (!fullRefreshMutex.tryLock()) return
        try {
            refreshUserInfo()
            refreshRecentTracks()
            refreshLovedTracks()
            refreshTopTracks()
        } finally { fullRefreshMutex.unlock() }
    }

    suspend fun refreshUserInfo() = refresh { credentials, username ->
        val result = api.getUserInfo(credentials, username)
        val commit: () -> Unit = { user = result; avatar.value = result.avatarUrl; count.value = result.scrobbleCount }
        commit
    }
    suspend fun refreshRecentTracks() = refresh { credentials, username ->
        val result = api.getRecentTracks(credentials, username)
        val commit: () -> Unit = { recent.value = result }
        commit
    }
    suspend fun refreshLovedTracks() = refresh { credentials, username ->
        val result = api.getLovedTracks(credentials, username)
        val commit: () -> Unit = { loved.value = result }
        commit
    }
    /** A direct Last.fm action is independent of the optional player-favorites sync setting. */
    suspend fun setLoved(track: LastFmTrack, value: Boolean) {
        val expected = revision
        refresh { credentials, username ->
            val session = authMutex.withLock {
                check(expected == revision)
                checkNotNull(store().session()?.takeIf { it.username == username })
            }
            check(!preferences.getBoolean("offline_only_mode", false) && network.state.value.permits(options.value.wifiOnly)) {
                "Connect to an allowed network to update loved tracks."
            }
            api.setLoved(credentials, session, track.name, track.artist, value)
            val commit: () -> Unit = {
                fun update(items: List<LastFmTrack>) = items.map { if (it.sameRecording(track)) it.copy(isLoved = value) else it }
                recent.value = update(recent.value)
                cachedTop = cachedTop.mapValues { update(it.value) }
                top.value = update(top.value)
                val rest = loved.value.filterNot { it.sameRecording(track) }
                loved.value = if (value) (listOf(track.copy(isLoved = true, isNowPlaying = false, playedAtSec = null)) + rest).take(50)
                    else rest
            }
            commit
        }
    }

    suspend fun refreshTopTracks() = refresh { credentials, username ->
        val selected = period.value
        val result = api.getTopTracks(credentials, username, selected)
        val commit: () -> Unit = {
            cachedTop = cachedTop + (selected.wireValue to result)
            if (selected == period.value) top.value = result
        }
        commit
    }

    private suspend fun refresh(fetch: suspend (LastFmApiCredentials, String) -> (() -> Unit)) = perform {
        refreshMutex.withLock {
            val account = authMutex.withLock {
                store().session()?.let { Triple(credentials(), it.username, revision) }
            } ?: return@withLock
            val commit = fetch(account.first, account.second)
            authMutex.withLock {
                if (account.third == revision && loggedIn.value) {
                    commit()
                    try { cache.write(LastFmCacheSnapshot(username = name.value, savedAtMs = System.currentTimeMillis(), user = user, recent = recent.value, loved = loved.value, top = cachedTop)) }
                    catch (_: Exception) { error.value = "Last.fm loaded, but its offline cache could not be saved." }
                }
            }
        }
    }

    fun setTopTracksPeriod(value: LastFmPeriod) {
        if (period.value == value) return
        period.value = value
        top.value = cachedTop[value.wireValue].orEmpty()
        scope.launch { refreshTopTracks() }
    }

    fun setScrobblingEnabled(value: Boolean) = updateSettings("lastfm_scrobbling_enabled", value) { it.copy(scrobblingEnabled = value) }
    fun setNowPlayingEnabled(value: Boolean) = updateSettings("lastfm_now_playing_enabled", value) { it.copy(nowPlayingEnabled = value) }
    fun setSyncLovedTracks(value: Boolean) = updateSettings("lastfm_sync_loved_tracks", value) { it.copy(syncLovedTracks = value) }
    fun setWifiOnly(value: Boolean) = updateSettings("lastfm_wifi_only", value) { it.copy(wifiOnly = value) }
    fun setThresholdPercent(value: Int) {
        val threshold = value.coerceIn(30, 100)
        options.update { it.copy(thresholdPercent = threshold) }
        preferences.edit().putInt("lastfm_threshold_percent", threshold).apply()
    }
    fun clearError() { error.value = null }

    private fun updateSettings(key: String, value: Boolean, transform: (LastFmSettings) -> LastFmSettings) {
        options.update(transform)
        preferences.edit().putBoolean(key, value).apply()
    }

    private suspend fun perform(block: suspend () -> Unit) = withContext(Dispatchers.IO) {
        ready.await()
        loading.update { it + 1 }
        try { block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (exception: LastFmApiException) { error.value = exception.message }
        catch (_: Exception) { error.value = "Last.fm could not complete this action. Check your setup and connection." }
        finally { loading.update { (it - 1).coerceAtLeast(0) } }
    }

    private fun store(): LastFmCredentialStore = checkNotNull(secrets) { "Last.fm secure storage is unavailable." }
    private fun credentials(): LastFmApiCredentials = checkNotNull(store().credentials()) { "Set up your Last.fm API credentials first." }

    private fun restoreCache(username: String) {
        val saved = cache.read(username) ?: return
        user = saved.user
        avatar.value = saved.user?.avatarUrl
        count.value = saved.user?.scrobbleCount ?: 0
        recent.value = saved.recent
        loved.value = saved.loved
        cachedTop = saved.top
        top.value = cachedTop[period.value.wireValue].orEmpty()
    }

    private fun clearProfile() {
        loggedIn.value = false
        name.value = ""
        avatar.value = null
        count.value = 0
        recent.value = emptyList()
        loved.value = emptyList()
        top.value = emptyList()
        cachedTop = emptyMap()
        user = null
        try { cache.clear() }
        catch (_: Exception) { error.value = "The previous Last.fm cache could not be removed." }
    }

    companion object {
        @Volatile private var instance: LastFmRepository? = null
        fun getInstance(context: Context): LastFmRepository = instance ?: synchronized(this) {
            instance ?: LastFmRepository(context).also { instance = it }
        }
    }
}
