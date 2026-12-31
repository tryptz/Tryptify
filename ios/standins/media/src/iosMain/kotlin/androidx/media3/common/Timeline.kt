package androidx.media3.common


/** The playlist as the player sees it: one window, and one period, a song. */
abstract class Timeline protected constructor() {

    class Window {
        var uid: Any = SINGLE_WINDOW_UID
        var mediaItem: MediaItem = MediaItem.EMPTY
        var manifest: Any? = null
        var isSeekable: Boolean = false
        var isDynamic: Boolean = false
        var liveConfiguration: MediaItem.LiveConfiguration? = null
        var isPlaceholder: Boolean = false
        var defaultPositionUs: Long = 0
        var durationUs: Long = C.TIME_UNSET
        var firstPeriodIndex: Int = 0
        var lastPeriodIndex: Int = 0
        var positionInFirstPeriodUs: Long = 0

        val defaultPositionMs: Long get() = C.usToMs(defaultPositionUs)
        val durationMs: Long get() = C.usToMs(durationUs)
        fun isLive(): Boolean = liveConfiguration != null
        val isLive: Boolean get() = liveConfiguration != null

        companion object {
            val SINGLE_WINDOW_UID: Any = Any()
        }
    }

    class Period {
        var id: Any? = null
        var uid: Any? = null
        var windowIndex: Int = 0
        var durationUs: Long = C.TIME_UNSET
        var positionInWindowUs: Long = 0
        var isPlaceholder: Boolean = false

        val durationMs: Long get() = C.usToMs(durationUs)
    }

    abstract fun getWindowCount(): Int
    abstract fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window
    abstract fun getPeriodCount(): Int
    abstract fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period
    abstract fun getIndexOfPeriod(uid: Any): Int
    abstract fun getUidOfPeriod(periodIndex: Int): Any

    val windowCount: Int get() = getWindowCount()
    val periodCount: Int get() = getPeriodCount()

    fun isEmpty(): Boolean = getWindowCount() == 0
    val isEmpty: Boolean get() = getWindowCount() == 0

    fun getWindow(windowIndex: Int, window: Window): Window = getWindow(windowIndex, window, 0)
    fun getPeriod(periodIndex: Int, period: Period): Period = getPeriod(periodIndex, period, false)
    open fun getPeriodByUid(periodUid: Any, period: Period): Period = getPeriod(getIndexOfPeriod(periodUid), period, true)

    open fun getFirstWindowIndex(shuffleModeEnabled: Boolean): Int = if (isEmpty()) C.INDEX_UNSET else 0
    open fun getLastWindowIndex(shuffleModeEnabled: Boolean): Int = if (isEmpty()) C.INDEX_UNSET else getWindowCount() - 1

    open fun getNextWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int = when (repeatMode) {
        Player.REPEAT_MODE_ONE -> windowIndex
        Player.REPEAT_MODE_ALL ->
            if (windowIndex == getLastWindowIndex(shuffleModeEnabled)) getFirstWindowIndex(shuffleModeEnabled) else windowIndex + 1
        else -> if (windowIndex == getLastWindowIndex(shuffleModeEnabled)) C.INDEX_UNSET else windowIndex + 1
    }

    open fun getPreviousWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int = when (repeatMode) {
        Player.REPEAT_MODE_ONE -> windowIndex
        Player.REPEAT_MODE_ALL ->
            if (windowIndex == getFirstWindowIndex(shuffleModeEnabled)) getLastWindowIndex(shuffleModeEnabled) else windowIndex - 1
        else -> if (windowIndex == getFirstWindowIndex(shuffleModeEnabled)) C.INDEX_UNSET else windowIndex - 1
    }

    companion object {
        val EMPTY: Timeline = object : Timeline() {
            override fun getWindowCount(): Int = 0
            override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window =
                throw IndexOutOfBoundsException()

            override fun getPeriodCount(): Int = 0
            override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period = throw IndexOutOfBoundsException()
            override fun getIndexOfPeriod(uid: Any): Int = C.INDEX_UNSET
            override fun getUidOfPeriod(periodIndex: Int): Any = throw IndexOutOfBoundsException()
        }
    }
}
