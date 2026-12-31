package android.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import tf.tryptify.android.Notices

/** What Android would show. iOS has no lasting notification: one that only says work is going on is never shown. */
open class Notification() : Parcelable {
    var flags: Int = 0
    var contentIntent: PendingIntent? = null
    var actions: Array<Action>? = null
    var extras: Bundle = Bundle()
    var number: Int = 0
    var category: String? = null
    var visibility: Int = 0
    internal var channel: String? = null
    internal var title: String = ""
    internal var text: String = ""
    internal var silent: Boolean = false
    internal var onlyAlertOnce: Boolean = false
    val channelId: String? get() = channel

    class Action(val icon: Int, val title: CharSequence?, val actionIntent: PendingIntent?)

    companion object {
        const val FLAG_ONGOING_EVENT = 0x2
        const val FLAG_ONLY_ALERT_ONCE = 0x8
        const val FLAG_AUTO_CANCEL = 0x10
        const val FLAG_NO_CLEAR = 0x20
        const val FLAG_FOREGROUND_SERVICE = 0x40
        const val VISIBILITY_PUBLIC = 1
        const val VISIBILITY_PRIVATE = 0
        const val EXTRA_TITLE = "android.title"
        const val EXTRA_TEXT = "android.text"
        const val CATEGORY_SERVICE = "service"
        const val CATEGORY_PROGRESS = "progress"
        const val CATEGORY_TRANSPORT = "transport"
    }
}

class NotificationChannel(val id: String, var name: CharSequence?, var importance: Int) : Parcelable {
    var description: String? = null
    var lockscreenVisibility: Int = 0
    var group: String? = null
    private var badge = true
    fun canShowBadge(): Boolean = badge
    fun setShowBadge(showBadge: Boolean) { badge = showBadge }
    fun enableVibration(vibration: Boolean) = Unit
    fun enableLights(lights: Boolean) = Unit
    fun setBypassDnd(bypassDnd: Boolean) = Unit

    /** iOS has one sound for them all; whether there is one goes by [importance]. */
    fun setSound(sound: Uri?, audioAttributes: Any?) = Unit
}

class NotificationManager internal constructor() {
    private var channels: Map<String, NotificationChannel> = emptyMap()

    val notificationChannels: List<NotificationChannel> get() = channels.values.toList()
    fun createNotificationChannel(channel: NotificationChannel) { channels = channels + (channel.id to channel) }
    fun createNotificationChannels(channels: List<NotificationChannel>) = channels.forEach { createNotificationChannel(it) }
    fun getNotificationChannel(channelId: String): NotificationChannel? = channels[channelId]
    fun deleteNotificationChannel(channelId: String) { channels = channels - channelId }
    fun areNotificationsEnabled(): Boolean = Notices.allowed
    val importance: Int get() = if (Notices.allowed) IMPORTANCE_DEFAULT else IMPORTANCE_NONE

    fun notify(id: Int, notification: Notification) = notify(null, id, notification)
    fun notify(tag: String?, id: Int, notification: Notification) {
        val importance = channels[notification.channel]?.importance ?: IMPORTANCE_DEFAULT
        if (importance > IMPORTANCE_NONE) Notices.show(name(tag, id), notification, sound = !notification.silent && importance >= IMPORTANCE_DEFAULT)
    }

    fun cancel(id: Int) = cancel(null, id)
    fun cancel(tag: String?, id: Int) = Notices.hide(name(tag, id))
    fun cancelAll() = Notices.hideAll()

    private fun name(tag: String?, id: Int) = "${tag.orEmpty()}#$id"

    companion object {
        const val IMPORTANCE_UNSPECIFIED = -1000
        const val IMPORTANCE_NONE = 0
        const val IMPORTANCE_MIN = 1
        const val IMPORTANCE_LOW = 2
        const val IMPORTANCE_DEFAULT = 3
        const val IMPORTANCE_HIGH = 4
        const val IMPORTANCE_MAX = 5
    }
}

/** An intent for later. Sent when the listener taps the notification it came with. */
class PendingIntent internal constructor(private val action: () -> Unit) : Parcelable {
    class CanceledException(message: String? = null) : Exception(message)

    private var cancelled = false
    val isActivity: Boolean get() = true
    val creatorPackage: String? get() = platform.Foundation.NSBundle.mainBundle.bundleIdentifier

    fun send() {
        if (cancelled) throw CanceledException()
        action()
    }

    fun cancel() { cancelled = true }

    companion object {
        const val FLAG_ONE_SHOT = 1 shl 30
        const val FLAG_NO_CREATE = 1 shl 29
        const val FLAG_CANCEL_CURRENT = 1 shl 28
        const val FLAG_UPDATE_CURRENT = 1 shl 27
        const val FLAG_IMMUTABLE = 1 shl 26
        const val FLAG_MUTABLE = 1 shl 25

        /** The app itself is already in front when a tap is told: an intent that only opens it has nothing left to do. */
        fun getActivity(context: Context, requestCode: Int, intent: Intent, flags: Int): PendingIntent =
            PendingIntent { if (intent.action != Intent.ACTION_MAIN) context.startActivity(intent) }

        fun getActivity(context: Context, requestCode: Int, intent: Intent, flags: Int, options: Bundle?): PendingIntent =
            getActivity(context, requestCode, intent, flags)

        fun getService(context: Context, requestCode: Int, intent: Intent, flags: Int): PendingIntent =
            PendingIntent { context.startService(intent) }

        fun getForegroundService(context: Context, requestCode: Int, intent: Intent, flags: Int): PendingIntent =
            PendingIntent { context.startForegroundService(intent) }

        fun getBroadcast(context: Context, requestCode: Int, intent: Intent, flags: Int): PendingIntent =
            PendingIntent { context.sendBroadcast(intent) }
    }
}
