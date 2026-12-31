package androidx.media3.session

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.Log
import androidx.media3.common.util.Util
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import tf.tryptify.android.onMain
import tf.tryptify.media.player.NowPlaying

/**
 * What stands between a player and those who drive it: the app's own screens
 * through a [MediaController], and iOS (lock screen, Control Centre, headphone
 * buttons) through [NowPlaying]. All in one process and on the main thread, so
 * a request is carried out before the call returns.
 */
open class MediaSession internal constructor(builder: Builder) {

    class ControllerInfo internal constructor(val packageName: String, val connectionHints: Bundle) {
        val uid: Int get() = 0
        val isTrusted: Boolean get() = true
        override fun toString(): String = "ControllerInfo {pkg=$packageName}"
    }

    class MediaItemsWithStartPosition(val mediaItems: List<MediaItem>, val startIndex: Int, val startPositionMs: Long) {
        override fun equals(other: Any?): Boolean =
            other is MediaItemsWithStartPosition && mediaItems == other.mediaItems && startIndex == other.startIndex &&
                startPositionMs == other.startPositionMs

        override fun hashCode(): Int = (mediaItems.hashCode() * 31 + startIndex) * 31 + startPositionMs.hashCode()
    }

    class ConnectionResult private constructor(val isAccepted: Boolean, val availablePlayerCommands: Player.Commands) {
        class AcceptedResultBuilder(session: MediaSession) {
            private var commands = DEFAULT_PLAYER_COMMANDS
            fun setAvailablePlayerCommands(commands: Player.Commands): AcceptedResultBuilder = apply { this.commands = commands }
            fun build(): ConnectionResult = ConnectionResult(true, commands)
        }

        companion object {
            val DEFAULT_PLAYER_COMMANDS: Player.Commands = Player.Commands.Builder().addAllCommands().build()
            fun accept(playerCommands: Player.Commands): ConnectionResult = ConnectionResult(true, playerCommands)
            fun reject(): ConnectionResult = ConnectionResult(false, Player.Commands.EMPTY)
        }
    }

    interface Callback {
        fun onConnect(session: MediaSession, controller: ControllerInfo): ConnectionResult =
            ConnectionResult.accept(ConnectionResult.DEFAULT_PLAYER_COMMANDS)

        fun onPostConnect(session: MediaSession, controller: ControllerInfo) {}
        fun onDisconnected(session: MediaSession, controller: ControllerInfo) {}

        /** The songs to really play for the ones asked for. */
        fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            if (mediaItems.any { it.localConfiguration == null }) Futures.immediateFailedFuture(UnsupportedOperationException())
            else Futures.immediateFuture(mediaItems)

        fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> = Futures.transform(
            onAddMediaItems(mediaSession, controller, mediaItems),
            { MediaItemsWithStartPosition(it, startIndex, startPositionMs) },
            MoreExecutors.directExecutor(),
        )

        /** Play was pressed and nothing is loaded: what to go on with. */
        fun onPlaybackResumption(mediaSession: MediaSession, controller: ControllerInfo): ListenableFuture<MediaItemsWithStartPosition> =
            Futures.immediateFailedFuture(UnsupportedOperationException())

        fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaItemsWithStartPosition> = onPlaybackResumption(mediaSession, controller)

        fun onPlayerInteractionFinished(session: MediaSession, controllerInfo: ControllerInfo, playerCommands: Player.Commands) {}
    }

    class Builder(internal val context: Context, internal val player: Player) {
        internal var id = ""
        internal var callback: Callback = object : Callback {}
        internal var bitmapLoader: BitmapLoader? = null
        internal var sessionActivity: PendingIntent? = null

        init {
            require(player.canAdvertiseSession())
        }

        fun setId(id: String): Builder = apply { this.id = id }
        fun setCallback(callback: Callback): Builder = apply { this.callback = callback }

        /** iOS opens the app by itself from the lock screen. */
        fun setSessionActivity(pendingIntent: PendingIntent): Builder = apply { sessionActivity = pendingIntent }
        fun setBitmapLoader(bitmapLoader: BitmapLoader): Builder = apply { this.bitmapLoader = bitmapLoader }
        fun build(): MediaSession = MediaSession(this)
    }

    private val callback = builder.callback
    private val controllers = LinkedHashSet<ControllerInfo>()
    private var sessionReleased = false
    private val system = ControllerInfo(builder.context.packageName, Bundle())

