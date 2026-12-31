package android.media

/** One end of the current route, with Android's name for its kind. */
class AudioDeviceInfo internal constructor(
    val id: Int,
    val type: Int,
    val productName: CharSequence?,
    val address: String,
    val isSink: Boolean,
    private val rates: IntArray,
    private val counts: IntArray,
) {
    val isSource: Boolean get() = !isSink
    val sampleRates: IntArray get() = rates.copyOf()
    val channelCounts: IntArray get() = counts.copyOf()
    /** Not said by iOS. */
    val channelMasks: IntArray get() = IntArray(0)
    val channelIndexMasks: IntArray get() = IntArray(0)
    val encodings: IntArray get() = IntArray(0)

    override fun equals(other: Any?): Boolean = other is AudioDeviceInfo && id == other.id && type == other.type &&
        counts.contentEquals(other.counts) && rates.contentEquals(other.rates)
    override fun hashCode(): Int = id

    companion object {
        const val TYPE_UNKNOWN: Int = 0
        const val TYPE_BUILTIN_EARPIECE: Int = 1
        const val TYPE_BUILTIN_SPEAKER: Int = 2
        const val TYPE_WIRED_HEADSET: Int = 3
        const val TYPE_WIRED_HEADPHONES: Int = 4
        const val TYPE_LINE_ANALOG: Int = 5
        const val TYPE_LINE_DIGITAL: Int = 6
        const val TYPE_BLUETOOTH_SCO: Int = 7
        const val TYPE_BLUETOOTH_A2DP: Int = 8
        const val TYPE_HDMI: Int = 9
        const val TYPE_HDMI_ARC: Int = 10
        const val TYPE_USB_DEVICE: Int = 11
        const val TYPE_USB_ACCESSORY: Int = 12
        const val TYPE_DOCK: Int = 13
        const val TYPE_BUILTIN_MIC: Int = 15
        const val TYPE_AUX_LINE: Int = 19
        const val TYPE_IP: Int = 20
        const val TYPE_BUS: Int = 21
        const val TYPE_USB_HEADSET: Int = 22
        const val TYPE_HEARING_AID: Int = 23
        const val TYPE_BLE_HEADSET: Int = 26
        const val TYPE_BLE_SPEAKER: Int = 27
        const val TYPE_HDMI_EARC: Int = 29
        const val TYPE_BLE_BROADCAST: Int = 30
    }
}

abstract class AudioDeviceCallback {
    open fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {}
    open fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {}
}
