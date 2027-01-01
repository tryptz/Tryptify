package android.media

import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.roundToInt
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toLong
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionPortAirPlay
import platform.AVFAudio.AVAudioSessionPortBluetoothA2DP
import platform.AVFAudio.AVAudioSessionPortBluetoothHFP
import platform.AVFAudio.AVAudioSessionPortBluetoothLE
import platform.AVFAudio.AVAudioSessionPortBuiltInReceiver
import platform.AVFAudio.AVAudioSessionPortBuiltInSpeaker
import platform.AVFAudio.AVAudioSessionPortCarAudio
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.AVAudioSessionPortDisplayPort
import platform.AVFAudio.AVAudioSessionPortHDMI
import platform.AVFAudio.AVAudioSessionPortHeadphones
import platform.AVFAudio.AVAudioSessionPortLineOut
import platform.AVFAudio.AVAudioSessionPortUSBAudio
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.IOBufferDuration
import platform.AVFAudio.availableInputs
import platform.AVFAudio.currentRoute
import platform.AVFAudio.isOtherAudioPlaying
import platform.AVFAudio.maximumOutputNumberOfChannels
import platform.AVFAudio.outputVolume
import platform.AVFAudio.sampleRate
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import tf.tryptify.android.AppContext
import tf.tryptify.android.SystemServices
import tf.tryptify.jvm.UnsatisfiedLinkError
import tf.tryptify.media.output.NativeOutput
import tf.tryptify.media.output.held
import tf.tryptify.media.player.AudioSession

/**
 * The phone's sound: its volume, where it goes, and whose turn it is.
 *
 * Turns (audio focus) are kept in a stack inside the app, as Android keeps one
 * for all apps: the song preview quiets the song, and gives it back. Against
 * other apps and calls iOS decides, and its word reaches whoever is on top.
 */
class AudioManager internal constructor() {
    fun interface OnAudioFocusChangeListener {
        fun onAudioFocusChange(focusChange: Int)
    }

    // ---- volume

    /** The volume is the listener's alone on an iPhone: an app can read it and not set it. */
    val isVolumeFixed: Boolean get() = true

    fun getStreamMinVolume(@Suppress("UNUSED_PARAMETER") streamType: Int): Int = 0
    fun getStreamMaxVolume(@Suppress("UNUSED_PARAMETER") streamType: Int): Int = VOLUME_STEPS
    fun getStreamVolume(@Suppress("UNUSED_PARAMETER") streamType: Int): Int =
        (AVAudioSession.sharedInstance().outputVolume * VOLUME_STEPS).roundToInt()

    /** Does nothing, as on an Android device of fixed volume. */
    fun setStreamVolume(@Suppress("UNUSED_PARAMETER") streamType: Int, @Suppress("UNUSED_PARAMETER") index: Int, @Suppress("UNUSED_PARAMETER") flags: Int) {}
    fun adjustStreamVolume(@Suppress("UNUSED_PARAMETER") streamType: Int, @Suppress("UNUSED_PARAMETER") direction: Int, @Suppress("UNUSED_PARAMETER") flags: Int) {}
    fun isStreamMute(streamType: Int): Boolean = getStreamVolume(streamType) == 0

    // ---- the output

    /** A call takes the sound away from every app here, so ours never plays in one. */
    var mode: Int = MODE_NORMAL
        set(_) {}

    /** Whether another app is playing. */
    val isMusicActive: Boolean get() = AVAudioSession.sharedInstance().isOtherAudioPlaying()

    fun getProperty(key: String): String? {
        val session = AVAudioSession.sharedInstance()
        return when (key) {
            PROPERTY_OUTPUT_SAMPLE_RATE -> session.sampleRate.roundToInt().takeIf { it > 0 }?.toString()
            PROPERTY_OUTPUT_FRAMES_PER_BUFFER -> (session.IOBufferDuration * session.sampleRate).roundToInt().takeIf { it > 0 }?.toString()
            else -> null
        }
    }

