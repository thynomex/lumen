package com.codetrio.spatialflow.service

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.util.Log
import com.codetrio.spatialflow.model.SongItem

/** Only the default route matters. Losing Wi-Fi can leave a usable cellular connection. */
internal class PlaybackNetwork(
    private val manager: ConnectivityManager,
    private val handler: Handler,
    private val onChanged: () -> Unit
) : ConnectivityManager.NetworkCallback() {
    private data class Route(val network: Network?, val validated: Boolean, val metered: Boolean)

    @Volatile private var route: Route? = null
    var generation: Long = 0L
        private set
    val available: Boolean get() = route?.validated ?: true
    val metered: Boolean get() = route?.metered ?: true

    fun start() {
        try {
            route = currentRoute()
            manager.registerDefaultNetworkCallback(this)
        } catch (error: RuntimeException) {
            route = null
            // Keep normal player retries if the system cannot deliver a reconnect callback.
            Log.w("PlaybackNetwork", "Unable to monitor the default network", error)
            return
        }
        // Also catch a last-network loss between the initial snapshot and registration.
        refresh()
    }

    fun stop() {
        if (route == null) return
        route = null
        manager.unregisterNetworkCallback(this)
    }

    override fun onAvailable(network: Network) = refresh()
    override fun onLost(network: Network) = refresh()
    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()

    private fun refresh() {
        handler.post {
            val previous = route ?: return@post
            // The callback may refer to a route that has since been replaced.
            val current = currentRoute()
            if (previous == current) return@post
            if (previous.network != current.network || previous.validated != current.validated) generation++
            route = current
            onChanged()
        }
    }

    private fun currentRoute(): Route {
        val network = manager.activeNetwork
        val capabilities = network?.let { manager.getNetworkCapabilities(it) }
        return Route(
            network,
            capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        )
    }
}

/** Reordering the queue may move an entry, and two entries may share the same song ID. */
internal class PlaybackReconnect {
    private class Request(val generation: Long, val entry: SongItem?)
    private var pending: Request? = null
    val waiting: Boolean get() = pending != null

    fun waitFor(generation: Long, entry: SongItem?, playWhenReady: Boolean) {
        pending = if (playWhenReady) Request(generation, entry) else null
    }

    fun cancel() {
        pending = null
    }

    fun takeIfCurrent(generation: Long, entry: SongItem?): Boolean {
        val request = pending ?: return false
        pending = null
        return request.generation == generation && request.entry === entry
    }
}
