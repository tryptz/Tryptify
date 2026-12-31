package android.content

import android.os.Handler
import android.os.Looper
import platform.Foundation.NSLock

abstract class BroadcastReceiver {
    abstract fun onReceive(context: Context, intent: Intent)
}

/** Broadcasts within the app: iOS has no others. Delivered on the main thread, or the handler asked for. */
internal object Broadcasts {
    private class Entry(val receiver: BroadcastReceiver, val filter: IntentFilter, val handler: Handler)

    private val lock = NSLock()
    private var entries: List<Entry> = emptyList()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun register(receiver: BroadcastReceiver?, filter: IntentFilter, scheduler: Handler?): Intent? {
        // A null receiver asks for the last sticky broadcast; there are none.
        if (receiver == null) return null
        change { it + Entry(receiver, filter, scheduler ?: main) }
        return null
    }

    fun unregister(receiver: BroadcastReceiver) {
        var found = false
        change { old -> old.filterNot { (it.receiver === receiver).also { hit -> if (hit) found = true } } }
        require(found) { "Receiver not registered: $receiver" }
    }

    fun send(context: Context, intent: Intent) {
        for (entry in entries) {
            if (!entry.filter.hasAction(intent.action)) continue
            entry.handler.post {
                // It may have been taken away while this waited.
                if (entries.any { it === entry }) entry.receiver.onReceive(context, intent)
            }
        }
    }

    private inline fun change(to: (List<Entry>) -> List<Entry>) {
        lock.lock()
        try {
            entries = to(entries)
        } finally {
            lock.unlock()
        }
    }
}
