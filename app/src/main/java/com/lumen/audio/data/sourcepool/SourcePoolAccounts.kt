package com.lumen.audio.data.sourcepool

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import com.lumen.audio.data.innertube.SharedHttpClients
import com.lumen.audio.data.innertube.awaitResponseText
import com.lumen.audio.data.lastfm.AndroidCredentialCipher
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.lumen.audio.data.innertube.InnerTubeHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.decodeBase64
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Personal Source Pool access tokens are kept in noBackupFilesDir and encrypted with a per-install Keystore key. */
private object SourcePoolSecurity {
    private val cipher = AndroidCredentialCipher("spatialflow.sourcepool.v1", "sourcepool.vault.v1")
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "source_pool_vault.v1"))

    @Synchronized fun read(context: Context): String? {
        val vault = file(context)
        val bytes = try {
            vault.readFully()
        } catch (missing: FileNotFoundException) {
            if (vault.baseFile.exists() || vault.baseFile.parentFile?.canRead() != true) throw missing
            return null
        }
        return cipher.decrypt(bytes).decodeToString().takeIf(String::isNotBlank)
            ?: throw IOException("Empty Source Pool token")
    }

    @Synchronized fun save(context: Context, token: String?) {
        val file = file(context)
        val trimmed = token?.trim().orEmpty()
        if (trimmed.isBlank()) {
            file.delete()
            if (read(context) != null) throw IOException("Could not remove the Source Pool token")
            return
        }
        val out = file.startWrite()
        try { out.write(cipher.encrypt(trimmed.encodeToByteArray())); file.finishWrite(out) }
        catch (failure: Exception) { file.failWrite(out); throw failure }
    }
}

/**
 * Leases community playback accounts from the Source Pool edge gateway. The feed carries one
 * encrypted blob per account; entries decrypt with a key derived from the bearer token used to
 * fetch the feed, so leased credentials only exist in memory after a successful, authorized read.
 */
object SourcePoolAccounts {
    private const val TAG = "SourcePoolAccounts"

    /** Community gateway used when the build ships no configured gateway URL. */
    const val GATEWAY_FALLBACK = "https://spatialflow-gateway.shubhamjkarande.workers.dev"
    private const val OFFLINE_MODE = "offline_only_mode"
    private const val MAX_FEED_BYTES = 1_048_576L
    private const val MAX_ACCOUNTS_PER_PROVIDER = 128
    private const val SIGN_SECRET = "sf_sec_e8b417d92f948c267a149021da"

