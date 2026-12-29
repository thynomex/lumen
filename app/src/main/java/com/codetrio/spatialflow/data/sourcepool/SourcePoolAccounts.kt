package com.codetrio.spatialflow.data.sourcepool

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import com.codetrio.spatialflow.data.network.NetworkHub
import com.codetrio.spatialflow.data.network.executeSuspended
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okio.ByteString.Companion.decodeBase64
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Leases community playback accounts from the Source Pool edge gateway. The feed carries one
 * encrypted blob per account; entries decrypt with a key derived from the bearer token used to
 * fetch the feed, so leased credentials only exist in memory after a successful, authorized read.
 */
object SourcePoolAccounts {
    private const val TAG = "SourcePoolAccounts"

    private const val MAX_ACCOUNTS_PER_PROVIDER = 128

    data class TidalAccount(
        val token: String, val refreshToken: String?, val countryCode: String, val premium: Boolean,
        val clientId: String? = null, val poolId: Long? = null
    )
    data class QobuzAccount(
        val token: String, val appId: String, val appSecret: String, val premium: Boolean, val poolId: Long? = null
    )

    class Snapshot internal constructor(
        val tidal: List<TidalAccount> = emptyList(),
        val qobuz: List<QobuzAccount> = emptyList(),
        val deezerArls: List<String> = emptyList(),
        val deezerPoolIds: Map<String, Long> = emptyMap()
    ) {
        internal val counts = Triple(tidal.size, qobuz.size, deezerArls.size)

        fun contains(service: String, id: Long): Boolean = when (service) {
            "tidal" -> tidal.any { it.poolId == id }
            "qobuz" -> qobuz.any { it.poolId == id }
            "deezer" -> id in deezerPoolIds.values
            else -> false
        }
    }

    private val feed = SourcePoolAccountFeed(CoroutineScope(SupervisorJob() + Dispatchers.IO), SystemClock::elapsedRealtime)
    val snapshot get() = feed.snapshot
    val counts get() = feed.counts
    /** Fresh lease snapshot, or null when the current lease window has expired. */
    fun activeSnapshot(): Snapshot? = feed.activeSnapshot()
    fun isCurrent(snapshot: Snapshot): Boolean = feed.isCurrent(snapshot)
    internal suspend fun <T> withSnapshot(snapshot: Snapshot, block: suspend (() -> Boolean) -> T?): T? =
        feed.withSnapshot(snapshot, block)

    fun gatewayBase(): String = SourcePoolPolicy.gateway.orEmpty()
    fun gatewayHosts(): List<String> = listOfNotNull(SourcePoolPolicy.gateway)

    fun hasPersonalToken(context: Context): Boolean = SourcePoolSecurity.readPoolToken(context) != null

    @Volatile private var application: Context? = null

    fun attach(context: Context) {
        application = context.applicationContext
    }

