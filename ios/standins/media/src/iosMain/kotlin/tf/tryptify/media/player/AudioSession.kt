package tf.tryptify.media.player

import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionMediaServicesWereResetNotification
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.setActive
import platform.Foundation.NSError
import platform.Foundation.NSLog
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import kotlin.concurrent.Volatile

/**
 * The app's one AVAudioSession: category playback, so the sound goes on with
 * the screen locked and with the ring switch on silent. Set by whoever starts
 * an output; asking again costs nothing.
 */
object AudioSession {

    @Volatile private var active = false
    @Volatile private var mixing = false

    /**
     * Whether other apps' sound goes on beside ours: what "ignore audio focus"
     * means on an iPhone. iOS gives the lock screen's controls to an app that
     * does not mix, so this is only on when the listener chose it.
     */
    fun setMixWithOthers(mix: Boolean) {
        if (mixing == mix) return
        mixing = mix
        if (active) apply()
    }

    /** Not before there is sound to play: it silences the other apps. */
    fun activate(): Boolean {
        if (active) return true
        return apply()
    }

    /** iOS ended the session: the next [activate] does the work again. */
    fun noteDeactivated() {
        active = false
    }

    // An interruption ends it, and so does iOS's media server starting again.
    private val watchers = listOf(
        AVAudioSessionInterruptionNotification, AVAudioSessionMediaServicesWereResetNotification,
    ).map { name ->
        NSNotificationCenter.defaultCenter.addObserverForName(name, null, null) { note ->
            val type = (note?.userInfo?.get(AVAudioSessionInterruptionTypeKey as Any) as? NSNumber)?.unsignedLongValue
            if (type == null || type == AVAudioSessionInterruptionTypeBegan) noteDeactivated()
        }
    }

    // Never a String after the format: Kotlin hands NSLog a C string for it, and "%@" takes that for an object and falls.
    private fun say(text: String) = NSLog("AudioSession: $text".replace("%", "%%"))

    private fun apply(): Boolean = memScoped {
        val session = AVAudioSession.sharedInstance()
        val error = alloc<ObjCObjectVar<NSError?>>()
        val options = if (mixing) AVAudioSessionCategoryOptionMixWithOthers else 0uL
        if (!session.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeDefault, options, error.ptr)) {
            say("category refused: ${error.value?.localizedDescription}")
        }
        val on = session.setActive(true, error.ptr)
        if (!on) say("not activated: ${error.value?.localizedDescription}")
        active = on
        on
    }
}