    /** Shared read-only token used when the user has not stored a personal one. */
    private const val FALLBACK_TOKEN = "atp_de44e5ab70f5cf28a8bb30d8d427ea638321a41563b0b08b"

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
    }

    private val feed = SourcePoolAccountFeed(CoroutineScope(SupervisorJob() + Dispatchers.IO), SystemClock::elapsedRealtime)
    val snapshot get() = feed.snapshot
    val counts get() = feed.counts
    fun isCurrent(snapshot: Snapshot): Boolean = feed.isCurrent(snapshot)
    internal suspend fun <T> withSnapshot(snapshot: Snapshot, block: suspend (() -> Boolean) -> T?): T? =
        feed.withSnapshot(snapshot, block)

    fun gatewayBase(): String = com.lumen.audio.BuildConfig.COMMUNITY_GATEWAY_URL
        .trim().removeSuffix("/").takeIf(String::isNotBlank) ?: GATEWAY_FALLBACK

    fun personalToken(context: Context): String = SourcePoolSecurity.read(context) ?: FALLBACK_TOKEN

    fun hasPersonalToken(context: Context): Boolean = try {
        SourcePoolSecurity.read(context) != null
    } catch (_: Exception) {
        true
    }

    @Volatile private var application: Context? = null
    private val client = SourcePoolClient(
        hosts = { listOf(gatewayBase(), "https://archivepool.natune.workers.dev", "https://pool.natune.app").distinct() },
        readToken = { application?.let(::personalToken) ?: FALLBACK_TOKEN },
        fallbackToken = FALLBACK_TOKEN,
        now = SystemClock::elapsedRealtime,
        request = { request ->
            val signed = request.newBuilder().apply {
                application?.let { context -> signedHeaders(context).forEach { (name, value) -> header(name, value) } }
            }.build()
            try {
                SourcePoolClient.Response(200, SharedHttpClients.api.newCall(signed).awaitResponseText(maxBytes = MAX_FEED_BYTES))
            } catch (failure: InnerTubeHttpException) {
                SourcePoolClient.Response(failure.statusCode, "")
            }
        },
        logFailure = { service, id, status, error ->
            Log.w(TAG, "Account request failed (service=$service, id=$id, status=$status, error=${error?.javaClass?.simpleName})")
        }
    )

    suspend fun replacePersonalToken(context: Context, token: String?) = withContext(Dispatchers.IO) {
        synchronized(SourcePoolSecurity) {
            application = context.applicationContext
            SourcePoolSecurity.save(context.applicationContext, token)
            feed.invalidate()
        }
        client.reset()
    }

    suspend fun refresh(context: Context, force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        application = context.applicationContext
        val prefs = context.applicationContext.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        try {
            feed.refresh({ prefs.getBoolean(OFFLINE_MODE, false) }, force) { fetch(prefs) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Account refresh failed (${error.javaClass.simpleName})")
            false
        }
    }

    private suspend fun fetch(prefs: SharedPreferences): Snapshot? {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { settings, name ->
            if ((name == OFFLINE_MODE || name == null) && settings.getBoolean(OFFLINE_MODE, false)) feed.invalidate()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        try {
            currentCoroutineContext().ensureActive()
            if (prefs.getBoolean(OFFLINE_MODE, false)) return null
            return client.fetch(feed.previousSnapshot())
        } finally {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    suspend fun report(service: String, id: Long, reason: String) = report(service, id, reason, snapshot)

    internal suspend fun report(service: String, id: Long, reason: String, expectedSnapshot: Snapshot) = withContext(Dispatchers.IO) {
        val context = application ?: return@withContext
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (prefs.getBoolean(OFFLINE_MODE, false)) return@withContext
        try {
            feed.withSnapshot(expectedSnapshot) { isCurrent ->
                if (!isCurrent() || prefs.getBoolean(OFFLINE_MODE, false)) return@withSnapshot null
                val change = client.reportChange(service, id, reason, expectedSnapshot) ?: return@withSnapshot null
                if (!prefs.getBoolean(OFFLINE_MODE, false)) {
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

    /** Gateway requests carry a signed device attestation instead of client secrets. */
    private fun signedHeaders(context: Context): Map<String, String> = runCatching {
        val timestamp = System.currentTimeMillis() / 1000
        val packageName = context.packageName
        val certificate = certificateFingerprint(context) ?: "unknown"
        val signature = sha256Hex("$timestamp:$packageName:$certificate:$SIGN_SECRET")
        mapOf(
            "X-SF-TS" to timestamp.toString(),
            "X-SF-Pkg" to packageName,
            "X-SF-Cert" to certificate,
            "X-SF-Sign" to signature
        )
    }.getOrDefault(emptyMap())

    @Volatile private var cachedCertificate: String? = null

    private fun certificateFingerprint(context: Context): String? {
        cachedCertificate?.let { return it }
        val encoded = runCatching {
            val manager = context.packageManager
            val signatures: Array<android.content.pm.Signature> = if (Build.VERSION.SDK_INT >= 28) {
                val signing = manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
                if (signing?.hasMultipleSigners() == true) signing.apkContentsSigners else signing?.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            } ?: return null
            signatures.firstOrNull()?.toByteArray() ?: return null
        }.getOrNull() ?: return null
        return sha256HexBytes(MessageDigest.getInstance("SHA-256").digest(encoded)).also { cachedCertificate = it }
    }

    private fun sha256HexBytes(digest: ByteArray): String = digest.joinToString("") { "%02x".format(it) }

    private fun sha256Hex(input: String): String =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
