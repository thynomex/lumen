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
