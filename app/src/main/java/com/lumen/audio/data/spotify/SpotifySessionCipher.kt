package com.lumen.audio.data.spotify

import com.google.gson.Gson
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class SpotifySessionCipher(private val key: () -> SecretKey) {
    private val gson = com.lumen.audio.util.SharedJson.gson

    fun encrypt(session: SpotifySession): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(AAD)
        val encrypted = cipher.doFinal(gson.toJson(session).toByteArray(Charsets.UTF_8))
        require(cipher.iv.size == 12)
        return ByteBuffer.allocate(1 + cipher.iv.size + encrypted.size)
            .put(1.toByte()).put(cipher.iv).put(encrypted).array()
    }

    fun decrypt(bytes: ByteArray): SpotifySession {
        require(bytes.size in 29..65_536)
        val buffer = ByteBuffer.wrap(bytes)
        require(buffer.get().toInt() == 1)
        val iv = ByteArray(12).also(buffer::get)
        val encrypted = ByteArray(buffer.remaining()).also(buffer::get)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        cipher.updateAAD(AAD)
        val session = gson.fromJson(String(cipher.doFinal(encrypted), Charsets.UTF_8), SpotifySession::class.java)
        requireNotNull(session)
        SpotifyCredential.validateBearer(session.accessToken)
        session.spDc?.let { SpotifyCredential.extractCookie("sp_dc=$it") }
        session.spKey?.let { SpotifyCredential.validateCookieValue(it) }
        require(session.cacheIdentity.isNotBlank() && session.accessTokenExpirationMs > 0)
        return session
    }

    private companion object { val AAD = "spatialflow.spotify.session.v1".toByteArray(Charsets.UTF_8) }
}
