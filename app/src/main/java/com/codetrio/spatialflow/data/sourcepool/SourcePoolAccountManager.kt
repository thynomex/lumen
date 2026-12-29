package com.codetrio.spatialflow.data.sourcepool

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.codetrio.spatialflow.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.ConcurrentHashMap

/** Temporary credentials live only in memory and expire with the owning session. */
object SourcePoolAccountManager {

    private const val TAG = "SourcePoolAccounts"
    // Community leases expire after the gateway feed TTL and retry after its failure delay.
    private const val CACHE_TTL_MS = SourcePoolAccountFeed.REFRESH_TTL_MS
    private const val ACCOUNT_COOLDOWN_MS = 10 * 60 * 1000L // 10 minutes
    private const val REPORT_DEDUPE_MS = 10 * 60 * 1000L
    private const val FEED_FAILURE_BACKOFF_MS = SourcePoolAccountFeed.RETRY_DELAY_MS

    private const val PREFS_NAME = "SpatialFlow_PoolCache"
    private const val KEY_TIDAL = "pool_tidal"
    private const val KEY_QOBUZ = "pool_qobuz"
    private const val KEY_DEEZER = "pool_deezer"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshLock = Mutex()
    @Volatile private var appContext: Context? = null
    @Volatile private var lastFeedFailureAt = 0L
    @Volatile private var generation = 0L
    @Volatile private var cached: Accounts? = null

    private data class Accounts(
        val tidal: List<TidalAccount>,
        val qobuz: List<QobuzToken>,
        val deezer: List<String>,
        val urls: List<String>,
        val expiresAt: Long,
        val lease: SourcePoolAccounts.Snapshot? = null
    ) {
        fun hasAccounts() = tidal.isNotEmpty() || qobuz.isNotEmpty() || deezer.isNotEmpty()
    }

