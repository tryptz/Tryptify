package androidx.media3.session

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import tf.tryptify.android.laterOnMain
import tf.tryptify.android.onMain
import tf.tryptify.media.player.NoPlayer
import tf.tryptify.jvm.*
import java.util.concurrent.Future

/**
 * The app's hand on the player in its service. Media3's sends every request
 * over to another process and shows the result before it is there; here the
 * service is in this process, so the request is simply carried out.
 */
class MediaController private constructor(
    private val session: MediaSession,
    private val info: MediaSession.ControllerInfo,
    val connectedToken: SessionToken,
    private val listener: Listener,
    private val unbind: () -> Unit,
) : ForwardingPlayer(session.player) {

    interface Listener {
        fun onDisconnected(controller: MediaController) {}
        fun onError(controller: MediaController, message: String) {}
    }

    class Builder(private val context: Context, private val token: SessionToken) {
        private var listener: Listener = object : Listener {}
        private var hints = Bundle()

        fun setListener(listener: Listener): Builder = apply { this.listener = listener }
        fun setConnectionHints(connectionHints: Bundle): Builder = apply { hints = connectionHints }
        fun setApplicationLooper(looper: Looper): Builder = this

        /** Starts the service if need be. The answer never comes before this returns, as on Android. */
        fun buildAsync(): ListenableFuture<MediaController> {
            val future = SettableFuture.create<MediaController>()
            laterOnMain { if (!future.isDone()) connect(future) }
            return future
        }

        private fun connect(future: SettableFuture<MediaController>) {
            val component = token.component
            if (component == null) {
                future.setException(SecurityException("Session rejected the connection request."))
                return
            }
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    val self = this
                    laterOnMain { join(service, self, future) }
                }

                override fun onServiceDisconnected(name: ComponentName?) {}
                override fun onNullBinding(name: ComponentName?) {
                    future.setException(SecurityException("Session rejected the connection request."))
                }
            }
            val intent = Intent(MediaSessionService.SERVICE_INTERFACE).setComponent(component)
            if (!context.applicationContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                future.setException(SecurityException("Failed to bind to ${component.className}"))
            }
        }

        private fun join(service: IBinder?, connection: ServiceConnection, future: SettableFuture<MediaController>) {
            val app = context.applicationContext
            val info = MediaSession.ControllerInfo(context.packageName, hints)
            val session = (service as? MediaSessionService.SessionBinder)?.session(info)
            if (future.isDone() || session == null || !session.connect(info)) {
                app.unbindService(connection)
                future.setException(SecurityException("Session rejected the connection request."))
                return
            }
            val controller = MediaController(session, info, token, listener) { app.unbindService(connection) }
            session.disconnecting += controller.whenSessionEnds
            if (!future.set(controller)) controller.release()
        }
    }

    private val added = LinkedHashSet<Player.Listener>()
    private var connected = true
    private val whenSessionEnds: () -> Unit = ::letGo

    fun isConnected(): Boolean = connected
    val isConnected: Boolean get() = connected

    override fun addListener(listener: Player.Listener) {
        if (added.add(listener)) super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        if (added.remove(listener)) super.removeListener(listener)
    }

    override fun play() {
        if (connected) session.playRequested(info)
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) play() else super.setPlayWhenReady(false)
    }

    override fun setMediaItem(mediaItem: MediaItem) = setMediaItems(listOf(mediaItem))
    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) = setMediaItems(listOf(mediaItem), 0, startPositionMs)
    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) = setMediaItems(listOf(mediaItem), resetPosition)
    override fun setMediaItems(mediaItems: List<MediaItem>) = setMediaItems(mediaItems, true)
    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) =
        if (resetPosition) setMediaItems(mediaItems, C.INDEX_UNSET, C.TIME_UNSET)
        else setMediaItems(mediaItems, getCurrentMediaItemIndex(), getCurrentPosition())

    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
        if (connected) session.setRequested(info, mediaItems, startIndex, startPositionMs)
    }

    override fun addMediaItem(mediaItem: MediaItem) = addMediaItems(listOf(mediaItem))
    override fun addMediaItem(index: Int, mediaItem: MediaItem) = addMediaItems(index, listOf(mediaItem))
    override fun addMediaItems(mediaItems: List<MediaItem>) {
        if (connected) session.addRequested(info, mediaItems) { session.player.addMediaItems(it) }
    }

    override fun addMediaItems(index: Int, mediaItems: List<MediaItem>) {
        if (connected) session.addRequested(info, mediaItems) { session.player.addMediaItems(index, it) }
    }

    override fun replaceMediaItem(index: Int, mediaItem: MediaItem) = replaceMediaItems(index, index + 1, listOf(mediaItem))
    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>) {
        if (connected) session.addRequested(info, mediaItems) { session.player.replaceMediaItems(fromIndex, toIndex, it) }
    }

    /** Lets go of the session. Its player plays on. */
    override fun release() {
        if (!connected) return
        session.disconnecting -= whenSessionEnds
        letGo()
        session.disconnect(info)
    }

    private fun letGo() {
        if (!connected) return
        connected = false
        added.toList().forEach { super.removeListener(it) }
        added.clear()
        player = NoPlayer()
        unbind()
        laterOnMain { listener.onDisconnected(this) }
    }

    companion object {
        /** Drops a controller that is not wanted any more, whether it is there yet or not. */
        fun releaseFuture(controllerFuture: Future<out MediaController>) {
            if (controllerFuture.cancel(false)) return
            val controller = runCatching { controllerFuture.get() }.getOrNull() ?: return
            onMain { controller.release() }
        }
    }
}
