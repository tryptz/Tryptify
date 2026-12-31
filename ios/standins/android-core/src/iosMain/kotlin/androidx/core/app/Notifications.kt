package androidx.core.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.os.Bundle

/** Builds a notification as the app writes it; [tf.tryptify.android.Notices] says which of them iOS shows. */
open class NotificationCompat private constructor() {
    abstract class Style {
        internal open val big: String? get() = null
    }

    class BigTextStyle : Style() {
        private var text: String? = null
        override val big: String? get() = text
        fun bigText(cs: CharSequence?): BigTextStyle = apply { text = cs?.toString() }
        fun setBigContentTitle(title: CharSequence?): BigTextStyle = this
        fun setSummaryText(cs: CharSequence?): BigTextStyle = this
    }

    class InboxStyle : Style() {
        private val lines = ArrayList<String>()
        override val big: String? get() = lines.joinToString("\n").ifEmpty { null }
        fun addLine(cs: CharSequence?): InboxStyle = apply { cs?.let { lines += it.toString() } }
        fun setBigContentTitle(title: CharSequence?): InboxStyle = this
        fun setSummaryText(cs: CharSequence?): InboxStyle = this
    }

    class Action(val icon: Int, val title: CharSequence?, val actionIntent: PendingIntent?)

    class Builder(private val context: Context, private val channelId: String) {
        private var title = ""
        private var text = ""
        private var style: Style? = null
        private var intent: PendingIntent? = null
        private var flags = 0
        private var silent = false
        private var actions = ArrayList<Notification.Action>()
        private var extras = Bundle()
        private var kind: String? = null

        private fun flag(flag: Int, on: Boolean) = apply { flags = if (on) flags or flag else flags and flag.inv() }

        fun setContentTitle(title: CharSequence?): Builder = apply { this.title = title?.toString().orEmpty() }
        fun setContentText(text: CharSequence?): Builder = apply { this.text = text?.toString().orEmpty() }
        fun setSubText(text: CharSequence?): Builder = this
        fun setTicker(tickerText: CharSequence?): Builder = this
        fun setStyle(style: Style?): Builder = apply { this.style = style }
        fun setContentIntent(intent: PendingIntent?): Builder = apply { this.intent = intent }
        fun setDeleteIntent(intent: PendingIntent?): Builder = this
        fun setSmallIcon(icon: Int): Builder = this
        fun setLargeIcon(icon: Any?): Builder = this
        fun setColor(argb: Int): Builder = this
        fun setPriority(pri: Int): Builder = this
        fun setCategory(category: String?): Builder = apply { kind = category }
        fun setVisibility(visibility: Int): Builder = this
        fun setGroup(groupKey: String?): Builder = this
        fun setShowWhen(show: Boolean): Builder = this
        fun setWhen(`when`: Long): Builder = this
        fun setProgress(max: Int, progress: Int, indeterminate: Boolean): Builder = this
        fun setForegroundServiceBehavior(behavior: Int): Builder = this
        fun setOngoing(ongoing: Boolean): Builder = flag(Notification.FLAG_ONGOING_EVENT, ongoing)
        fun setOnlyAlertOnce(onlyAlertOnce: Boolean): Builder = flag(Notification.FLAG_ONLY_ALERT_ONCE, onlyAlertOnce)
        fun setAutoCancel(autoCancel: Boolean): Builder = flag(Notification.FLAG_AUTO_CANCEL, autoCancel)
        fun setSilent(silent: Boolean): Builder = apply { this.silent = silent }
        fun setExtras(extras: Bundle?): Builder = apply { this.extras = extras ?: Bundle() }
        fun addAction(icon: Int, title: CharSequence?, intent: PendingIntent?): Builder = apply { actions += Notification.Action(icon, title, intent) }
        fun addAction(action: Action): Builder = addAction(action.icon, action.title, action.actionIntent)

        fun build(): Notification = Notification().also {
            it.channel = channelId
            it.title = title
            it.text = style?.big ?: text
            it.flags = flags
            it.silent = silent
            it.onlyAlertOnce = flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
            it.contentIntent = intent
            it.actions = actions.toTypedArray().takeIf { list -> list.isNotEmpty() }
            it.extras = extras
            it.category = kind
        }
    }

    companion object {
        const val PRIORITY_MIN = -2
        const val PRIORITY_LOW = -1
        const val PRIORITY_DEFAULT = 0
        const val PRIORITY_HIGH = 1
        const val PRIORITY_MAX = 2
        const val VISIBILITY_PUBLIC = 1
        const val VISIBILITY_PRIVATE = 0
        const val CATEGORY_SERVICE = "service"
        const val CATEGORY_PROGRESS = "progress"
        const val CATEGORY_TRANSPORT = "transport"
        const val CATEGORY_MESSAGE = "msg"
        const val FOREGROUND_SERVICE_IMMEDIATE = 1
    }
}

class NotificationManagerCompat private constructor(private val context: Context) {
    private val manager get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
    fun areNotificationsEnabled(): Boolean = manager.areNotificationsEnabled()
    fun notify(id: Int, notification: Notification) = manager.notify(id, notification)
    fun cancel(id: Int) = manager.cancel(id)
    fun cancelAll() = manager.cancelAll()

    companion object {
        fun from(context: Context): NotificationManagerCompat = NotificationManagerCompat(context)
    }
}

object ServiceCompat {
    const val START_STICKY = 1
    const val STOP_FOREGROUND_REMOVE = 1
    const val STOP_FOREGROUND_DETACH = 2
    fun stopForeground(service: Service, flags: Int) = service.stopForeground(flags)
    fun startForeground(service: Service, id: Int, notification: Notification, foregroundServiceType: Int) =
        service.startForeground(id, notification, foregroundServiceType)
}

object ActivityCompat {
    fun requestPermissions(activity: android.app.Activity, permissions: Array<String>, requestCode: Int) =
        activity.requestPermissions(permissions, requestCode)

    fun shouldShowRequestPermissionRationale(activity: android.app.Activity, permission: String): Boolean =
        activity.shouldShowRequestPermissionRationale(permission)
}
