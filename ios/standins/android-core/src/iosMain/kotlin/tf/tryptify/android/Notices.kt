package tf.tryptify.android

import android.app.Notification
import android.app.PendingIntent
import android.util.Log
import platform.Foundation.NSBundle
import platform.Foundation.NSProcessInfo
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject
import kotlin.concurrent.Volatile

/**
 * The app's notifications, as iOS's own: "chart ready", "someone joined". One
 * that Android keeps up while work goes on (a progress bar) has no place on
 * iOS and is left out; the player's is iOS's Now Playing.
 */
internal object Notices {
    /** As iOS last said. It answers late, so it is asked at start and each time the app comes back. */
    @Volatile
    var allowed = false
        private set

    /** Asked once and refused: iOS will not ask again, only its Settings can. */
    @Volatile
    var refused = false
        private set

    private val taps = HashMap<String, PendingIntent?>()
    private var delegate: Delegate? = null

    // A test, or a tool, runs in no bundle, where asking for the center ends the process.
    private val center: UNUserNotificationCenter? by lazy {
        if (NSBundle.mainBundle.bundleIdentifier == null) null else UNUserNotificationCenter.currentNotificationCenter()
    }

    fun install() {
        val made = Delegate()
        delegate = made
        center?.delegate = made
        refresh()
        IosHost.onForeground { refresh() }
    }

    fun refresh(then: () -> Unit = {}) {
        val center = center ?: return then()
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val status = settings?.authorizationStatus
            allowed = status == UNAuthorizationStatusAuthorized || status == UNAuthorizationStatusProvisional ||
                status == UNAuthorizationStatusEphemeral
            refused = !allowed && status != null && status != UNAuthorizationStatusNotDetermined
            onMain(then)
        }
    }

    fun ask(then: (Boolean) -> Unit) {
        // Nobody is there to answer, and iOS's question would lie over every picture (tf.tryptify.selftest).
        if ("--selftest" in NSProcessInfo.processInfo.arguments) return then(false)
        val center = center ?: return then(false)
        val wanted = UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge
        center.requestAuthorizationWithOptions(wanted) { granted, _ -> refresh { then(granted) } }
    }

    fun show(name: String, notification: Notification, sound: Boolean) {
        if (notification.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        val center = center ?: return
        val content = UNMutableNotificationContent()
        content.setTitle(notification.title)
        content.setBody(notification.text)
        if (sound) content.setSound(UNNotificationSound.defaultSound)
        onMain { taps[name] = notification.contentIntent }
        // The same name replaces the one before, as on Android.
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(name, content, null)) { error ->
            if (error != null) Log.w("Notices", "not shown: ${error.localizedDescription}")
        }
    }

    fun hide(name: String) {
        center?.removePendingNotificationRequestsWithIdentifiers(listOf(name))
        center?.removeDeliveredNotificationsWithIdentifiers(listOf(name))
    }

    fun hideAll() { center?.removeAllDeliveredNotifications() }

    private class Delegate : NSObject(), UNUserNotificationCenterDelegateProtocol {
        /** Shown while the app is open too, as Android does. */
        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            willPresentNotification: UNNotification,
            withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
        ) = withCompletionHandler(
            UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList or UNNotificationPresentationOptionSound,
        )

        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            didReceiveNotificationResponse: UNNotificationResponse,
            withCompletionHandler: () -> Unit,
        ) {
            val name = didReceiveNotificationResponse.notification.request.identifier
            onMain {
                try {
                    taps.remove(name)?.send()
                } catch (e: Exception) {
                    Log.w("Notices", "the tap led nowhere", e)
                }
                withCompletionHandler()
            }
        }
    }
}
