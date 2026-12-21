package com.lumen.audio.data.repository

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import androidx.collection.LruCache
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.lumen.audio.domain.error.DataError
import com.lumen.audio.domain.error.Result
import com.lumen.audio.model.ArtistCredit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class SharedSongMetadata(
    val shareId: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val artworkUrl: String?,
    val duration: Long?, // in seconds
    val provider: String,
    val providerId: String,
    val createdAt: String?
)

data class CreateShareRequest(
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val artworkUrl: String? = null,
    val duration: Long? = null, // in seconds
    val provider: String,
    val providerId: String
)

data class ShareSongResult(
    val shareId: String,
    val url: String
)

private fun parseObject(text: String): JsonObject? = try {
    JsonParser.parseString(text).takeIf { it.isJsonObject }?.asJsonObject
} catch (_: JsonParseException) {
    null
}

private fun JsonObject.string(key: String): String? = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()
    ?.takeIf { it.isNotEmpty() && it != "null" }

internal fun JsonObject.toSharedSong(shareId: String) = SharedSongMetadata(
    shareId = string("shareId") ?: shareId,
    title = string("title") ?: "Unknown Title",
    artist = ArtistCredit.known(string("artist")),
    album = string("album"),
    artworkUrl = string("artwork_url"),
    duration = get("duration")?.takeIf { it.isJsonPrimitive }?.asString?.toLongOrNull(),
    provider = string("provider") ?: "youtube",
    providerId = string("provider_id").orEmpty(),
    createdAt = string("created_at"),
)

internal fun CreateShareRequest.toPayload(): JsonObject = JsonObject().apply {
    addProperty("title", title)
    ArtistCredit.known(artist)?.let { addProperty("artist", it) }
    album?.takeIf(String::isNotBlank)?.let { addProperty("album", it) }
    artworkUrl?.takeIf(String::isNotBlank)?.let { addProperty("artwork_url", it) }
    duration?.takeIf { it > 0 }?.let { addProperty("duration", it) }
    addProperty("provider", provider)
    addProperty("provider_id", providerId)
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ShareRepositoryEntryPoint {
    fun sharedSongs(): SharedSongRepository
}

@Singleton
class SharedSongRepository internal constructor(private val calls: Call.Factory) {

    @Inject constructor() : this(sharedHttpClient)

    private val memoryCache = LruCache<String, SharedSongMetadata>(64)

    suspend fun getSharedSong(shareId: String): Result<SharedSongMetadata, DataError.Network> = withContext(Dispatchers.IO) {
        val trimmedId = shareId.trim()
        if (trimmedId.isBlank()) {
            return@withContext Result.Error(DataError.Network.BAD_REQUEST)
        }

        // Fast path: In-memory cache hit
        memoryCache[trimmedId]?.let { cached ->
            return@withContext Result.Success(cached)
        }

        val request = Request.Builder()
            .url("$BASE_URL/api/share/$trimmedId")
            .get()
            .header("Accept", "application/json")
            .build()

        try {
            calls.newCall(request).awaitResponse().use { response ->
                val bodyString = response.body.string()
                if (bodyString.isBlank()) {
                    return@withContext if (response.code == 404) {
                        Result.Error(DataError.Network.NOT_FOUND)
                    } else {
                        Result.Error(DataError.Network.SERVER_ERROR)
                    }
                }

                val json = parseObject(bodyString) ?: return@withContext Result.Error(DataError.Network.SERIALIZATION)

                val success = json.get("success")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
                if (!response.isSuccessful || !success) {
                    val errorCode = json.string("error")
                    return@withContext when {
                        response.code == 404 || errorCode == "song_not_found" -> Result.Error(DataError.Network.NOT_FOUND)
                        response.code == 400 || errorCode == "invalid_share_id" -> Result.Error(DataError.Network.BAD_REQUEST)
                        response.code == 429 -> Result.Error(DataError.Network.TOO_MANY_REQUESTS)
                        else -> Result.Error(DataError.Network.SERVER_ERROR)
                    }
                }

                val songObj = json.get("song")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?: return@withContext Result.Error(DataError.Network.SERIALIZATION)

                val metadata = songObj.toSharedSong(trimmedId)

                memoryCache.put(trimmedId, metadata)
                Result.Success(metadata)
            }
        } catch (_: IOException) {
            Result.Error(DataError.Network.NO_INTERNET)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.Error(DataError.Network.UNKNOWN)
        }
    }

    suspend fun createShare(req: CreateShareRequest): Result<ShareSongResult, DataError.Network> = withContext(Dispatchers.IO) {
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val requestBody = req.toPayload().toString().toRequestBody(mediaType)

        val request = Request.Builder()
            .url("$BASE_URL/api/share")
            .post(requestBody)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .build()

        try {
            calls.newCall(request).awaitResponse().use { response ->
                val bodyString = response.body.string()
                if (bodyString.isBlank()) {
                    return@withContext Result.Error(DataError.Network.SERVER_ERROR)
                }

                val json = parseObject(bodyString) ?: return@withContext Result.Error(DataError.Network.SERIALIZATION)

                val success = json.get("success")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
                if (!response.isSuccessful || !success) {
                    val errorCode = json.string("error")
                    return@withContext when {
                        response.code == 400 || errorCode == "validation_error" -> Result.Error(DataError.Network.BAD_REQUEST)
                        response.code == 429 -> Result.Error(DataError.Network.TOO_MANY_REQUESTS)
                        else -> Result.Error(DataError.Network.SERVER_ERROR)
                    }
                }

                val shareId = json.string("shareId") ?: return@withContext Result.Error(DataError.Network.SERIALIZATION)
                val url = json.string("url") ?: return@withContext Result.Error(DataError.Network.SERIALIZATION)

                Result.Success(ShareSongResult(shareId = shareId, url = url))
            }
        } catch (_: IOException) {
            Result.Error(DataError.Network.NO_INTERNET)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.Error(DataError.Network.UNKNOWN)
        }
    }

    companion object {
        internal fun from(context: Context): SharedSongRepository =
            EntryPointAccessors.fromApplication(context.applicationContext, ShareRepositoryEntryPoint::class.java).sharedSongs()

        val BASE_URL: String
            get() = com.lumen.audio.BuildConfig.SHARE_API_URL.ifBlank { "https://spatialflowshare.vercel.app" }
        const val SHARE_HOST = "spatialflowshare.vercel.app"

        private val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        private suspend inline fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onResponse(call: Call, response: Response) {
                    continuation.resume(response)
                }
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            })
        }
    }
}
