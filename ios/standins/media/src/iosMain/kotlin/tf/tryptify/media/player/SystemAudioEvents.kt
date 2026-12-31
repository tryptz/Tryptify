package tf.tryptify.media.player

import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionMediaServicesWereResetNotification
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.darwin.NSObjectProtocol
import tf.tryptify.android.onMain

/** What iOS says of the sound, each told on the main thread. */
internal class SystemAudioEvents(
    /** The device being played to has gone: iOS would play on through the speaker. */
    private val onHeadphonesGone: () -> Unit,
    private val onInterrupted: (Boolean) -> Unit,
    private val onOutputLost: () -> Unit,
) {
    private var released = false
    private val watchers: List<NSObjectProtocol> = listOf(
        watch(AVAudioSessionRouteChangeNotification) { note ->
            if (number(note, AVAudioSessionRouteChangeReasonKey) == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) onHeadphonesGone()
        },
        watch(AVAudioSessionInterruptionNotification) { note ->
            onInterrupted(number(note, AVAudioSessionInterruptionTypeKey) == AVAudioSessionInterruptionTypeBegan)
        },
        watch(AVAudioSessionMediaServicesWereResetNotification) { onOutputLost() },
    )

    fun release() {
        released = true
        watchers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
    }

    private fun watch(name: String?, told: (NSNotification?) -> Unit): NSObjectProtocol =
        NSNotificationCenter.defaultCenter.addObserverForName(name, null, null) { note -> onMain { if (!released) told(note) } }

    private fun number(note: NSNotification?, key: String?): ULong? =
        (note?.userInfo?.get(key as Any) as? NSNumber)?.unsignedLongValue
}
