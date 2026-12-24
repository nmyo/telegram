package org.nerogram.client

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper

// The default route can change between two networks of the same type.
internal data class Link(val handle: Long?, val kind: String, val resume: Long = 0) {
    fun query() = td("setNetworkType", "type" to td("networkType$kind"))
}

internal class NetworkMonitor(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    @Volatile var route = Link(null, "Other")
        private set

    fun observe() {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh()
            private fun refresh() { main.post { refreshRoute() } }
        }
        runCatching { connectivity?.registerDefaultNetworkCallback(callback, main) }
        refreshRoute()
    }

    fun foreground() = refreshRoute(route.resume + 1)

    private fun refreshRoute(resume: Long = route.resume) {
        val manager = connectivity ?: return
        val net = manager.activeNetwork
        val caps = manager.getNetworkCapabilities(net)
        val type = when {
            net == null -> "None"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "WiFi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true ->
                if (Build.VERSION.SDK_INT >= 28 && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)) "MobileRoaming" else "Mobile"
            else -> "Other"
        }
        route = Link(net?.networkHandle, type, resume)
    }
}