    private val preferencesChanged = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == null || key in SourcePoolPolicy.preferenceKeys) {
            if (!SourcePoolPolicy.enabled(prefs)) SourcePoolAccounts.invalidate()
            appContext?.let { context ->
                scope.launch { SourcePoolRefreshWorker.schedulePeriodicRefresh(context) }
            }
        }
    }

    private val accountCooldownUntil = ConcurrentHashMap<String, Long>()
    private val reportDedupe = ConcurrentHashMap<String, Long>()

    data class TidalAccount(
        val id: Long = 0L,
        val token: String,
        val refreshToken: String?,
        val countryCode: String?,
        val premium: Boolean,
        val clientId: String? = null
    )

    fun init(context: Context) {
        appContext = context.applicationContext
        SourcePoolAccounts.attach(context.applicationContext)
        context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(preferencesChanged)
        // Older versions saved leases without a deadline or credential generation.
        // Never restore these entries, even if cleanup is interrupted by process death.
        scope.launch {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.contains(KEY_TIDAL) || prefs.contains(KEY_QOBUZ) || prefs.contains(KEY_DEEZER)) {
                prefs.edit {
                    remove(KEY_TIDAL)
                    remove(KEY_QOBUZ)
                    remove(KEY_DEEZER)
                }
            }
        }
    }

    @Synchronized
    internal fun invalidate() {
        generation++
        cached = null
        lastFeedFailureAt = 0L
        accountCooldownUntil.clear()
        reportDedupe.clear()
    }

    @Synchronized
    private fun current(): Accounts? {
        val value = cached ?: return null
        if (appContext?.let { !SourcePoolPolicy.enabled(it) } == true ||
            SystemClock.elapsedRealtime() >= value.expiresAt ||
            (value.lease != null && !SourcePoolAccounts.isCurrent(value.lease))) {
            cached = null
            return null
        }
        return value
    }

    @Synchronized
    private fun publish(context: Context, expected: Long, value: Accounts): Boolean {
        if (generation != expected || !SourcePoolPolicy.enabled(context)) return false
        if (value.lease != null && !SourcePoolAccounts.isCurrent(value.lease)) return false
        cached = value.takeIf { it.hasAccounts() }
        lastFeedFailureAt = if (cached == null) System.currentTimeMillis() else 0L
        return cached != null
    }

    private fun fromGateway(snapshot: SourcePoolAccounts.Snapshot) = Accounts(
        tidal = snapshot.tidal.map { acc ->
            TidalAccount(acc.poolId ?: 0L, acc.token, acc.refreshToken, acc.countryCode, acc.premium, acc.clientId)
        },
        qobuz = snapshot.qobuz.map { acc ->
            QobuzToken(
                token = acc.token,
                appId = acc.appId,
                appSecret = acc.appSecret,
                label = "Source Pool",
                subscription = if (acc.premium) "premium" else "",
                poolId = acc.poolId
            )
        },
        deezer = snapshot.deezerArls,
        urls = emptyList(),
        expiresAt = SystemClock.elapsedRealtime() + CACHE_TTL_MS,
        lease = snapshot
    )

    fun noteAccountFailure(service: String, id: Long) {
        if (id <= 0L) return
        accountCooldownUntil["$service:$id"] = System.currentTimeMillis() + ACCOUNT_COOLDOWN_MS
        Log.w(TAG, "Account $service:$id placed in 10-minute cooldown")
    }

    fun noteAccountSuccess(service: String, id: Long) {
        if (id <= 0L) return
        accountCooldownUntil.remove("$service:$id")
    }

    fun isAccountInCooldown(service: String, id: Long): Boolean {
        if (id <= 0L) return false
        val until = accountCooldownUntil["$service:$id"] ?: return false
        return if (System.currentTimeMillis() < until) {
            true
        } else {
            accountCooldownUntil.remove("$service:$id")
            false
        }
    }

    fun reportAccount(service: String, id: Long, reportType: String = "dead") {
        val ctx = appContext ?: return
        val expected = generation
        val original = current() ?: return
        if (id <= 0L || !SourcePoolPolicy.enabled(ctx)) return
        val dedupeKey = "$service:$id"
        val now = System.currentTimeMillis()
        val lastReport = reportDedupe[dedupeKey]
        if (lastReport != null && now - lastReport < REPORT_DEDUPE_MS) return
        reportDedupe[dedupeKey] = now

        scope.launch {
            if (generation != expected || !SourcePoolPolicy.enabled(ctx)) return@launch
            val lease = original.lease
            if (lease != null) {
                if (!lease.contains(service, id)) return@launch
                SourcePoolAccounts.report(service, id, reportType, lease)
                val updated = SourcePoolAccounts.activeSnapshot() ?: return@launch
                publish(ctx, expected, fromGateway(updated))
            } else if (SourcePoolPolicy.hasDirectAccess) {
                // Never authorize a replacement from a late report. Drop the failed
                // record locally and let the next refresh supply an authoritative list.
                synchronized(this@SourcePoolAccountManager) {
                    if (current() !== original) return@launch
                    cached = when (service) {
                        "tidal" -> original.copy(tidal = original.tidal.filterNot { it.id == id })
                        "qobuz" -> original.copy(qobuz = original.qobuz.filterNot { it.poolId == id })
                        else -> null
                    }
                }
                SourcePoolClient.postReport(ctx, service, id, reportType)
            }
        }
    }

    private fun decryptClean(value: String?, key: javax.crypto.spec.SecretKeySpec?): String? {
        val dec = PoolCrypto.maybeDecryptWith(value, key)?.trim() ?: return null
        return dec.takeIf { it.isNotEmpty() && !it.startsWith("enc:1:") }
    }

    suspend fun refreshIfNeeded(context: Context? = null, force: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            val ctx = context?.applicationContext ?: appContext ?: return@withContext false
            refreshLock.withLock { refresh(ctx, force) }
        }

    private suspend fun refresh(ctx: Context, force: Boolean): Boolean {
        if (!SourcePoolPolicy.canRefresh(ctx)) {
            invalidate()
            return false
        }
        if (!force && hasAccounts()) return true
        if (!force && isInFailureBackoff()) return false
        val expected = generation
        if (force) cached = null
        try {
            if (SourcePoolAccounts.hasPersonalToken(ctx)) {
                if (!SourcePoolAccounts.refresh(ctx, force)) {
                    if (expected == generation) lastFeedFailureAt = System.currentTimeMillis()
                    return false
                }
                val lease = SourcePoolAccounts.activeSnapshot() ?: return false
                return publish(ctx, expected, fromGateway(lease))
            }

            if (!SourcePoolPolicy.hasDirectAccess) return false
            val apiKey = BuildConfig.SOURCE_POOL_KEY.trim()
            val feedResult = SourcePoolClient.fetchSourcesFeed(ctx)
            val feed = feedResult.getOrNull()
            if (feed == null) {
                if (expected == generation) lastFeedFailureAt = System.currentTimeMillis()
                Log.w(TAG, "Source Pool unavailable")
                return false
            }

            val derivedKey = PoolCrypto.deriveClientKey(apiKey)
            val activePool = feed.resolvedPool()

            // 1. Tidal Accounts
            val tidalList = mutableListOf<TidalAccount>()
            activePool.tidal?.accounts?.forEach { acc ->
                val decToken = decryptClean(acc.token, derivedKey) ?: return@forEach
                val decCountry = decryptClean(acc.countryCode, derivedKey) ?: "US"
                val decRefresh = decryptClean(acc.refreshToken, derivedKey)
                val decClientId = decryptClean(acc.clientId, derivedKey)
                tidalList.add(TidalAccount(acc.id, decToken, decRefresh, decCountry, acc.premium, decClientId))
            }

            // 2. Qobuz Accounts
            val qobuzList = mutableListOf<QobuzToken>()
            activePool.qobuz?.accounts?.forEach { acc ->
                val decToken = decryptClean(acc.token, derivedKey) ?: return@forEach
                val decAppId = decryptClean(acc.appId, derivedKey) ?: return@forEach
                val decSecret = decryptClean(acc.appSecret, derivedKey) ?: return@forEach
                val label = acc.note?.takeIf { it.isNotBlank() } ?: "Source Pool"
                qobuzList.add(
                    QobuzToken(
                        token = decToken,
                        appId = decAppId,
                        appSecret = decSecret,
                        label = label,
                        subscription = if (acc.premium) "premium" else "",
                        poolId = acc.id
                    )
                )
            }

            // 3. Deezer Accounts (reject truncated ARLs < 100 chars per spec)
            val deezerList = mutableListOf<String>()
            activePool.deezer?.accounts?.forEach { acc ->
                val decArl = decryptClean(acc.arl, derivedKey)?.takeIf { it.length >= 100 } ?: return@forEach
                deezerList.add(decArl)
            }

            val qobuzApis = activePool.qobuz?.apis
                ?.mapNotNull { it.baseUrl?.trim()?.trimEnd('/') }
                ?.filter { it.isNotBlank() }
                .orEmpty()
            currentCoroutineContext().ensureActive()
            val fresh = Accounts(tidalList, qobuzList, deezerList, qobuzApis, SystemClock.elapsedRealtime() + CACHE_TTL_MS)
            return publish(ctx, expected, fresh)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (expected == generation) lastFeedFailureAt = System.currentTimeMillis()
            Log.w(TAG, "Account refresh failed (${e.javaClass.simpleName})")
            return false
        }
    }

    fun hasAccounts(): Boolean = current()?.hasAccounts() == true

    fun isInFailureBackoff(): Boolean =
        (System.currentTimeMillis() - lastFeedFailureAt) < FEED_FAILURE_BACKOFF_MS

    fun canAttemptRefresh(): Boolean =
        !isInFailureBackoff() && !hasAccounts() &&
            (SourcePoolPolicy.gateway != null || SourcePoolPolicy.hasDirectAccess) &&
            appContext?.let { SourcePoolPolicy.enabled(it) } == true

    fun refreshAsync(context: Context? = null, force: Boolean = false) {
        scope.launch {
            refreshIfNeeded(context, force)
        }
    }

    fun getTidalAccounts(): List<TidalAccount> {
        return current()?.tidal.orEmpty().sortedWith(
            compareBy(
                { isAccountInCooldown("tidal", it.id) },
                { !it.premium }
            )
        )
    }

    fun getQobuzTokens(): List<QobuzToken> {
        return current()?.qobuz.orEmpty().sortedBy { isAccountInCooldown("qobuz", it.poolId ?: 0L) }
    }

    fun getDeezerArls(): List<String> = current()?.deezer.orEmpty()

    fun getQobuzApiBaseUrls(): List<String> = current()?.urls.orEmpty()
}
