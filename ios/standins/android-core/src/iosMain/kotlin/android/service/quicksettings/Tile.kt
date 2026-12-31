package android.service.quicksettings

import android.app.Service
import android.content.Intent
import android.os.IBinder

/** Android's Quick Settings. Nothing on an iPhone makes or binds one of these. */
class Tile internal constructor() {
    var state: Int = STATE_UNAVAILABLE
    var label: CharSequence? = null
    var subtitle: CharSequence? = null
    var contentDescription: CharSequence? = null
    var icon: Any? = null
    fun updateTile() = Unit

    companion object {
        const val STATE_UNAVAILABLE = 0
        const val STATE_INACTIVE = 1
        const val STATE_ACTIVE = 2
    }
}

open class TileService : Service() {
    val qsTile: Tile? get() = null
    val isLocked: Boolean get() = false
    override fun onBind(intent: Intent?): IBinder? = null
    open fun onTileAdded() = Unit
    open fun onTileRemoved() = Unit
    open fun onStartListening() = Unit
    open fun onStopListening() = Unit
    open fun onClick() = Unit
}
