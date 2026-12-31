package android.net

import android.os.Handler
import android.os.Parcelable
import kotlin.concurrent.Volatile
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_is_constrained
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.darwin.NSObject
import platform.darwin.dispatch_queue_create

/** One stretch of being connected; a new one each time the way out changes. */
class Network internal constructor(private val number: Int) : Parcelable {
    val networkHandle: Long get() = number.toLong()
    override fun equals(other: Any?): Boolean = other is Network && other.number == number
    override fun hashCode(): Int = number
    override fun toString(): String = number.toString()
}

class NetworkCapabilities internal constructor(private val transports: Set<Int>, private val capabilities: Set<Int>) : Parcelable {
    fun hasTransport(transportType: Int): Boolean = transportType in transports
    fun hasCapability(capability: Int): Boolean = capability in capabilities
    val linkDownstreamBandwidthKbps: Int get() = 0

    companion object {
        const val TRANSPORT_CELLULAR = 0
        const val TRANSPORT_WIFI = 1
        const val TRANSPORT_BLUETOOTH = 2
        const val TRANSPORT_ETHERNET = 3
        const val TRANSPORT_VPN = 4
        const val NET_CAPABILITY_NOT_METERED = 11
        const val NET_CAPABILITY_INTERNET = 12
        const val NET_CAPABILITY_NOT_RESTRICTED = 13
        const val NET_CAPABILITY_VALIDATED = 16
        const val NET_CAPABILITY_TEMPORARILY_NOT_METERED = 25
    }
}

class NetworkRequest private constructor() {
    class Builder {
        fun addCapability(capability: Int): Builder = this
        fun addTransportType(transportType: Int): Builder = this
        fun build(): NetworkRequest = NetworkRequest()
    }
}

class NetworkInfo internal constructor(val isConnected: Boolean)

/** iOS's watch on the way out to the net, started with the first question and kept. */
internal object NetworkPath {
    class State(val network: Network, val capabilities: NetworkCapabilities)

    @Volatile
    private var state: State? = null

    @Volatile
    private var known = false
    private val gate = NSCondition()
    private var count = 100
    private var listeners: List<(State?) -> Unit> = emptyList()

    private val monitor by lazy {
        val made = nw_path_monitor_create()
        nw_path_monitor_set_queue(made, dispatch_queue_create("tf.tryptify.network", null))
        nw_path_monitor_set_update_handler(made) { path -> update(path) }
        nw_path_monitor_start(made)
        made
    }

    private fun update(path: NSObject?) {
        val next = if (nw_path_get_status(path) != nw_path_status_satisfied) null else {
            val transports = buildSet {
                if (nw_path_uses_interface_type(path, nw_interface_type_wifi)) add(NetworkCapabilities.TRANSPORT_WIFI)
                if (nw_path_uses_interface_type(path, nw_interface_type_cellular)) add(NetworkCapabilities.TRANSPORT_CELLULAR)
                if (nw_path_uses_interface_type(path, nw_interface_type_wired)) add(NetworkCapabilities.TRANSPORT_ETHERNET)
            }
            val capabilities = buildSet {
                add(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                add(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                add(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                // Low Data Mode on Wi-Fi is the listener asking for care too.
                if (!nw_path_is_expensive(path) && !nw_path_is_constrained(path)) add(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }
            State(Network(++count), NetworkCapabilities(transports, capabilities))
        }
        gate.lock()
        state = next
        known = true
        val told = listeners
        gate.broadcast()
        gate.unlock()
        told.forEach { it(next) }
    }

    /** Early, so the first question finds the answer there. */
    fun start() { monitor }

    /** The first answer takes a moment; it is waited for, but not for long. */
    fun current(): State? {
        monitor
        if (!known) {
            gate.lock()
            val until = NSDate.dateWithTimeIntervalSinceNow(0.5)
            while (!known && gate.waitUntilDate(until)) Unit
            gate.unlock()
        }
        return state
    }

    /** The state now, then each change, off the main thread. */
    fun listen(listener: (State?) -> Unit): () -> Unit {
        monitor
        gate.lock()
        listeners = listeners + listener
        val now = if (known) state else null
        val tell = known
        gate.unlock()
        if (tell) listener(now)
        return {
            gate.lock()
            listeners = listeners - listener
            gate.unlock()
        }
    }
}

class ConnectivityManager internal constructor() {
    open class NetworkCallback {
        open fun onAvailable(network: Network) = Unit
        open fun onLost(network: Network) = Unit
        open fun onUnavailable() = Unit
        open fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = Unit
    }

    val activeNetwork: Network? get() = NetworkPath.current()?.network
    val activeNetworkInfo: NetworkInfo? get() = if (NetworkPath.current() != null) NetworkInfo(true) else null
    val isActiveNetworkMetered: Boolean
        get() = NetworkPath.current()?.capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false

    fun getNetworkCapabilities(network: Network?): NetworkCapabilities? =
        NetworkPath.current()?.takeIf { it.network == network }?.capabilities

    private val callbacks = HashMap<NetworkCallback, () -> Unit>()

    fun registerDefaultNetworkCallback(networkCallback: NetworkCallback) = register(networkCallback, null)
    fun registerDefaultNetworkCallback(networkCallback: NetworkCallback, handler: Handler) = register(networkCallback, handler)
    fun registerNetworkCallback(request: NetworkRequest, networkCallback: NetworkCallback) = register(networkCallback, null)
    fun registerNetworkCallback(request: NetworkRequest, networkCallback: NetworkCallback, handler: Handler) = register(networkCallback, handler)

    private fun register(callback: NetworkCallback, handler: Handler?) {
        var last: Network? = null
        val stop = NetworkPath.listen { state ->
            val tell = {
                val before = last
                last = state?.network
                if (state != null) {
                    callback.onAvailable(state.network)
                    callback.onCapabilitiesChanged(state.network, state.capabilities)
                } else if (before != null) {
                    callback.onLost(before)
                }
            }
            if (handler == null) tell() else handler.post { tell() }
        }
        callbacks[callback] = stop
    }

    fun unregisterNetworkCallback(networkCallback: NetworkCallback) {
        (callbacks.remove(networkCallback) ?: throw IllegalArgumentException("NetworkCallback was not registered"))()
    }

    companion object {
        const val CONNECTIVITY_ACTION = "android.net.conn.CONNECTIVITY_CHANGE"
        const val TYPE_WIFI = 1
        const val TYPE_MOBILE = 0
    }
}
