package com.dchernykh.racegpstracker.send

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build

/**
 * The link the phone has now (R4): a constrained satellite one -- no `NOT_BANDWIDTH_CONSTRAINED`, or
 * the satellite transport -- sends in bursts with longer times; the system's word that a link is
 * back cuts a failure's wait.
 */
class Networks(
    context: Context,
) {
    private val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /** The link a request goes on: the default one, else the one the watch saw come, a constrained one too. */
    fun active(): Network? = manager.activeNetwork ?: seen

    @Volatile
    private var seen: Network? = null

    fun constrained(network: Network?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM || network == null) return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE)
    }

    /** [back] when a link comes, or has its signal again; the returned function stops listening. */
    fun watch(back: () -> Unit): () -> Unit {
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                private val suspended = mutableSetOf<Network>()

                override fun onAvailable(network: Network) {
                    seen = network
                    back()
                }

                /** A mobile network out of signal is suspended, not lost: it comes back with no [onAvailable]. */
                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities,
                ) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return // not said before Android 9
                    if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)) {
                        suspended += network
                    } else if (suspended.remove(network)) {
                        back()
                    }
                }

                override fun onLost(network: Network) {
                    suspended -= network
                    if (seen == network) seen = null
                }
            }
        manager.registerNetworkCallback(request(), callback)
        return { runCatching { manager.unregisterNetworkCallback(callback) } }
    }

    companion object {
        /**
         * Any link to the internet, a constrained satellite one too: a request includes
         * `NOT_BANDWIDTH_CONSTRAINED` by default and would never see it (R4).
         */
        fun request(): NetworkRequest {
            val builder = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                builder.removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED)
            }
            return builder.build()
        }
    }
}
