package energy.ftw.app.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether this phone has a network at all, for the status line: with none,
 * the honest sentence is that the phone is offline, not that the box
 * cannot be reached. The twin of the iPhone's `NetworkState`. Its network
 * name, which FTW Cloud's QUIC race keeps per network, has no use on
 * Android yet.
 */
object NetworkState {
    var online: Boolean by mutableStateOf(true)
        private set

    internal fun set(online: Boolean) {
        if (this.online != online) this.online = online
    }
}

/**
 * Tells the app when a network comes back, so a stream replaces its dead
 * socket at once instead of waiting out a timeout. The twin of the
 * iPhone's `NetworkWatch`: the default network's callback stands in for
 * `NWPathMonitor`, a default network with internet for a satisfied path.
 * Lives as long as the process; its callback runs on the main thread.
 */
class NetworkWatch(context: Context, private val onOnline: () -> Unit) {
    private var wasOnline = true

    /** The default network now, so a lost one that is no longer the default changes nothing. */
    private var current: Network? = null

    init {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        // A phone that starts with no network gets no callback until one
        // comes, so read where it stands now, as NWPathMonitor reports the
        // path it starts on.
        val now = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        update(now?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
        connectivity.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    current = network
                    update(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                }

                override fun onLost(network: Network) {
                    if (network == current) {
                        current = null
                        update(false)
                    }
                }
            },
            Handler(Looper.getMainLooper()),
        )
    }

    private fun update(online: Boolean) {
        NetworkState.set(online)
        if (online && !wasOnline) onOnline()
        wasOnline = online
    }
}
