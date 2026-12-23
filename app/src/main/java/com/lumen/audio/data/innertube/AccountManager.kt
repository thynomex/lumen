package com.lumen.audio.data.innertube

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.lumen.audio.viewmodel.FileSearchResultStore
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException

/**
 * Facilitates application authentication state holding user-facing identity tokens 
 * and enabling account sync state tracking.
 */
object AccountManager {

    private const val PREFS_NAME = "AppSettings"
    private const val KEY_COOKIE_DATA = "yt_cookies"
    private const val KEY_PAGE_ID = "yt_page_id"
    private const val KEY_SAVED_ACCOUNTS = "yt_saved_accounts_json"
    private const val KEY_SYNC_ENABLED = "sync_enabled"
    private const val KEY_SEARCH_PURGE_PENDING = "search_cache_purge_pending"
    private const val KEY_SEARCH_PURGE_REVISION = "search_cache_purge_revision"
    private val preferenceLock = Any()
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _sessionRevision = MutableStateFlow(0L)
    /** A nonsecret revision also clears UI caches across a logout followed by the same login. */
    val sessionRevision = _sessionRevision.asStateFlow()

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** Resume an interrupted logout purge before any search store can expose old files. */
    fun configure(context: Context): Deferred<Unit>? = synchronized(preferenceLock) {
        val prefs = getPrefs(context)
        if (!prefs.getBoolean(KEY_SEARCH_PURGE_PENDING, false)) return@synchronized null
        val revision = prefs.getLong(KEY_SEARCH_PURGE_REVISION, 0L)
        finishPurge(context.applicationContext, revision, FileSearchResultStore.purgeDirectory(
            File(context.cacheDir, FileSearchResultStore.DIRECTORY_NAME)))
    }

    fun isLoggedIn(context: Context): Boolean {
        return !getAuthCookie(context).isNullOrEmpty()
    }

    fun getAccountName(context: Context): String {
        return if (isLoggedIn(context)) "Connected Account" else "Guest User"
    }

    fun getAuthCookie(context: Context): String? {
        return getPrefs(context).getString(KEY_COOKIE_DATA, null)
    }

    /** Accepts a complete Cookie header, copied cookie pairs, or a raw SAPISID value. */
    fun parseAndNormalizeCookie(rawInput: String): String {
        var cleaned = rawInput.trim()
        if (cleaned.startsWith("Cookie:", ignoreCase = true)) cleaned = cleaned.substringAfter(':').trim()
        cleaned = cleaned.removeSurrounding("\"").removeSurrounding("'").trim()
        val pairs = cleaned.lines().flatMap { it.split(';') }
            .map(String::trim).filter { it.isNotEmpty() && '=' in it }
        if (pairs.isNotEmpty()) return pairs.joinToString("; ")
        return if (cleaned.isNotBlank() && '=' !in cleaned) {
            "SAPISID=$cleaned; __Secure-3PAPISID=$cleaned"
        } else cleaned
    }

    fun hasEssentialCookies(cookie: String): Boolean {
        val names = cookie.split(';').mapNotNull { part ->
            part.substringBefore('=', "").trim().takeIf { '=' in part }?.uppercase()
        }.toSet()
        return names.any { it == "SAPISID" || it == "__SECURE-3PAPISID" || it == "SID" }
    }

    /** Validate a manually supplied session against the account API before persisting it. */
    suspend fun testAndSaveCookie(context: Context, rawCookie: String): Result<UserProfile> {
        val normalized = parseAndNormalizeCookie(rawCookie)
        if (normalized.isBlank()) return Result.failure(IllegalArgumentException("Cookie input cannot be empty."))
        if (!hasEssentialCookies(normalized)) {
            return Result.failure(IllegalArgumentException("Cookie string must include SAPISID, __Secure-3PAPISID, or SID."))
        }
        val previousCookie = InnerTubeClient.cookie
        val previousVisitorData = InnerTubeClient.visitorData
        return try {
            InnerTubeClient.cookie = normalized
            InnerTubeClient.visitorData = null
            val profile = YouTubeMusic.accountProfile().getOrThrow()
            saveLoginState(context, normalized)
            Result.success(profile)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            InnerTubeClient.cookie = previousCookie
            InnerTubeClient.visitorData = previousVisitorData
            Result.failure(error)
        }
    }

