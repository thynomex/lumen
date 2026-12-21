package com.lumen.audio.data.innertube

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Share sockets and DNS while keeping image and download queues out of API requests. */
object SharedHttpClients {
    internal val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(32, 5, TimeUnit.MINUTES))
            .dns(Dns.SYSTEM)
            .retryOnConnectionFailure(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val api: OkHttpClient by lazy {
        base.newBuilder().dispatcher(dispatcher(64, 16)).build()
    }

    /** Background player metadata has its own queue so it cannot delay foreground extraction. */
    internal val backgroundApi: OkHttpClient by lazy {
        base.newBuilder().dispatcher(dispatcher(8, 4)).build()
    }

    val images: OkHttpClient by lazy {
        base.newBuilder().dispatcher(dispatcher(8, 4)).build()
    }

    val downloads: OkHttpClient by lazy {
        base.newBuilder().dispatcher(dispatcher(18, 12))
            .connectTimeout(15, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.MINUTES)
            .build()
    }

    /** Long-lived streaming reads share sockets/DNS with no whole-call timeout cutoff. */
    val streaming: OkHttpClient by lazy {
        base.newBuilder().dispatcher(dispatcher(8, 4))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    internal val extraction: OkHttpClient by lazy {
        api.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun dispatcher(total: Int, perHost: Int) = Dispatcher().apply {
        maxRequests = total
        maxRequestsPerHost = perHost
    }
}