    private val httpClient: OkHttpClient by lazy {
        NetworkHub.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val client = SourcePoolLeaseClient(
        gateway = SourcePoolPolicy.gateway,
        readToken = {
            application?.takeIf { SourcePoolPolicy.enabled(it) }?.let(SourcePoolSecurity::readPoolToken)
        },
        now = SystemClock::elapsedRealtime,
        request = { request ->
            val response = httpClient.executeSuspended(request)
            response.use { res ->
                val body = res.body.readPoolText()
                SourcePoolLeaseClient.Response(res.code, body)
            }
        },
        logFailure = { service, id, status, error ->
            Log.w(TAG, "Account request failed (service=$service, id=$id, status=$status, error=${error?.javaClass?.simpleName})")
        }
    )

    suspend fun replacePersonalToken(context: Context, token: String?) = withContext(Dispatchers.IO) {
        synchronized(SourcePoolSecurity) {
            application = context.applicationContext
            SourcePoolSecurity.writePoolToken(context.applicationContext, token)
            invalidate()
        }
        SourcePoolRefreshWorker.schedulePeriodicRefresh(context)
    }

    internal fun invalidate() {
        feed.invalidate()
        client.reset()
        SourcePoolAccountManager.invalidate()
    }

    suspend fun refresh(context: Context, force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        application = context.applicationContext
        if (!SourcePoolPolicy.enabled(context) || !hasPersonalToken(context)) return@withContext false
        val prefs = context.applicationContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        try {
            feed.refresh({ !SourcePoolPolicy.enabled(prefs) }, force) { fetch(prefs) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Account refresh failed (${error.javaClass.simpleName})")
            false
        }
    }

    private suspend fun fetch(prefs: SharedPreferences): Snapshot? {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { settings, _ ->
            if (!SourcePoolPolicy.enabled(settings)) feed.invalidate()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        try {
            currentCoroutineContext().ensureActive()
            if (!SourcePoolPolicy.enabled(prefs)) return null
            return client.fetch()
        } finally {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    private fun freshSnapshot(): Snapshot? = feed.activeSnapshot()?.takeIf {
        it.tidal.isNotEmpty() || it.qobuz.isNotEmpty() || it.deezerArls.isNotEmpty()
    }

    suspend fun report(service: String, id: Long, reason: String) = report(service, id, reason, snapshot)

    internal suspend fun report(service: String, id: Long, reason: String, expectedSnapshot: Snapshot) = withContext(Dispatchers.IO) {
        val context = application ?: return@withContext
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (!SourcePoolPolicy.enabled(prefs)) return@withContext
        try {
            feed.withSnapshot(expectedSnapshot) { isCurrent ->
                if (!isCurrent() || !SourcePoolPolicy.enabled(prefs)) return@withSnapshot null
                val change = client.reportChange(service, id, reason, expectedSnapshot) ?: return@withSnapshot null
                if (SourcePoolPolicy.enabled(prefs)) {
                    feed.applyReport(expectedSnapshot, service, id, change.replacement ?: Snapshot())
                }
                null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Account report failed (service=$service, id=$id, error=${error.javaClass.simpleName})")
        }
    }

    /** Reports using whichever snapshot is current so replacements land in the live lease. */
    suspend fun reportCurrent(service: String, id: Long, reason: String) {
        val current = freshSnapshot() ?: return
        if (!current.contains(service, id)) return
        report(service, id, reason, current)
    }

    fun hasAccount(service: String, id: Long): Boolean = freshSnapshot()?.contains(service, id) == true

    internal data class AccountPage(val snapshot: Snapshot, val nextAfter: Long?)

    internal fun parsePage(body: String, token: String, service: String): AccountPage {
        val root = JsonParser.parseString(body).asJsonObject
        val entries = root.getAsJsonArray("entries") ?: throw IOException("Missing Source Pool entries")
        if (entries.size() > MAX_ACCOUNTS_PER_PROVIDER) throw IOException("Too many Source Pool accounts")
        val key = feedKey(token)
        val tidal = linkedMapOf<Long, TidalAccount>()
        val qobuz = linkedMapOf<Long, QobuzAccount>()
        val deezer = linkedMapOf<Long, String>()
        entries.forEach { value ->
            if (!value.isJsonObject) return@forEach
            val entry = value.asJsonObject
            if (entry.text("kind") != "account" || entry.text("status") != "alive" || entry.text("service") != service) return@forEach
            val id = entry.text("id")?.toLongOrNull()?.takeIf { it > 0 } ?: return@forEach
            val account = decodeEntry(entry, key, service, id) ?: return@forEach
            account.tidal.firstOrNull()?.let { tidal.putIfAbsent(id, it) }
            account.qobuz.firstOrNull()?.let { qobuz.putIfAbsent(id, it) }
            account.deezerArls.firstOrNull()?.let { deezer.putIfAbsent(id, it) }
        }
        val cursor = root.text("nextAfter")?.toLongOrNull()?.takeIf { it > 0 }
        return AccountPage(Snapshot(tidal.values.toList(), qobuz.values.toList(), deezer.values.distinct(),
            deezer.entries.associate { it.value to it.key }), cursor)
    }

    internal fun parseReplacement(body: String, token: String, service: String, reportedId: Long): Snapshot? {
        val root = JsonParser.parseString(body).asJsonObject
        val replacement = root.get("replacement")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        if (replacement.text("service")?.let { it != service } == true ||
            replacement.text("kind")?.let { it != "account" } == true ||
            replacement.text("status")?.let { it != "alive" } == true) return null
        val id = if (replacement.has("id")) replacement.text("id")?.toLongOrNull()?.takeIf { it > 0 } ?: return null else reportedId
        return decodeEntry(replacement, feedKey(token), service, id)
    }

    private fun decodeEntry(entry: JsonObject, key: SecretKeySpec, service: String, id: Long): Snapshot? {
        val payload = entry.get("payload")?.takeIf { it.isJsonObject }?.asJsonObject ?: entry
        val fields = mutableMapOf<String, String>()
        for ((name, value) in payload.entrySet()) {
            if (!value.isJsonPrimitive) continue
            val raw = value.asString
            val plain = decrypt(raw, key)
            if (raw.startsWith("enc:1:") && plain == null) return null
            if (plain != null) fields[name] = plain
        }
        val premium = (fields["premium"] ?: entry.text("premium")).toBoolean()
        return when (service) {
            "tidal" -> {
                val access = fields["token"]?.takeIf(String::isNotBlank) ?: return null
                Snapshot(tidal = listOf(TidalAccount(access, fields["refreshToken"], fields["countryCode"] ?: "US",
                    premium, fields["clientId"], id)))
            }
            "qobuz" -> {
                val access = fields["token"]?.takeIf(String::isNotBlank) ?: return null
                val appId = fields["appId"]?.takeIf(String::isNotBlank) ?: return null
                val secret = fields["appSecret"]?.takeIf(String::isNotBlank) ?: return null
                Snapshot(qobuz = listOf(QobuzAccount(access, appId, secret, premium, id)))
            }
            "deezer" -> {
                val arl = fields["arl"]?.takeIf { it.length >= 100 } ?: return null
                Snapshot(deezerArls = listOf(arl), deezerPoolIds = mapOf(arl to id))
            }
            else -> null
        }
    }

    private fun JsonObject.text(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive }?.asString

    /** Feed blobs are AES-256-GCM with a key derived from the read token. */
    private fun feedKey(token: String): SecretKeySpec {
        val digest = MessageDigest.getInstance("SHA-256").digest("archivepool-client:$token".toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest, "AES")
    }

    private fun decrypt(value: String?, key: SecretKeySpec?): String? {
        if (value.isNullOrBlank()) return null
        if (!value.startsWith("enc:1:")) return value
        if (key == null) return null
        return runCatching {
            val parts = value.substring(6).split(':', limit = 2)
            if (parts.size != 2) return null
            val iv = parts[0].decodeBase64()?.toByteArray()?.takeIf { it.size == 12 } ?: return null
            val ciphertext = parts[1].decodeBase64()?.toByteArray() ?: return null
            val aes = Cipher.getInstance("AES/GCM/NoPadding")
            aes.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(aes.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotBlank() && !it.startsWith("enc:1:") }
    }
}
