package tf.monochrome.android.audio.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Kotlin face of the libusb-backed USB Audio Class direct-output
 * driver. Mirrors UAPP's bypass approach: we open the DAC's USB file
 * descriptor through Android's UsbManager, hand it to libusb via
 * libusb_wrap_sys_device, and run an isochronous-transfer pump on a
 * dedicated audio thread that never touches AudioTrack.
 *
 * Stage 1 (this commit) — scaffolding: permission flow, native open /
 * close, state flows. Stage 2 will add UAC2 descriptor enumeration and
 * the alt-setting negotiation; Stage 3 adds the iso transfer pump.
 *
 * Permission flow: the user must explicitly grant Android's USB
 * permission to our package for the specific DAC. UsbManager broadcasts
 * `ACTION_USB_PERMISSION` with the result; we wait for it via a
 * suspending function. On most non-rooted devices the user must also
 * have toggled "Disable USB audio routing" in Developer Options before
 * libusb_claim_interface succeeds — Settings UI surfaces this.
 */
@Singleton
class LibusbUacDriver @Inject constructor(
    @ApplicationContext private val appContext: Context,
) {
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager

    private val _isOpen = MutableStateFlow(false)
    val isOpen: StateFlow<Boolean> = _isOpen.asStateFlow()

    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    /**
     * Whose the one stream is: the main player's or Trypt Mania's
     * ([StreamLease]). Every call that moves the stream says who asks, and
     * only the holder's park, resume, flush, write and stop do anything;
     * [start] always does, and makes the caller the holder.
     */
    private val lease = StreamLease()
    val streamHolder: StateFlow<StreamClaimant?> get() = lease.holder

    fun holdsStream(who: StreamClaimant): Boolean = lease.holds(who)

    /** Another player holds the stream (see [StreamLease.heldByAnother]). */
    fun streamHeldByAnother(who: StreamClaimant): Boolean = lease.heldByAnother(who)

    /**
     * Reason the most recent [start] failed, or null if it
     * succeeded / hasn't been attempted. Carries both the categorised
     * code and the native-side detail line so the UI can render
     * actionable text without having to fish through logcat.
     */
    private val _lastStartError = MutableStateFlow<StartFailure?>(null)
    val lastStartError: StateFlow<StartFailure?> = _lastStartError.asStateFlow()

    /**
     * Snapshot of the iso pump's current state: negotiated rate, bit
     * depth, alt setting, clock entity, feedback endpoint presence,
     * UAC version. Null when not streaming. Refreshed on every
     * [start]/[stop] transition.
     *
     * The Settings UI binds to this to show "192 kHz · 24-bit · async
     * feedback ✓ · clock #9 · UAC2 HS" beneath the toggle so the user
     * has visible proof of what they're getting.
     */
    private val _diagnostics = MutableStateFlow<BypassDiagnostics?>(null)
    val diagnostics: StateFlow<BypassDiagnostics?> = _diagnostics.asStateFlow()

    /**
     * Per-clock-entity GET_RANGE table snapshot. Empty list before
     * any [start] succeeds, or if every clock entity refused both
     * SET_CUR and GET_RANGE. UAC1 devices return synthetic entries
     * (clockId=0) sourced from the AS_FORMAT_TYPE rate table.
     */
    private val _supportedRates = MutableStateFlow<List<ClockRateRange>>(emptyList())
    val supportedRates: StateFlow<List<ClockRateRange>> = _supportedRates.asStateFlow()

    /**
     * How many channels each of the open DAC's playback formats carries,
     * lowest first: [2] for a headphone DAC, [2, 8] for a 7.1 interface.
     * Read from its descriptors when it is opened, before any stream; empty
     * with no DAC open or when nothing could be read.
     */
    private val _channelCounts = MutableStateFlow<List<Int>>(emptyList())
    val channelCounts: StateFlow<List<Int>> = _channelCounts.asStateFlow()

    /** Device the driver currently owns, or null. */
    private val _device = MutableStateFlow<UsbDevice?>(null)
    val device: StateFlow<UsbDevice?> = _device.asStateFlow()

    /** Identity of the DAC the driver currently owns, or null.
     *  Populated from the USB descriptors the moment [open] succeeds —
     *  available before any stream is negotiated, so the UI can say
     *  *which* DAC it is even when nothing is streaming. */
    private val _dacInfo = MutableStateFlow<DacInfo?>(null)
    val dacInfo: StateFlow<DacInfo?> = _dacInfo.asStateFlow()

    private var connection: UsbDeviceConnection? = null

    /** Whether the DAC may be taken from Android's own audio now; see [mayTakeFromAndroid]. */
    private val handOff = DacHandOff(
        DacHandOff.Of(appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager),
        SystemClock::elapsedRealtime,
    )

    /** On disk while a claim is fresh, so a restart of the phone in it is known afterwards. */
    private val claimNote = DacClaimNote(File(appContext.noBackupFilesDir, "dac_claim_note"))
    private val noteLock = Any()
    private val noteClearer: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "DacClaimNote").apply { isDaemon = true } }
    }
    private var noteClearing: ScheduledFuture<*>? = null

    init {
        UsbNativeLoader.ensureLoaded()
        nativeInit()
    }

    /**
     * Suspends until either (a) Android already granted permission for
     * [device] (returns true immediately) or (b) the user accepts the
     * system permission dialog. Returns false if the user denies or
     * UsbManager isn't reachable.
     */
    suspend fun requestPermission(device: UsbDevice): Boolean {
        if (usbManager.hasPermission(device)) return true
        return suspendCancellableCoroutine { cont ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action != ACTION_USB_PERMISSION) return
                    val granted = intent.getBooleanExtra(
                        UsbManager.EXTRA_PERMISSION_GRANTED, false
                    )
                    runCatching { ctx.unregisterReceiver(this) }
                    if (cont.isActive) cont.resume(granted)
                }
            }
            // Android 14+ requires explicit RECEIVER_NOT_EXPORTED for
            // app-private broadcasts.
            val filter = IntentFilter(ACTION_USB_PERMISSION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(receiver, filter)
            }
            cont.invokeOnCancellation {
                runCatching { appContext.unregisterReceiver(receiver) }
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pi = PendingIntent.getBroadcast(
                appContext, 0, Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName), flags
            )
            usbManager.requestPermission(device, pi)
        }
    }

    /**
     * Opens the device for exclusive PCM output. Caller must already
     * hold permission (see [requestPermission]) and the device should
     * be a UAC class-1-device (audio class). Returns false on any
     * failure — call sites surface a Snackbar / error UI.
     */
    fun open(device: UsbDevice): Boolean {
        if (!usbManager.hasPermission(device)) {
            Log.w(TAG, "open() called without permission for $device")
            return false
        }
        // Open already. The same device is left as it is, stream and all; a
        // different one is let go first, so its connection (and the file
        // descriptor libusb wrapped) is closed rather than overwritten.
        if (connection != null) {
            if (_device.value == device) return true
            close()
        }
        val conn = usbManager.openDevice(device) ?: run {
            Log.e(TAG, "UsbManager.openDevice returned null for $device")
            return false
        }
        val fd = conn.fileDescriptor
        if (fd < 0) {
            Log.e(TAG, "UsbDeviceConnection has invalid fd")
            conn.close()
            return false
        }
        val ok = nativeOpen(fd)
        if (!ok) {
            conn.close()
            return false
        }
        connection = conn
        _device.value = device
        _dacInfo.value = DacInfo.fromDevice(device)
        _channelCounts.value = runCatching { nativeChannelCounts()?.toList() }.getOrNull().orEmpty()
        _isOpen.value = true
        return true
    }

    fun close() {
        if (connection == null && !nativeIsOpen()) return
        nativeClose()
        connection?.close()
        connection = null
        lease.clear()
        _device.value = null
        _dacInfo.value = null
        _channelCounts.value = emptyList()
        _isOpen.value = false
        // Without this, after a USB DAC unplug isStreaming stayed at
        // its last value (often true). MainActivity's volume-key
        // intercept gates on isStreaming, so phone vol-down presses
        // would keep writing decreasing values to the bypass volume
        // controller / preferences even after the DAC was gone, and
        // could land at 0 (= silence) on the next BT-only session.
        _isStreaming.value = false
    }

    /**
     * Negotiates a UAC2 alt setting matching [sampleRate]/[bitsPerSample]/[channels],
     * claims the streaming interface, sets the clock-source rate via
     * a class-specific control transfer, and spins up the iso pump.
     * Returns false on any failure (logged with TAG "LibusbUacDriver");
     * LibusbAudioSink then falls back to its DefaultAudioSink delegate.
     *
     * Caveats today:
     *  - Only rates that divide evenly into 8000 (HS) or 1000 (FS) Hz
     *    work — i.e. 48 / 96 / 192 kHz family. 44.1 / 88.2 / 176.4 are
     *    rejected with a clear logcat line; fixing that needs the
     *    fractional-packet accumulator + feedback-EP reader (next).
     *  - No DSP / EQ / ProjectM tap on this path yet (they live inside
     *    DefaultAudioSink's processor chain). Exclusive mode is raw
     *    bit-perfect output for now; chain re-integration is a
     *    follow-up commit.
     */
    fun start(who: StreamClaimant, sampleRate: Int, bitsPerSample: Int, channels: Int): Boolean {
        // With no stream running, this start claims the interfaces, and the
        // claim detaches Android's own driver from them. The note on disk
        // says so until the claim has gone by without trouble.
        val claiming = !_isStreaming.value
        if (claiming) {
            noteClaim(
                "$sampleRate Hz, $bitsPerSample-bit, ${channels}ch, " +
                    "DAC ${_dacInfo.value?.displayName ?: "unknown"}; ${handOff.describe()}",
            )
        }
        val askedAt = SystemClock.elapsedRealtime()
        val ok = lease.take(who) { nativeStart(sampleRate, bitsPerSample, channels) }
        startStalled = !ok && SystemClock.elapsedRealtime() - askedAt >= STALLED_MS
        if (claiming) clearClaimNote(afterMs = if (ok) DacClaimNote.WATCH_MS else 0L)
        publishStart(ok)
        return ok
    }

    /**
     * Whether a [start] now may take the DAC from Android. Always while a
     * stream runs: its interfaces are this app's already, and nothing is
     * taken. Otherwise only once Android has left the DAC ([DacHandOff]):
     * the claim detaches Android's USB audio driver, and doing that while
     * Android plays to the DAC is thought to have restarted a phone. A
     * binder call at most every [DacHandOff.LOOK_EVERY_MS]; not for the
     * realtime thread.
     */
    fun mayTakeFromAndroid(): Boolean = _isStreaming.value || handOff.clear()

    /** Why [mayTakeFromAndroid] said what it did last, for the log. */
    fun handOffState(): String = handOff.describe()

    /**
     * What a claim note left by an earlier process says ([DacClaimNote]):
     * the phone, or the app, went down while a claim was fresh. Null when
     * there was none. Reads a file; not for the main thread.
     */
    internal fun claimNoteFromBefore(): DacClaimNote.Report? = synchronized(noteLock) { claimNote.atStart(boot()) }

    private fun noteClaim(detail: String) = synchronized(noteLock) {
        noteClearing?.cancel(false)
        noteClearing = null
        claimNote.write(boot(), System.currentTimeMillis(), detail)
    }

    private fun clearClaimNote(afterMs: Long) = synchronized(noteLock) {
        if (afterMs <= 0L) {
            claimNote.clear()
        } else {
            noteClearing = noteClearer.schedule(
                { synchronized(noteLock) { claimNote.clear() } },
                afterMs,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    private fun boot(): DacClaimNote.Boot {
        val count = runCatching {
            Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
        return DacClaimNote.Boot(count, System.currentTimeMillis() - SystemClock.elapsedRealtime())
    }

    /**
     * [who] takes the running stream over as it is, for a format it already
     * has: what was queued by the last holder is dropped, nothing stops or
     * starts (a DAC may click at an alt change). False if no stream runs,
     * and then nobody holds one; [start] is the way up.
     */
    fun takeOverStream(who: StreamClaimant): Boolean = lease.take(who) {
        if (!_isStreaming.value) return@take false
        nativeFlushRing()
        true
    }

    /**
     * [who] lets go of the stream for the next player: parked ([parkPump]),
     * never stopped, so the interfaces stay claimed, and held by nobody. A
     * player that does not hold it changes nothing.
     */
    fun yieldStream(who: StreamClaimant) {
        lease.release(who) { nativeParkPump() }
    }

    /**
     * Parks the running stream: the iso transfers are cancelled and the
     * streaming interface goes to alt 0, so a long pause costs the phone no
     * wakeups and the DAC no streaming, while both interfaces stay claimed
     * (letting go is what hands the DAC back to Android's kernel driver; see
     * [flushRing]). [isStreaming] stays true: it is the same stream, and
     * [resumePump] brings it back. False if nothing was running to park.
     * Blocks for as long as the transfers take to come back, a few ms.
     */
    fun parkPump(who: StreamClaimant): Boolean = lease.asHolder(who) { nativeParkPump() } ?: false

    /** Whether [parkPump] has parked the stream and nothing has resumed or stopped it. */
    fun isPumpParked(): Boolean = nativeIsPumpParked()

    /**
     * Brings a parked stream back the way [start] brings up its format: alt
     * setting, rate and hardware volume again, a fresh pump, and played and
     * written frames from zero. True if it streams (and when it was never
     * parked). False if the DAC refused: the stream is then down, exactly as
     * after a failed [start], and [isStreaming] says so.
     */
    fun resumePump(who: StreamClaimant): Boolean = lease.asHolder(who) {
        if (!nativeIsPumpParked()) return@asHolder true
        val ok = nativeResumePump()
        publishStart(ok)
        ok
    } ?: false

    private fun publishStart(ok: Boolean) {
        _isStreaming.value = ok
        // Always pull the rate inventory: native populates it during
        // start whether we succeeded or not (failure path's GET_RANGE
        // diagnostic loop also caches into supportedRates_), and the
        // UI wants to show "your DAC supports X / Y / Z kHz" even
        // when the requested rate isn't one of them.
        _supportedRates.value = ClockRateRange.decodeAll(nativeSupportedRates())
        if (ok) {
            _diagnostics.value = BypassDiagnostics.fromLongArray(nativeActiveStream())
            _lastStartError.value = null
        } else {
            // No active stream — but we still want the UI to render
            // the failure category. Diagnostics stays null so the
            // "currently active" block hides.
            _diagnostics.value = null
            val code = StartError.fromCode(nativeLastErrorCode())
            val detail = nativeLastErrorDetail().orEmpty()
            _lastStartError.value = StartFailure(code, detail)
        }
    }

    /**
     * The last [start] failed by the DAC not answering, rather than by
     * refusing: its requests ran into the USB timeout (5 s each).
     */
    @Volatile
    var startStalled = false
        private set

    /**
     * Lets go of the DAC after a [start] that failed, so Android can play on
     * it. A failed start keeps the interfaces it had claimed, and Android has
     * no sound card for the DAC while they are: the song the delegate then
     * played was heard nowhere until the DAC was unplugged. [lastStartError]
     * stays, for the screen that shows it.
     */
    fun giveBack(who: StreamClaimant) {
        lease.end(who) {
            nativeStop()
            _isStreaming.value = false
            _diagnostics.value = null
        }
    }

    /** Ends the stream: for its holder, or when nobody holds it; nothing while another player does. */
    fun stop(who: StreamClaimant) {
        lease.end(who) {
            nativeStop()
            _isStreaming.value = false
            _diagnostics.value = null
            _lastStartError.value = null
        }
    }

    /**
     * Discards any PCM still queued without releasing the streaming
     * interface. Use between tracks — releasing the interface lets
     * the Android kernel briefly re-grab it, after which the next
     * [start] gets `LIBUSB_ERROR_BUSY` and the user has to re-plug.
     */
    fun flushRing(who: StreamClaimant) {
        lease.asHolder(who) { nativeFlushRing() }
    }

    /**
     * True when the iso pump is already running a stream matching
     * the requested format. Lets [LibusbAudioSink.configure] skip a
     * stop/start cycle on track-to-track transitions when the format
     * is unchanged (the common case for an album).
     */
    fun isStreamingFormat(sampleRate: Int, bitsPerSample: Int, channels: Int): Boolean =
        nativeIsStreamingFormat(sampleRate, bitsPerSample, channels)

    /** Frames written since [start] or the last [flushRing] that the DAC has
     *  been sent: those in iso transfers that have completed. Audio still
     *  queued in transfers in flight (16-32 ms) is not counted yet, nor is the
     *  silence that fills an underrun.
     *  Used by [LibusbAudioSink.getCurrentPositionUs] for accurate playhead
     *  reporting — `framesWritten` (which the renderer sees as "consumed")
     *  runs ahead of realtime because the renderer fills the ring much faster
     *  than the DAC drains it. */
    fun playedFrames(): Long = nativePlayedFrames()

    /** Frames written and not yet sent to the DAC, in the ring or in
     *  transfers in flight. Used by [LibusbAudioSink.hasPendingData] /
     *  [isEnded] so Media3 knows when the sink has actually finished
     *  playback vs. just queued it. */
    fun pendingFrames(): Long = nativePendingFrames()

    /** Pushes [frames] frames from [buffer] (direct, native-byte-order),
     *  starting at the buffer's CURRENT POSITION. Position is load-bearing
     *  on retries: after a partial write (driver ring ran full) the
     *  unconsumed tail sits at a non-zero position, and the native side
     *  reads relative to that offset — resending from the buffer's start
     *  would duplicate PCM and scramble the stream. */
    fun write(who: StreamClaimant, buffer: ByteBuffer, frames: Int): Int {
        if (!buffer.isDirect) {
            Log.w(TAG, "write: non-direct ByteBuffer — caller must copy to a direct buffer first")
            return 0
        }
        // Refused, not waited for, when another player holds the stream or
        // is taking it this instant: this is the audio thread.
        return lease.tryAsHolder(who) { nativeWrite(buffer, buffer.position(), frames) } ?: 0
    }

    private external fun nativeInit(): Boolean
    private external fun nativeOpen(fd: Int): Boolean
    private external fun nativeClose()
    private external fun nativeIsOpen(): Boolean
    private external fun nativeStart(sampleRate: Int, bitsPerSample: Int, channels: Int): Boolean
    private external fun nativeStop()
    private external fun nativeParkPump(): Boolean
    private external fun nativeResumePump(): Boolean
    private external fun nativeIsPumpParked(): Boolean
    private external fun nativeFlushRing()
    private external fun nativeIsStreamingFormat(sampleRate: Int, bitsPerSample: Int, channels: Int): Boolean
    private external fun nativeWrite(buffer: ByteBuffer, byteOffset: Int, frames: Int): Int
    private external fun nativePlayedFrames(): Long
    private external fun nativePendingFrames(): Long
    /** Numeric category — see [StartError]; 0 = Ok / no failure recorded. */
    private external fun nativeLastErrorCode(): Int
    /** Free-form detail string from the native failure site. May be empty. */
    private external fun nativeLastErrorDetail(): String?
    /** Flat (clockId, minHz, maxHz, resHz) quads from the device's GET_RANGE,
     *  or null/empty when no clock-entity rate inventory is available. */
    private external fun nativeSupportedRates(): IntArray?
    private external fun nativeChannelCounts(): IntArray?
    /** Packed long[] of negotiated stream parameters; null when not streaming.
     *  See [BypassDiagnostics.fromLongArray] for the field layout. */
    private external fun nativeActiveStream(): LongArray?

    companion object {
        private const val TAG = "LibusbUacDriver"

        /** A refusal comes back in milliseconds; this long is a request left unanswered. */
        private const val STALLED_MS = 1_000L
        const val ACTION_USB_PERMISSION = "tf.monochrome.android.USB_PERMISSION"
    }
}
