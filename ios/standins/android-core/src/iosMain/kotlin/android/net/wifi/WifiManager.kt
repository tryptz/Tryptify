package android.net.wifi

/** iOS keeps Wi-Fi up for an app that is running; there is nothing to hold. */
class WifiManager internal constructor() {
    inner class WifiLock internal constructor(private val tag: String) {
        private var holds = 0
        private var counted = true
        val isHeld: Boolean get() = holds > 0
        fun setReferenceCounted(refCounted: Boolean) { counted = refCounted }
        fun acquire() { if (counted) holds++ else holds = 1 }
        fun release() {
            if (holds == 0) throw RuntimeException("WifiLock under-locked $tag")
            if (counted) holds-- else holds = 0
        }
    }

    inner class MulticastLock internal constructor(private val tag: String) {
        var isHeld = false
            private set
        fun setReferenceCounted(refCounted: Boolean) = Unit
        fun acquire() { isHeld = true }
        fun release() { isHeld = false }
    }

    fun createWifiLock(lockType: Int, tag: String): WifiLock = WifiLock(tag)
    fun createMulticastLock(tag: String): MulticastLock = MulticastLock(tag)
    val isWifiEnabled: Boolean get() = true

    companion object {
        const val WIFI_MODE_FULL = 1
        const val WIFI_MODE_FULL_HIGH_PERF = 3
        const val WIFI_MODE_FULL_LOW_LATENCY = 4
    }
}
