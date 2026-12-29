package com.codetrio.spatialflow.data.sourcepool

import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
import okio.source
import java.io.ByteArrayInputStream
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class SourcePoolAccountsTest {
    @Test
    fun onlyExplicitHttpsEndpointsAreEligible() {
        for (unsafe in listOf("", "http://example.test", "https://user@example.test",
            "https://example.test/?query", "https://example.test/#fragment")) {
            assertEquals(null, SourcePoolPolicy.httpsBase(unsafe))
        }
        assertEquals("https://gateway.test/base", SourcePoolPolicy.httpsBase("https://gateway.test/base/"))
        assertEquals(listOfNotNull(SourcePoolPolicy.gateway), SourcePoolAccounts.gatewayHosts())
    }

    @Test
    fun refreshRequiresOnlineLosslessPlaybackWithoutDataSaver() {
        for (offline in listOf(true, false)) {
            for (dataSaver in listOf(true, false)) {
                for (lossless in listOf(true, false)) {
                    assertEquals(!offline && !dataSaver && lossless, SourcePoolPolicy.enabled(offline, dataSaver, lossless))
                }
            }
        }
    }

    @Test
    fun boundedReadsRejectOversizedAndChunkedBodiesByBytes() {
        val exact = "a".repeat(MAX_POOL_RESPONSE_BYTES.toInt())
        assertEquals(exact, exact.toResponseBody().use { it.readPoolText() })
        val multibyte = "é".repeat(exact.length / 2 + 1)
        assertThrows(IOException::class.java) { multibyte.toResponseBody().use { it.readPoolText() } }
        val stream = ByteArrayInputStream(ByteArray(3 * exact.length))
        assertThrows(IOException::class.java) {
            stream.source().buffer().asResponseBody(contentLength = -1).use { it.readPoolText() }
        }
        // The reader may fill a final Okio segment, but must leave the rest of the stream unread.
        assertTrue(stream.available() >= 2 * exact.length - 8192)
        for (reported in listOf(-1L, 4L, MAX_POOL_RESPONSE_BYTES + 1)) {
            val source = Buffer().writeUtf8(exact + "!")
            assertThrows(IOException::class.java) {
                source.asResponseBody(contentLength = reported).use { it.readPoolText() }
            }
            assertEquals(MAX_POOL_RESPONSE_BYTES + 1, source.size)
        }
    }

    @Test
    fun decryptsAccountPayloadsWithTheExactReadToken() {
        val readToken = "synthetic-personal-read-token"
        fun encrypted(value: String) = PoolFixtures.encrypt(value, readToken)
        val tidal = SourcePoolAccounts.parsePage(PoolFixtures.page(PoolFixtures.entry("tidal", 205, mapOf(
            "token" to encrypted("tidal-access"),
            "refreshToken" to encrypted("tidal-refresh"),
            "countryCode" to encrypted("GB"),
            "clientId" to encrypted("leased-client"),
            "premium" to true
        ))), readToken, "tidal").snapshot
        assertEquals(listOf(SourcePoolAccounts.TidalAccount(
            "tidal-access", "tidal-refresh", "GB", true, clientId = "leased-client", poolId = 205
        )), tidal.tidal)

        val qobuz = SourcePoolAccounts.parsePage(PoolFixtures.page(PoolFixtures.entry("qobuz", 206, mapOf(
            "token" to encrypted("qobuz-access"),
            "appId" to encrypted("qobuz-app"),
            "appSecret" to encrypted("qobuz-secret"),
            "premium" to true
        ))), readToken, "qobuz").snapshot
        assertEquals(listOf(SourcePoolAccounts.QobuzAccount(
            "qobuz-access", "qobuz-app", "qobuz-secret", true, poolId = 206
        )), qobuz.qobuz)

        val deezer = SourcePoolAccounts.parsePage(PoolFixtures.page(PoolFixtures.entry("deezer", 207,
            mapOf("arl" to encrypted(PoolFixtures.arl)))), readToken, "deezer").snapshot
        assertEquals(listOf(PoolFixtures.arl), deezer.deezerArls)
        assertEquals(mapOf(PoolFixtures.arl to 207L), deezer.deezerPoolIds)
    }

    @Test
    fun skipsDeadNonAccountMismatchedAndUndecryptableEntries() {
        val readToken = "synthetic-token"
        val page = PoolFixtures.page(
            PoolFixtures.entry("tidal", 1, mapOf("token" to "dead"), status = "dead"),
            PoolFixtures.entry("tidal", 2, mapOf("token" to "proxy"), kind = "proxy"),
            PoolFixtures.entry("qobuz", 3, mapOf("token" to "other-service")),
            PoolFixtures.entry("tidal", 4, mapOf("token" to PoolFixtures.encrypt("wrong-key", "other-token"))),
            PoolFixtures.entry("tidal", 5, mapOf("token" to " ")),
            PoolFixtures.entry("tidal", 6, mapOf("token" to "enc:1:broken:broken")),
            PoolFixtures.entry("tidal", 7, mapOf("token" to "valid"))
        )
        val parsed = SourcePoolAccounts.parsePage(page, readToken, "tidal").snapshot
        assertEquals(listOf(7L), parsed.tidal.map { it.poolId })
        assertEquals("valid", parsed.tidal.single().token)
        assertTrue(parsed.qobuz.isEmpty())
    }

    @Test
    fun rejectsAccountWhenAnOptionalCredentialCannotDecrypt() {
        val entry = PoolFixtures.entry("tidal", 1, mapOf(
            "token" to "valid",
            "refreshToken" to PoolFixtures.encrypt("refresh", "wrong-read-token")
        ))
        assertTrue(SourcePoolAccounts.parsePage(PoolFixtures.page(entry), "read-token", "tidal").snapshot.tidal.isEmpty())
    }

    @Test
    fun acceptsPlaintextFieldsAndRejectsShortDeezerArls() {
        val validArl = "b".repeat(100)
        val page = PoolFixtures.page(
            PoolFixtures.entry("deezer", 1, mapOf("arl" to "a".repeat(99))),
            PoolFixtures.entry("deezer", 2, mapOf("arl" to validArl))
        )
        val parsed = SourcePoolAccounts.parsePage(page, "read-token", "deezer").snapshot
        assertEquals(listOf(validArl), parsed.deezerArls)
        assertEquals(mapOf(validArl to 2L), parsed.deezerPoolIds)
    }

    @Test
    fun readsNextAfterAndSkipsUnknownFieldsOrIncompleteQobuzCredentials() {
        val page = PoolFixtures.page(
            PoolFixtures.entry("qobuz", 1, mapOf("token" to "incomplete")),
            PoolFixtures.entry("qobuz", 2, mapOf("token" to "access", "appId" to "app", "appSecret" to "secret")),
            nextAfter = 233
        )
        val parsed = SourcePoolAccounts.parsePage(page, "read-token", "qobuz")
        assertEquals(233L, parsed.nextAfter)
        assertEquals(listOf(2L), parsed.snapshot.qobuz.map { it.poolId })
    }

    @Test
    fun oversizedAccountPagesAreRejectedForEveryProvider() {
        for (service in listOf("tidal", "qobuz", "deezer")) {
            val entries = Array(129) { PoolFixtures.entry(service, it.toLong(), emptyMap()) }
            assertThrows(IOException::class.java) {
                SourcePoolAccounts.parsePage(PoolFixtures.page(*entries), "read-token", service)
            }
        }
    }
}