    fun generateAudioSessionId(): Int = lock.held { ++lastSession }
    val spatializer: Spatializer = Spatializer()

    /** The ends of the route in use. iOS tells of no others: what is connected and not playing is not here. */
    fun getDevices(flags: Int): Array<AudioDeviceInfo> {
        val session = AVAudioSession.sharedInstance()
        val route = session.currentRoute
        val out = ArrayList<AudioDeviceInfo>()
        if (flags and GET_DEVICES_OUTPUTS != 0) {
            for (port in route.outputs) out += describe(port as? AVAudioSessionPortDescription ?: continue, session)
        }
        if (flags and GET_DEVICES_INPUTS != 0) {
            for (port in route.inputs) {
                val one = port as? AVAudioSessionPortDescription ?: continue
                out += AudioDeviceInfo(idOf(one), AudioDeviceInfo.TYPE_BUILTIN_MIC, one.portName, one.UID, false, IntArray(0), IntArray(0))
            }
        }
        return out.toTypedArray()
    }

    private fun describe(port: AVAudioSessionPortDescription, session: AVAudioSession): AudioDeviceInfo {
        val kind = port.portType
        val hasMicrophone = session.availableInputs.orEmpty().any { (it as? AVAudioSessionPortDescription)?.portType == AVAudioSessionPortUSBAudio }
        val type = when (kind) {
            AVAudioSessionPortBuiltInSpeaker -> AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            AVAudioSessionPortBuiltInReceiver -> AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            AVAudioSessionPortHeadphones -> AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            AVAudioSessionPortLineOut -> AudioDeviceInfo.TYPE_LINE_ANALOG
            AVAudioSessionPortBluetoothA2DP -> AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            AVAudioSessionPortBluetoothHFP -> AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            AVAudioSessionPortBluetoothLE -> AudioDeviceInfo.TYPE_BLE_HEADSET
            AVAudioSessionPortHDMI, AVAudioSessionPortDisplayPort -> AudioDeviceInfo.TYPE_HDMI
            AVAudioSessionPortUSBAudio -> if (hasMicrophone) AudioDeviceInfo.TYPE_USB_HEADSET else AudioDeviceInfo.TYPE_USB_DEVICE
            AVAudioSessionPortAirPlay -> AudioDeviceInfo.TYPE_IP
            AVAudioSessionPortCarAudio -> AudioDeviceInfo.TYPE_BUS
            else -> AudioDeviceInfo.TYPE_UNKNOWN
        }
        val channels = maxOf(port.channels?.size ?: 0, session.maximumOutputNumberOfChannels.toInt(), 1)
        val rate = session.sampleRate.roundToInt()
        // iOS names the speaker "Speaker"; Android leaves a phone's own ends to be named by their kind.
        val name = if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) null else port.portName
        return AudioDeviceInfo(idOf(port), type, name, port.UID, true, if (rate > 0) intArrayOf(rate) else IntArray(0), intArrayOf(channels))
    }

    private fun idOf(port: AVAudioSessionPortDescription): Int = (port.UID + port.portType).hashCode() and Int.MAX_VALUE

    private class Watcher(val callback: AudioDeviceCallback, val handler: Handler)

    private val lock = ReentrantLock()
    private var lastSession = 0
    private val watchers = ArrayList<Watcher>()
    private var known: Array<AudioDeviceInfo> = emptyArray()

    /** Told at once of what is there, then of every change. */
    fun registerAudioDeviceCallback(callback: AudioDeviceCallback, handler: Handler?) {
        val watcher = Watcher(callback, handler ?: Handler(Looper.getMainLooper()))
        val now = getDevices(GET_DEVICES_OUTPUTS)
        lock.held {
            if (watchers.any { it.callback === callback }) return
            watchers += watcher
            known = now
        }
        watcher.handler.post { if (watches(watcher)) callback.onAudioDevicesAdded(now) }
    }

    fun unregisterAudioDeviceCallback(callback: AudioDeviceCallback) {
        lock.held { watchers.removeAll { it.callback === callback } }
    }

    private fun watches(watcher: Watcher): Boolean = lock.held { watcher in watchers }

    private fun routeChanged() {
        val now = getDevices(GET_DEVICES_OUTPUTS)
        val (before, told) = lock.held { (known to watchers.toList()).also { known = now } }
        val gone = before.filter { it !in now }.toTypedArray()
        val came = now.filter { it !in before }.toTypedArray()
        for (watcher in told) watcher.handler.post {
            if (!watches(watcher)) return@post
            if (gone.isNotEmpty()) watcher.callback.onAudioDevicesRemoved(gone)
            if (came.isNotEmpty()) watcher.callback.onAudioDevicesAdded(came)
        }
    }

    // ---- whose turn it is

    private class Holder(val request: AudioFocusRequest) {
        /** What it was last told, or GAIN. */
        var state = AUDIOFOCUS_GAIN
    }

    /** The last is the one that plays. */
    private val stack = ArrayList<Holder>()
    private var interrupted = false

    fun requestAudioFocus(focusRequest: AudioFocusRequest): Int {
        // Not in a call: iOS refuses the session then.
        if (!AudioSession.activate()) return AUDIOFOCUS_REQUEST_FAILED
        lock.held {
            interrupted = false
            val top = stack.lastOrNull()
            if (top != null && top.request === focusRequest) {
                top.state = AUDIOFOCUS_GAIN
                return AUDIOFOCUS_REQUEST_GRANTED
            }
            stack.removeAll { it.request === focusRequest || it.request.listener === focusRequest.listener && focusRequest.listener != null }
            if (focusRequest.focusGain == AUDIOFOCUS_GAIN) {
                // For good: those before it are told, and forgotten.
                for (holder in stack) tell(holder, AUDIOFOCUS_LOSS)
                stack.clear()
            } else {
                val change = if (focusRequest.focusGain == AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK) AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK else AUDIOFOCUS_LOSS_TRANSIENT
                for (holder in stack) if (holder.state != AUDIOFOCUS_LOSS_TRANSIENT) tell(holder, change)
            }
            stack += Holder(focusRequest)
        }
        return AUDIOFOCUS_REQUEST_GRANTED
    }

    fun abandonAudioFocusRequest(focusRequest: AudioFocusRequest): Int {
        lock.held {
            val wasTop = stack.lastOrNull()?.request === focusRequest
            stack.removeAll { it.request === focusRequest }
            if (wasTop && !interrupted) stack.lastOrNull()?.let { if (it.state != AUDIOFOCUS_GAIN) tell(it, AUDIOFOCUS_GAIN) }
        }
        return AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun tell(holder: Holder, change: Int) {
        holder.state = change
        val listener = holder.request.listener ?: return
        (holder.request.handler ?: main).post { listener.onAudioFocusChange(change) }
    }

    private val main: Handler by lazy { Handler(Looper.getMainLooper()) }

    private fun interruption(began: Boolean, mayResume: Boolean) {
        if (began) AudioSession.noteDeactivated()
        lock.held {
            // Over already: the listener has pressed play since, and this end would pause them again.
            if (!began && !interrupted) return
            interrupted = began
            val top = stack.lastOrNull() ?: return
            when {
                began -> if (top.state != AUDIOFOCUS_LOSS_TRANSIENT) tell(top, AUDIOFOCUS_LOSS_TRANSIENT)
                mayResume -> { AudioSession.activate(); tell(top, AUDIOFOCUS_GAIN) }
                else -> {
                    // iOS says not to go on by ourselves.
                    stack.remove(top)
                    tell(top, AUDIOFOCUS_LOSS)
                }
            }
        }
    }

    init {
        shared = this
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(AVAudioSessionRouteChangeNotification, null, NSOperationQueue.mainQueue) { routeChanged() }
        center.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { note ->
            val info = note?.userInfo
            val type = (info?.get(AVAudioSessionInterruptionTypeKey as Any?) as? NSNumber)?.unsignedLongValue
            val options = (info?.get(AVAudioSessionInterruptionOptionKey as Any?) as? NSNumber)?.unsignedLongValue ?: 0uL
            interruption(type == AVAudioSessionInterruptionTypeBegan, options and AVAudioSessionInterruptionOptionShouldResume != 0uL)
        }
        try {
            NativeOutput.watchVolume(staticCFunction<Float, Unit> { shared?.volumeChanged() }.toLong())
        } catch (_: UnsatisfiedLinkError) {
            // Without the C++ (a unit test) the volume is only read when asked for.
        }
    }

    private fun volumeChanged() {
        main.post {
            AppContext.current.sendBroadcast(
                Intent(VOLUME_CHANGED_ACTION)
                    .putExtra(EXTRA_VOLUME_STREAM_TYPE, STREAM_MUSIC)
                    .putExtra(EXTRA_VOLUME_STREAM_VALUE, getStreamVolume(STREAM_MUSIC)),
            )
        }
    }

    companion object {
        private var shared: AudioManager? = null
        private const val VOLUME_STEPS = 100

        /** Once at the app's start, before anyone asks for the service. */
        fun install() = SystemServices.register("audio", AudioManager::class) { AudioManager() }

        const val STREAM_VOICE_CALL: Int = 0
        const val STREAM_SYSTEM: Int = 1
        const val STREAM_RING: Int = 2
        const val STREAM_MUSIC: Int = 3
        const val STREAM_ALARM: Int = 4
        const val STREAM_NOTIFICATION: Int = 5
        const val USE_DEFAULT_STREAM_TYPE: Int = Int.MIN_VALUE
        const val AUDIO_SESSION_ID_GENERATE: Int = 0
        const val ERROR: Int = -1

        const val AUDIOFOCUS_NONE: Int = 0
        const val AUDIOFOCUS_GAIN: Int = 1
        const val AUDIOFOCUS_GAIN_TRANSIENT: Int = 2
        const val AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK: Int = 3
        const val AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE: Int = 4
        const val AUDIOFOCUS_LOSS: Int = -1
        const val AUDIOFOCUS_LOSS_TRANSIENT: Int = -2
        const val AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: Int = -3
        const val AUDIOFOCUS_REQUEST_FAILED: Int = 0
        const val AUDIOFOCUS_REQUEST_GRANTED: Int = 1
        const val AUDIOFOCUS_REQUEST_DELAYED: Int = 2

        const val MODE_NORMAL: Int = 0
        const val MODE_RINGTONE: Int = 1
        const val MODE_IN_CALL: Int = 2
        const val MODE_IN_COMMUNICATION: Int = 3

        const val GET_DEVICES_INPUTS: Int = 1
        const val GET_DEVICES_OUTPUTS: Int = 2
        const val GET_DEVICES_ALL: Int = 3

        const val PROPERTY_OUTPUT_SAMPLE_RATE: String = "android.media.property.OUTPUT_SAMPLE_RATE"
        const val PROPERTY_OUTPUT_FRAMES_PER_BUFFER: String = "android.media.property.OUTPUT_FRAMES_PER_BUFFER"
        const val ACTION_AUDIO_BECOMING_NOISY: String = "android.media.AUDIO_BECOMING_NOISY"
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
    }
}

/** iOS makes headphones' sound spatial after the app, by the listener's wish, and does not say when: none, as far as can be known. */
class Spatializer internal constructor() {
    val immersiveAudioLevel: Int get() = SPATIALIZER_IMMERSIVE_LEVEL_NONE
    val isAvailable: Boolean get() = false
    val isEnabled: Boolean get() = false
    fun canBeSpatialized(@Suppress("UNUSED_PARAMETER") attributes: AudioAttributes, @Suppress("UNUSED_PARAMETER") format: AudioFormat): Boolean = false

    companion object {
        const val SPATIALIZER_IMMERSIVE_LEVEL_OTHER: Int = -1
        const val SPATIALIZER_IMMERSIVE_LEVEL_NONE: Int = 0
        const val SPATIALIZER_IMMERSIVE_LEVEL_MULTICHANNEL: Int = 1
    }
}
