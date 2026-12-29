package com.codetrio.spatialflow.data.sourcepool

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Hardware-backed secure handling and persistence for Source Pool API credentials.
 * Uses Android KeyStore with AES-256 GCM encryption.
 * Enforces zero-logging and zero-display policies.
 */
object SourcePoolSecurity {

    private const val ENCRYPTED_PREFS_NAME = "source_pool_encrypted_store"
    private const val PREF_KEY_TOKEN = "vault_atp_key"

    private const val TOKEN_ENDPOINT = "pool_token_endpoint"

    @Volatile
    private var cachedPrefs: SharedPreferences? = null

    private fun getPrefs(context: Context): SharedPreferences {
        return cachedPrefs ?: synchronized(this) {
            cachedPrefs ?: createEncryptedPrefs(context.applicationContext ?: context).also {
                cachedPrefs = it
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            context,
            ENCRYPTED_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    // Legacy keys have no authorized destination. Never send them automatically.
    fun readPoolToken(context: Context): String? {
        return try {
            val endpoint = SourcePoolPolicy.gateway ?: return null
            val prefs = getPrefs(context)
            if (prefs.getString(TOKEN_ENDPOINT, null) != endpoint) return null
            prefs.getString(PREF_KEY_TOKEN, null)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            android.util.Log.w("SourcePoolSecurity", "Unable to read personal pool token: ${e.javaClass.simpleName}")
            null
        }
    }

    internal fun writePoolToken(context: Context, token: String?) {
        val trimmed = token?.trim().orEmpty()
        val endpoint = SourcePoolPolicy.gateway
        require(trimmed.isEmpty() || endpoint != null) { "Configure an HTTPS gateway first" }
        val editor = getPrefs(context).edit()
        if (trimmed.isEmpty()) {
            editor.remove(PREF_KEY_TOKEN).remove(TOKEN_ENDPOINT)
        } else {
            editor.putString(PREF_KEY_TOKEN, trimmed).putString(TOKEN_ENDPOINT, endpoint)
        }
        check(editor.commit()) { "Could not update personal pool token" }
    }

    fun clearApiKey(context: Context) {
        synchronized(this) {
            try {
                writePoolToken(context, null)
            } finally {
                SourcePoolAccounts.invalidate()
            }
        }
    }
}
