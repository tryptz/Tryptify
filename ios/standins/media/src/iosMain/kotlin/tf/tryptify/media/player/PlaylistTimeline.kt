package tf.tryptify.media.player

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline

/** One song of the playlist, as far as it is known. */
internal class PlaylistEntry(
    val uid: Any,
    val item: MediaItem,
    val durationUs: Long = C.TIME_UNSET,
    val isSeekable: Boolean = false,
    val isLive: Boolean = false,
    /** Not opened yet: what it says of itself is a guess. */
    val isPlaceholder: Boolean = true,
) {
    fun copy(
        item: MediaItem = this.item,
        durationUs: Long = this.durationUs,
        isSeekable: Boolean = this.isSeekable,
        isLive: Boolean = this.isLive,
        isPlaceholder: Boolean = this.isPlaceholder,
    ) = PlaylistEntry(uid, item, durationUs, isSeekable, isLive, isPlaceholder)

    override fun equals(other: Any?): Boolean =
        this === other || other is PlaylistEntry && uid == other.uid && item == other.item && durationUs == other.durationUs &&
            isSeekable == other.isSeekable && isLive == other.isLive && isPlaceholder == other.isPlaceholder

    override fun hashCode(): Int = uid.hashCode()
}

/** The playlist: a window and a period a song, and the order they are shuffled in. Never changes; a change is a new one. */
internal class PlaylistTimeline(val entries: List<PlaylistEntry>, shuffleOrder: List<Int>? = null) : Timeline() {

    /** Where each song is in the shuffled order: order[0] plays first. */
    val order: List<Int> = shuffleOrder?.takeIf { it.size == entries.size } ?: entries.indices.shuffled()

    fun indexOf(uid: Any?): Int = entries.indexOfFirst { it.uid === uid }

    override fun getWindowCount(): Int = entries.size
    override fun getPeriodCount(): Int = entries.size

    override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
        val e = entries[windowIndex]
        window.uid = e.uid
        window.mediaItem = e.item
        window.manifest = null
        window.isSeekable = e.isSeekable
        window.isDynamic = e.isPlaceholder || e.isLive
        window.liveConfiguration = if (e.isLive) e.item.liveConfiguration else null
        window.isPlaceholder = e.isPlaceholder
        window.defaultPositionUs = 0
        window.durationUs = e.durationUs
        window.firstPeriodIndex = windowIndex
        window.lastPeriodIndex = windowIndex
        window.positionInFirstPeriodUs = 0
        return window
    }

    override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period {
        val e = entries[periodIndex]
        period.id = if (setIds) e.uid else null
        period.uid = if (setIds) e.uid else null
        period.windowIndex = periodIndex
        period.durationUs = e.durationUs
        period.positionInWindowUs = 0
        period.isPlaceholder = e.isPlaceholder
        return period
    }

    override fun getIndexOfPeriod(uid: Any): Int = indexOf(uid).let { if (it < 0) C.INDEX_UNSET else it }
    override fun getUidOfPeriod(periodIndex: Int): Any = entries[periodIndex].uid

    override fun getFirstWindowIndex(shuffleModeEnabled: Boolean): Int = when {
        entries.isEmpty() -> C.INDEX_UNSET
        shuffleModeEnabled -> order.first()
        else -> 0
    }

    override fun getLastWindowIndex(shuffleModeEnabled: Boolean): Int = when {
        entries.isEmpty() -> C.INDEX_UNSET
        shuffleModeEnabled -> order.last()
        else -> entries.size - 1
    }

    override fun getNextWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int =
        step(windowIndex, repeatMode, shuffleModeEnabled, 1)

    override fun getPreviousWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int =
        step(windowIndex, repeatMode, shuffleModeEnabled, -1)

    private fun step(from: Int, repeatMode: Int, shuffle: Boolean, by: Int): Int {
        if (entries.isEmpty()) return C.INDEX_UNSET
        if (repeatMode == Player.REPEAT_MODE_ONE) return from
        val at = (if (shuffle) order.indexOf(from) else from) + by
        val wrapped = when {
            at in entries.indices -> at
            repeatMode == Player.REPEAT_MODE_ALL -> if (by > 0) 0 else entries.size - 1
            else -> return C.INDEX_UNSET
        }
        return if (shuffle) order[wrapped] else wrapped
    }

    /** Songs put in at [index]; the new ones land anywhere in the shuffled order. */
    fun inserted(index: Int, more: List<PlaylistEntry>): PlaylistTimeline {
        val moved = order.map { if (it >= index) it + more.size else it }.toMutableList()
        for (i in more.indices) moved.add(kotlin.random.Random.nextInt(moved.size + 1), index + i)
        return PlaylistTimeline(entries.toMutableList().apply { addAll(index, more) }, moved)
    }

    fun removed(from: Int, to: Int): PlaylistTimeline = PlaylistTimeline(
        entries.filterIndexed { i, _ -> i !in from until to },
        order.filter { it !in from until to }.map { if (it >= to) it - (to - from) else it },
    )

    fun moved(from: Int, to: Int, newIndex: Int): PlaylistTimeline {
        val list = entries.toMutableList()
        val part = List(to - from) { list.removeAt(from) }
        list.addAll(newIndex, part)
        val places = HashMap<Any, Int>()
        list.forEachIndexed { i, e -> places[e.uid] = i }
        return PlaylistTimeline(list, order.map { places.getValue(entries[it].uid) })
    }

    fun replaced(index: Int, entry: PlaylistEntry): PlaylistTimeline =
        PlaylistTimeline(entries.toMutableList().apply { set(index, entry) }, order)

    override fun equals(other: Any?): Boolean =
        this === other || other is PlaylistTimeline && entries == other.entries && order == other.order

    override fun hashCode(): Int = entries.hashCode()

    companion object {
        val NONE = PlaylistTimeline(emptyList(), emptyList())
    }
}
