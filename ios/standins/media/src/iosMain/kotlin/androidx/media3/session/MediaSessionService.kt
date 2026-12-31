package androidx.media3.session

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import androidx.media3.common.Player

/** Where a session can be found: in one of the app's services. */
class SessionToken internal constructor(val packageName: String, internal val component: ComponentName?) {
    constructor(context: Context, serviceComponent: ComponentName) : this(serviceComponent.packageName, serviceComponent)

    val serviceName: String get() = component?.className.orEmpty()
    val type: Int get() = if (component == null) TYPE_SESSION else TYPE_SESSION_SERVICE

    override fun equals(other: Any?): Boolean = other is SessionToken && packageName == other.packageName && component == other.component
    override fun hashCode(): Int = 31 * packageName.hashCode() + component.hashCode()

    companion object {
        const val TYPE_SESSION: Int = 0
        const val TYPE_SESSION_SERVICE: Int = 1
        const val TYPE_LIBRARY_SERVICE: Int = 2
    }
}

/** The service the app's player lives in. */
abstract class MediaSessionService : Service() {

    internal inner class SessionBinder : Binder() {
        fun session(info: MediaSession.ControllerInfo): MediaSession? = onGetSession(info)?.also(::addSession)
    }

    private val sessions = LinkedHashMap<MediaSession, Player.Listener>()
    private val binder by lazy { SessionBinder() }
    private var startedItself = false

    abstract fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession?

    override fun onBind(intent: Intent?): IBinder? = binder

    fun addSession(session: MediaSession) {
        if (session in sessions || session.isReleased) return
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = keepWhilePlaying()
        }
        sessions[session] = listener
        session.player.addListener(listener)
        keepWhilePlaying()
    }

    fun removeSession(session: MediaSession) {
        sessions.remove(session)?.let(session.player::removeListener)
    }

    fun getSessions(): List<MediaSession> = sessions.keys.toList()
    fun isSessionAdded(session: MediaSession): Boolean = session in sessions

    fun isPlaybackOngoing(): Boolean = sessions.keys.any {
        val p = it.player
        p.getPlayWhenReady() && (p.getPlaybackState() == Player.STATE_READY || p.getPlaybackState() == Player.STATE_BUFFERING)
    }

    fun pauseAllPlayersAndStopSelf() {
        sessions.keys.forEach { it.player.setPlayWhenReady(false) }
        stopSelf()
    }

    /** Playing music outlives the screen that started it: the service is then started, not only bound to. */
    private fun keepWhilePlaying() {
        if (startedItself || !isPlaybackOngoing()) return
        startedItself = true
        startService(Intent().setComponent(ComponentName(packageName, this::class.qualifiedName!!)))
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!isPlaybackOngoing()) stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        sessions.keys.toList().forEach(::removeSession)
    }

    companion object {
        const val SERVICE_INTERFACE: String = "androidx.media3.session.MediaSessionService"
    }
}
