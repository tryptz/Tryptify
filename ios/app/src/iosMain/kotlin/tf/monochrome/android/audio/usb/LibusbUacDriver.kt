package tf.monochrome.android.audio.usb

import android.hardware.usb.UsbDevice
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The exclusive USB DAC on iPhone: there is none. iOS lets no app claim a USB
 * device, so a DAC plays through iOS like any other output. This is the
 * phone's driver as it is with nothing plugged in, which is how everything
 * that asks it ([LibusbAudioSink], the pipeline card, the volume keys) keeps
 * to the normal output.
 */
@Singleton
class LibusbUacDriver @Inject constructor() {
    private val never = MutableStateFlow(false).asStateFlow()

    val isOpen: StateFlow<Boolean> = never
    val isStreaming: StateFlow<Boolean> = never
    val streamHolder: StateFlow<StreamClaimant?> = MutableStateFlow<StreamClaimant?>(null).asStateFlow()
    val lastStartError: StateFlow<StartFailure?> = MutableStateFlow<StartFailure?>(null).asStateFlow()
    val diagnostics: StateFlow<BypassDiagnostics?> = MutableStateFlow<BypassDiagnostics?>(null).asStateFlow()
    val supportedRates: StateFlow<List<ClockRateRange>> = MutableStateFlow(emptyList<ClockRateRange>()).asStateFlow()
    val channelCounts: StateFlow<List<Int>> = MutableStateFlow(emptyList<Int>()).asStateFlow()
    val device: StateFlow<UsbDevice?> = MutableStateFlow<UsbDevice?>(null).asStateFlow()
    val dacInfo: StateFlow<DacInfo?> = MutableStateFlow<DacInfo?>(null).asStateFlow()

    var startStalled = false

    fun holdsStream(who: StreamClaimant): Boolean = false
    fun streamHeldByAnother(who: StreamClaimant): Boolean = false
    fun start(who: StreamClaimant, sampleRate: Int, bitsPerSample: Int, channels: Int): Boolean = false
    fun mayTakeFromAndroid(): Boolean = false
    fun handOffState(): String = "no USB access on iOS"
    fun takeOverStream(who: StreamClaimant): Boolean = false
    fun yieldStream(who: StreamClaimant) = Unit
    fun parkPump(who: StreamClaimant): Boolean = false
    fun isPumpParked(): Boolean = false
    fun resumePump(who: StreamClaimant): Boolean = false
    fun giveBack(who: StreamClaimant) = Unit
    fun stop(who: StreamClaimant) = Unit
    fun flushRing(who: StreamClaimant) = Unit
    fun isStreamingFormat(sampleRate: Int, bitsPerSample: Int, channels: Int): Boolean = false
    fun playedFrames(): Long = 0L
    fun pendingFrames(): Long = 0L
    fun write(who: StreamClaimant, buffer: ByteBuffer, frames: Int): Int = 0
    fun close() = Unit
}