    fun isSyncEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SYNC_ENABLED, true)
    }

    fun saveLoginState(context: Context, cookie: String) {
        // Update persistent store
        getPrefs(context).edit {
            putString(KEY_COOKIE_DATA, cookie)
        }
        // Update immediate memory runtime in InnerTube facade
        InnerTubeClient.cookie = cookie
        InnerTubeClient.visitorData = null
        _sessionRevision.update { it + 1L }
    }

    fun setSyncEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit { putBoolean(KEY_SYNC_ENABLED, enabled) }
    }

    fun logout(context: Context): Deferred<Unit> {
        val purge = synchronized(preferenceLock) {
            val prefs = getPrefs(context)
            val revision = prefs.getLong(KEY_SEARCH_PURGE_REVISION, 0L) + 1L
            // Cookie removal and recovery intent share one atomic preference write. If a process
            // stops before deletion, startup keeps old files fenced until the purge completes.
            prefs.edit {
                remove(KEY_COOKIE_DATA)
                putBoolean(KEY_SEARCH_PURGE_PENDING, true)
                putLong(KEY_SEARCH_PURGE_REVISION, revision)
            }
            finishPurge(context.applicationContext, revision, FileSearchResultStore.purgeDirectory(
                File(context.cacheDir, FileSearchResultStore.DIRECTORY_NAME)))
        }
        // Wipe InnerTube runtime
        InnerTubeClient.cookie = null
        InnerTubeClient.visitorData = null
        _sessionRevision.update { it + 1L }
        return purge
    }

    fun getSavedAccounts(context: Context): List<SavedAccount> {
        val raw = getPrefs(context).getString(KEY_SAVED_ACCOUNTS, null) ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "")
                    val cookie = obj.optString("cookie", "")
                    if (id.isBlank() || cookie.isBlank()) continue
                    add(
                        SavedAccount(
                            id = id,
                            name = obj.optString("name", "Connected Account"),
                            handle = obj.optString("handle", "").takeIf { it.isNotBlank() },
                            email = obj.optString("email", "").takeIf { it.isNotBlank() },
                            avatarUrl = obj.optString("avatarUrl", "").takeIf { it.isNotBlank() },
                            cookie = cookie,
                            visitorData = obj.optString("visitorData", "").takeIf { it.isNotBlank() },
                            dataSyncId = obj.optString("dataSyncId", "").takeIf { it.isNotBlank() },
                            pageId = obj.optString("pageId", "").takeIf { it.isNotBlank() },
                            isActive = obj.optBoolean("isActive", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveAccounts(context: Context, accounts: List<SavedAccount>) {
        val arr = org.json.JSONArray()
        accounts.forEach { acc ->
            arr.put(org.json.JSONObject().apply {
                put("id", acc.id)
                put("name", acc.name)
                acc.handle?.let { put("handle", it) }
                acc.email?.let { put("email", it) }
                acc.avatarUrl?.let { put("avatarUrl", it) }
                put("cookie", acc.cookie)
                acc.visitorData?.let { put("visitorData", it) }
                acc.dataSyncId?.let { put("dataSyncId", it) }
                acc.pageId?.let { put("pageId", it) }
                put("isActive", acc.isActive)
            })
        }
        getPrefs(context).edit { putString(KEY_SAVED_ACCOUNTS, arr.toString()) }
    }

    fun switchChannel(
        context: Context,
        pageId: String?,
        channelName: String? = null,
        channelAvatar: String? = null
    ) {
        val cleanPageId = pageId?.takeIf { it.isNotBlank() }
        val cookie = getAuthCookie(context)
        getPrefs(context).edit {
            if (cleanPageId != null) putString(KEY_PAGE_ID, cleanPageId) else remove(KEY_PAGE_ID)
        }
        val currentAccounts = getSavedAccounts(context).map { acc ->
            if (acc.isActive) {
                acc.copy(
                    pageId = cleanPageId,
                    name = channelName?.takeIf { it.isNotBlank() } ?: acc.name,
                    avatarUrl = channelAvatar ?: acc.avatarUrl
                )
            } else {
                acc
            }
        }
        if (currentAccounts.isNotEmpty()) saveAccounts(context, currentAccounts)
        InnerTubeBase.syncSession(cookie = cookie, pageId = cleanPageId, force = true)
        _sessionRevision.update { it + 1L }
    }

    fun switchAccount(context: Context, accountId: String): Boolean {
        val accounts = getSavedAccounts(context)
        val target = accounts.firstOrNull { it.id == accountId } ?: return false
        val updated = accounts.map { it.copy(isActive = it.id == accountId) }
        saveAccounts(context, updated)
        getPrefs(context).edit {
            putString(KEY_COOKIE_DATA, target.cookie)
            if (!target.pageId.isNullOrBlank()) putString(KEY_PAGE_ID, target.pageId) else remove(KEY_PAGE_ID)
        }
        InnerTubeClient.cookie = target.cookie
        InnerTubeClient.visitorData = target.visitorData
        InnerTubeBase.syncSession(
            cookie = target.cookie,
            pageId = target.pageId,
            visitorData = target.visitorData,
            force = true
        )
        _sessionRevision.update { it + 1L }
        return true
    }

    private fun finishPurge(context: Context, revision: Long, deletion: Deferred<Unit>): Deferred<Unit> =
        persistenceScope.async {
            deletion.await()
            synchronized(preferenceLock) {
                val prefs = getPrefs(context)
                if (prefs.getBoolean(KEY_SEARCH_PURGE_PENDING, false) &&
                    prefs.getLong(KEY_SEARCH_PURGE_REVISION, 0L) == revision) {
                    if (!prefs.edit().remove(KEY_SEARCH_PURGE_PENDING).commit()) {
                        throw IOException("Unable to complete search cache purge marker")
                    }
                }
            }
        }
}