internal object PoolFixtures {
    val arl = "a".repeat(192)

    fun entry(
        service: String,
        id: Long,
        fields: Map<String, Any?>,
        status: String = "alive",
        kind: String = "account"
    ): JsonObject = JsonObject().apply {
        addProperty("id", id)
        addProperty("service", service)
        addProperty("kind", kind)
        addProperty("status", status)
        addProperty("premium", true)
        add("payload", payload(fields))
    }

    fun payload(fields: Map<String, Any?>): JsonObject = JsonObject().apply {
        fields.forEach { (name, value) ->
            when (value) {
                is Boolean -> addProperty(name, value)
                is Number -> addProperty(name, value)
                is String -> addProperty(name, value)
                null -> add(name, null)
                else -> error("Unsupported test payload field")
            }
        }
    }

    fun page(vararg entries: JsonObject, nextAfter: Long? = null): String = JsonObject().apply {
        addProperty("count", entries.size)
        add("entries", JsonArray().apply { entries.forEach { add(it) } })
        nextAfter?.let { addProperty("nextAfter", it) }
    }.toString()

    fun replacement(entry: JsonObject): String = JsonObject().apply {
        addProperty("ok", true)
        add("replacement", entry)
    }.toString()

    fun encrypt(value: String, readToken: String): String {
        val key = MessageDigest.getInstance("SHA-256")
            .digest("archivepool-client:$readToken".toByteArray(Charsets.UTF_8))
        val iv = ByteArray(12) { it.toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return "enc:1:${Base64.getEncoder().encodeToString(iv)}:${Base64.getEncoder().encodeToString(ciphertext)}"
    }
}
