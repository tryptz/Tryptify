package tf.tryptify.media.player

import androidx.media3.common.FlagSet
import tf.tryptify.android.laterOnMain

/**
 * Listeners told in order: what one of them does to the player while it is
 * being told is queued behind, so that all see the same story. Main thread.
 * [finished] is called once the run of events is over, with which they were.
 */
internal class ListenerSet<T : Any>(private val finished: ((T, FlagSet) -> Unit)?) {
    private class Holder<T : Any>(val listener: T) {
        var flags = FlagSet.Builder()
        var told = false
        var released = false
    }

    private val holders = ArrayList<Holder<T>>()
    private val queued = ArrayDeque<() -> Unit>()
    private val flushing = ArrayDeque<() -> Unit>()
    private var finishing = false

    fun add(listener: T) {
        if (holders.none { it.listener == listener }) holders += Holder(listener)
    }

    fun remove(listener: T) {
        val at = holders.indexOfFirst { it.listener == listener }
        if (at >= 0) letGo(holders.removeAt(at))
    }

    fun release() {
        val all = holders.toList()
        holders.clear()
        all.forEach(::letGo)
    }

    fun queue(flag: Int, event: (T) -> Unit) {
        val now = holders.toList()
        queued.addLast {
            for (h in now) if (!h.released) {
                if (flag >= 0) h.flags.add(flag)
                h.told = true
                event(h.listener)
            }
        }
    }

    fun flush() {
        if (queued.isEmpty()) return
        if (finished != null && !finishing) {
            finishing = true
            laterOnMain { finish() }
        }
        val alreadyRunning = flushing.isNotEmpty()
        flushing.addAll(queued)
        queued.clear()
        if (alreadyRunning) return
        while (flushing.isNotEmpty()) {
            try {
                flushing.first()()
            } finally {
                flushing.removeFirst()
            }
        }
    }

    fun send(flag: Int, event: (T) -> Unit) {
        queue(flag, event)
        flush()
    }

    private fun finish() {
        finishing = false
        for (h in holders.toList()) {
            if (!h.released && h.told) endRun(h)
            if (finishing) break
        }
    }

    private fun endRun(h: Holder<T>) {
        val flags = h.flags.build()
        h.flags = FlagSet.Builder()
        h.told = false
        finished?.invoke(h.listener, flags)
    }

    private fun letGo(h: Holder<T>) {
        h.released = true
        if (h.told) endRun(h)
    }
}
