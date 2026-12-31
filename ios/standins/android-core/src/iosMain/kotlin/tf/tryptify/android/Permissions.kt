package tf.tryptify.android

import android.content.pm.PackageManager
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.AVAudioSessionRecordPermissionUndetermined
import platform.Foundation.NSBundle

/**
 * Android's permissions where iOS has the like. Its own files, the net and
 * playing on in the background an app has without asking; notifications and
 * the microphone are asked for; the rest iOS never grants.
 */
internal object Permissions {
    private const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
    private const val MICROPHONE = "android.permission.RECORD_AUDIO"

    private val given = setOf(
        "android.permission.READ_MEDIA_AUDIO", "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE", "android.permission.ACCESS_WIFI_STATE",
        "android.permission.WAKE_LOCK", "android.permission.VIBRATE", "android.permission.FOREGROUND_SERVICE",
        "android.permission.BLUETOOTH_CONNECT", "android.permission.MODIFY_AUDIO_SETTINGS",
    )

    fun check(permission: String): Int {
        val yes = when (permission) {
            NOTIFICATIONS -> Notices.allowed
            MICROPHONE -> AVAudioSession.sharedInstance().recordPermission == AVAudioSessionRecordPermissionGranted
            else -> permission in given
        }
        return if (yes) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    fun granted(permission: String): Boolean = check(permission) == PackageManager.PERMISSION_GRANTED

    /** iOS asks once. After a no, only its Settings change it: what Android calls denied for good. */
    fun canAskAgain(permission: String): Boolean = when (permission) {
        MICROPHONE -> mayAskMicrophone && AVAudioSession.sharedInstance().recordPermission == AVAudioSessionRecordPermissionUndetermined
        else -> false
    }

    /** An app that asks without saying why in its Info.plist is ended by iOS. */
    private val mayAskMicrophone: Boolean
        get() = NSBundle.mainBundle.objectForInfoDictionaryKey("NSMicrophoneUsageDescription") != null

    /** Asks for each in turn and answers on the main thread. */
    fun request(permissions: List<String>, then: (Map<String, Boolean>) -> Unit) {
        val answers = LinkedHashMap<String, Boolean>()
        fun next(index: Int) {
            val permission = permissions.getOrNull(index) ?: return onMain { then(answers) }
            fun answer(yes: Boolean) {
                answers[permission] = yes
                next(index + 1)
            }
            when {
                granted(permission) -> answer(true)
                permission == NOTIFICATIONS -> Notices.ask { answer(it) }
                permission == MICROPHONE && mayAskMicrophone ->
                    AVAudioSession.sharedInstance().requestRecordPermission { yes -> onMain { answer(yes) } }
                else -> answer(false)
            }
        }
        onMain { next(0) }
    }
}
