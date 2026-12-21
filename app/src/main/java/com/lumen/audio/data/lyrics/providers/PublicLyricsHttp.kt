package com.lumen.audio.data.lyrics.providers

import com.lumen.audio.data.innertube.SharedHttpClients
import okhttp3.Request
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

internal object PublicLyricsHttp {
    fun get(url: okhttp3.HttpUrl): String? {
        return execute(Request.Builder().url(url).header("Accept", "application/json, text/plain, application/ttml+xml").build())
    }

    fun execute(request: Request): String? {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Cancelled lyrics request")
        val call = SharedHttpClients.api.newCall(request)
        call.timeout().timeout(4, TimeUnit.SECONDS)
        val result = CompletableFuture<String?>()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                result.complete(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyText = try {
                    response.use {
                        if (!it.isSuccessful) return@use null
                        val body = it.body
                        if (body.contentLength() > 1_048_576) return@use null
                        val source = body.source()
                        if (source.request(1_048_577L)) return@use null
                        source.readUtf8()
                    }
                } catch (_: IOException) {
                    null
                }
                result.complete(bodyText)
            }
        })
        return try {
            result.get()
        } catch (_: InterruptedException) {
            call.cancel()
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Cancelled lyrics request")
        } catch (_: ExecutionException) {
            if (Thread.currentThread().isInterrupted) {
                call.cancel()
                throw InterruptedIOException("Cancelled lyrics request")
            }
            null
        }
    }
}