    val id: String = builder.id
    val player: Player = builder.player
    val sessionActivity: PendingIntent? = builder.sessionActivity
    val bitmapLoader: BitmapLoader =
        builder.bitmapLoader ?: CacheBitmapLoader(androidx.media3.datasource.DataSourceBitmapLoader(builder.context))
    val connectedControllers: List<ControllerInfo> get() = controllers.toList()
    val token: SessionToken by lazy { SessionToken(builder.context.packageName, null) }

    private val nowPlaying = NowPlaying(this)

    init {
        nowPlaying.start()
    }

    internal val isReleased: Boolean get() = sessionReleased
    internal val disconnecting = ArrayList<() -> Unit>()

    fun release() {
        if (sessionReleased) return
        sessionReleased = true
        nowPlaying.stop()
        disconnecting.toList().forEach { it() }
        disconnecting.clear()
        controllers.toList().forEach { callback.onDisconnected(this, it) }
        controllers.clear()
    }

    internal fun connect(controller: ControllerInfo): Boolean {
        if (sessionReleased || !callback.onConnect(this, controller).isAccepted) return false
        controllers += controller
        callback.onPostConnect(this, controller)
        return true
    }

    internal fun disconnect(controller: ControllerInfo) {
        if (controllers.remove(controller)) callback.onDisconnected(this, controller)
    }

    /** Play, from a screen or a button. With nothing loaded the app is asked what to go on with. */
    internal fun playRequested(controller: ControllerInfo = system) {
        if (sessionReleased) return
        if (player.getCurrentMediaItem() != null || !player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
            Util.handlePlayButtonAction(player)
            return
        }
        val future = callback.onPlaybackResumption(this, controller, true)
        whenDone(future, "Failed to resume playback") { resumed ->
            if (resumed == null) {
                Util.handlePlayButtonAction(player)
            } else if (!sessionReleased) {
                if (resumed.mediaItems.isNotEmpty()) setItems(resumed)
                Util.handlePlayButtonAction(player)
            }
        }
    }

    internal fun setRequested(controller: ControllerInfo, items: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
        val future = callback.onSetMediaItems(this, controller, items.toMutableList(), startIndex, startPositionMs)
        whenDone(future, "The songs were not taken") { if (it != null && !sessionReleased) setItems(it) }
    }

    /** [use] gets what the callback makes of the songs. */
    internal fun addRequested(controller: ControllerInfo, items: List<MediaItem>, use: (List<MediaItem>) -> Unit) {
        val future = callback.onAddMediaItems(this, controller, items.toMutableList())
        whenDone(future, "The songs were not taken") { if (it != null && !sessionReleased) use(it) }
    }

    private fun setItems(found: MediaItemsWithStartPosition) {
        if (found.startIndex == C.INDEX_UNSET) player.setMediaItems(found.mediaItems, true)
        else player.setMediaItems(found.mediaItems, found.startIndex, found.startPositionMs)
    }

    /** At once when the answer is there, so that what the caller does next finds it done. */
    private fun <T> whenDone(future: ListenableFuture<T>, complaint: String, use: (T?) -> Unit) {
        future.addListener(
            {
                val result = runCatching { future.get() }.onFailure { Log.w(TAG, "$complaint: ${it.message}") }.getOrNull()
                onMain { use(result) }
            },
            MoreExecutors.directExecutor(),
        )
    }

    private companion object {
        const val TAG = "MediaSession"
    }
}

/** Keeps the last picture, since it is asked for again at every change of state. */
class CacheBitmapLoader(private val bitmapLoader: BitmapLoader) : BitmapLoader {
    private class Kept(val data: ByteArray?, val uri: Uri?, val future: ListenableFuture<Bitmap>) {
        fun isOf(data: ByteArray?): Boolean = this.data != null && data != null && this.data.contentEquals(data)
        fun isOf(uri: Uri?): Boolean = this.uri != null && this.uri == uri
    }

    private var last: Kept? = null

    override fun supportsMimeType(mimeType: String): Boolean = bitmapLoader.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        last?.let { if (it.isOf(data)) return it.future }
        return bitmapLoader.decodeBitmap(data).also { last = Kept(data, null, it) }
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        last?.let { if (it.isOf(uri)) return it.future }
        return bitmapLoader.loadBitmap(uri).also { last = Kept(null, uri, it) }
    }

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
        last?.let { if (it.isOf(metadata.artworkUri) || it.isOf(metadata.artworkData)) return it.future }
        return bitmapLoader.loadBitmapFromMetadata(metadata)?.also { last = Kept(metadata.artworkData, metadata.artworkUri, it) }
    }
}
