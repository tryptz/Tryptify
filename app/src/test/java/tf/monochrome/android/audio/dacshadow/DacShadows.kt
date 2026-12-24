// Not in audio.usb: that package is instrumented for these to stand in for its
// native methods, and a shadow must not be instrumented itself.
package tf.monochrome.android.audio.dacshadow

import java.nio.ByteBuffer
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import tf.monochrome.android.audio.usb.LibusbUacDriver
import tf.monochrome.android.audio.usb.UsbNativeLoader

/** No libmonochrome_usb.so here: the class that loads it loads nothing. */
@Implements(UsbNativeLoader::class, isInAndroidSdk = false)
class NoUsbLibrary {
    companion object {
        @JvmStatic
        @Implementation
        @Suppress("FunctionName")
        fun __staticInitializer__() = Unit
    }
}

/** The native driver as a DAC that streams stereo at any rate and takes all it is given. */
@Implements(LibusbUacDriver::class, isInAndroidSdk = false)
class WillingDac {
    @Implementation fun nativeInit(): Boolean = true
    @Implementation fun nativeStart(sampleRate: Int, bitsPerSample: Int, channels: Int): Boolean {
        starts++
        parked = false
        if (refuses) return false
        format = Triple(sampleRate, bitsPerSample, channels)
        return true
    }
    @Implementation fun nativeStop() { format = null; parked = false; letGo++ }
    @Implementation fun nativeParkPump(): Boolean = (format != null && !parked).also { if (it) parked = true }
    @Implementation fun nativeIsPumpParked(): Boolean = parked
    @Implementation fun nativeResumePump(): Boolean { parked = false; return true }
    @Implementation fun nativeFlushRing() { queued = 0 }
    @Implementation fun nativeIsStreamingFormat(sampleRate: Int, bitsPerSample: Int, channels: Int): Boolean =
        format == Triple(sampleRate, bitsPerSample, channels)
    @Implementation fun nativeWrite(buffer: ByteBuffer, byteOffset: Int, frames: Int): Int {
        queued += frames
        return frames
    }
    @Implementation fun nativePendingFrames(): Long = queued.toLong()

    companion object {
        var format: Triple<Int, Int, Int>? = null
        var queued = 0
        var parked = false
        var refuses = false
        var starts = 0
        var letGo = 0

        fun plugIn() {
            format = null
            queued = 0
            parked = false
            refuses = false
            starts = 0
            letGo = 0
        }
    }
}
