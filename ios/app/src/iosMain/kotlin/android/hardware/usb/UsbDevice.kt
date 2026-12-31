package android.hardware.usb

/** A device on the phone's USB port. iOS shows none to an app, so there is never one. */
class UsbDevice private constructor() {
    val deviceName: String get() = ""
    val manufacturerName: String? get() = null
    val productName: String? get() = null
    val serialNumber: String? get() = null
    val version: String get() = ""
    val vendorId: Int get() = 0
    val productId: Int get() = 0
    val deviceId: Int get() = 0
    val deviceClass: Int get() = 0
    val deviceSubclass: Int get() = 0
    val deviceProtocol: Int get() = 0
}
