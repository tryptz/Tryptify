package android.view

import android.os.Parcelable
import android.os.SystemClock

abstract class InputEvent : Parcelable {
    abstract val eventTime: Long
    abstract val deviceId: Int
    abstract val source: Int
}

open class KeyEvent(
    val downTime: Long,
    override val eventTime: Long,
    val action: Int,
    val keyCode: Int,
    val repeatCount: Int = 0,
    val metaState: Int = 0,
) : InputEvent() {
    constructor(action: Int, code: Int) : this(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), action, code)

    override val deviceId: Int get() = 0
    override val source: Int get() = 0x101
    val isShiftPressed: Boolean get() = metaState and META_SHIFT_ON != 0
    val isCtrlPressed: Boolean get() = metaState and META_CTRL_ON != 0
    val isAltPressed: Boolean get() = metaState and META_ALT_ON != 0

    companion object {
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val META_SHIFT_ON = 1
        const val META_ALT_ON = 2
        const val META_CTRL_ON = 0x1000

        const val KEYCODE_UNKNOWN = 0
        const val KEYCODE_HOME = 3
        const val KEYCODE_BACK = 4
        const val KEYCODE_0 = 7
        const val KEYCODE_9 = 16
        const val KEYCODE_DPAD_UP = 19
        const val KEYCODE_DPAD_DOWN = 20
        const val KEYCODE_DPAD_LEFT = 21
        const val KEYCODE_DPAD_RIGHT = 22
        const val KEYCODE_DPAD_CENTER = 23
        const val KEYCODE_VOLUME_UP = 24
        const val KEYCODE_VOLUME_DOWN = 25
        const val KEYCODE_A = 29
        const val KEYCODE_Z = 54
        const val KEYCODE_COMMA = 55
        const val KEYCODE_PERIOD = 56
        const val KEYCODE_ALT_LEFT = 57
        const val KEYCODE_ALT_RIGHT = 58
        const val KEYCODE_SHIFT_LEFT = 59
        const val KEYCODE_SHIFT_RIGHT = 60
        const val KEYCODE_TAB = 61
        const val KEYCODE_SPACE = 62
        const val KEYCODE_ENTER = 66
        const val KEYCODE_DEL = 67
        const val KEYCODE_GRAVE = 68
        const val KEYCODE_MINUS = 69
        const val KEYCODE_EQUALS = 70
        const val KEYCODE_LEFT_BRACKET = 71
        const val KEYCODE_RIGHT_BRACKET = 72
        const val KEYCODE_BACKSLASH = 73
        const val KEYCODE_SEMICOLON = 74
        const val KEYCODE_APOSTROPHE = 75
        const val KEYCODE_SLASH = 76
        const val KEYCODE_MENU = 82
        const val KEYCODE_HEADSETHOOK = 79
        const val KEYCODE_MEDIA_PLAY_PAUSE = 85
        const val KEYCODE_MEDIA_STOP = 86
        const val KEYCODE_MEDIA_NEXT = 87
        const val KEYCODE_MEDIA_PREVIOUS = 88
        const val KEYCODE_MEDIA_REWIND = 89
        const val KEYCODE_MEDIA_FAST_FORWARD = 90
        const val KEYCODE_PAGE_UP = 92
        const val KEYCODE_PAGE_DOWN = 93
        const val KEYCODE_ESCAPE = 111
        const val KEYCODE_FORWARD_DEL = 112
        const val KEYCODE_CTRL_LEFT = 113
        const val KEYCODE_CTRL_RIGHT = 114
        const val KEYCODE_CAPS_LOCK = 115
        const val KEYCODE_META_LEFT = 117
        const val KEYCODE_META_RIGHT = 118
        const val KEYCODE_MOVE_HOME = 122
        const val KEYCODE_MOVE_END = 123
        const val KEYCODE_INSERT = 124
        const val KEYCODE_MEDIA_PLAY = 126
        const val KEYCODE_MEDIA_PAUSE = 127
        const val KEYCODE_F1 = 131
        const val KEYCODE_F12 = 142
        const val KEYCODE_NUM_LOCK = 143
        const val KEYCODE_NUMPAD_0 = 144
        const val KEYCODE_NUMPAD_9 = 153
        const val KEYCODE_NUMPAD_DIVIDE = 154
        const val KEYCODE_NUMPAD_MULTIPLY = 155
        const val KEYCODE_NUMPAD_SUBTRACT = 156
        const val KEYCODE_NUMPAD_ADD = 157
        const val KEYCODE_NUMPAD_DOT = 158
        const val KEYCODE_NUMPAD_ENTER = 160
        const val KEYCODE_NUMPAD_EQUALS = 161
        const val KEYCODE_VOLUME_MUTE = 164

        fun keyCodeToString(keyCode: Int): String = when (keyCode) {
            in KEYCODE_A..KEYCODE_Z -> "KEYCODE_" + ('A' + (keyCode - KEYCODE_A))
            in KEYCODE_0..KEYCODE_9 -> "KEYCODE_" + (keyCode - KEYCODE_0)
            in KEYCODE_F1..KEYCODE_F12 -> "KEYCODE_F" + (keyCode - KEYCODE_F1 + 1)
            in KEYCODE_NUMPAD_0..KEYCODE_NUMPAD_9 -> "KEYCODE_NUMPAD_" + (keyCode - KEYCODE_NUMPAD_0)
            else -> names[keyCode]?.let { "KEYCODE_$it" } ?: keyCode.toString()
        }

        private val names = mapOf(
            KEYCODE_DPAD_UP to "DPAD_UP", KEYCODE_DPAD_DOWN to "DPAD_DOWN", KEYCODE_DPAD_LEFT to "DPAD_LEFT", KEYCODE_DPAD_RIGHT to "DPAD_RIGHT",
            KEYCODE_DPAD_CENTER to "DPAD_CENTER", KEYCODE_COMMA to "COMMA", KEYCODE_PERIOD to "PERIOD", KEYCODE_ALT_LEFT to "ALT_LEFT",
            KEYCODE_ALT_RIGHT to "ALT_RIGHT", KEYCODE_SHIFT_LEFT to "SHIFT_LEFT", KEYCODE_SHIFT_RIGHT to "SHIFT_RIGHT", KEYCODE_TAB to "TAB",
            KEYCODE_SPACE to "SPACE", KEYCODE_ENTER to "ENTER", KEYCODE_DEL to "DEL", KEYCODE_GRAVE to "GRAVE", KEYCODE_MINUS to "MINUS",
            KEYCODE_EQUALS to "EQUALS", KEYCODE_LEFT_BRACKET to "LEFT_BRACKET", KEYCODE_RIGHT_BRACKET to "RIGHT_BRACKET",
            KEYCODE_BACKSLASH to "BACKSLASH", KEYCODE_SEMICOLON to "SEMICOLON", KEYCODE_APOSTROPHE to "APOSTROPHE", KEYCODE_SLASH to "SLASH",
            KEYCODE_PAGE_UP to "PAGE_UP", KEYCODE_PAGE_DOWN to "PAGE_DOWN", KEYCODE_ESCAPE to "ESCAPE", KEYCODE_FORWARD_DEL to "FORWARD_DEL",
            KEYCODE_CTRL_LEFT to "CTRL_LEFT", KEYCODE_CTRL_RIGHT to "CTRL_RIGHT", KEYCODE_CAPS_LOCK to "CAPS_LOCK",
            KEYCODE_META_LEFT to "META_LEFT", KEYCODE_META_RIGHT to "META_RIGHT", KEYCODE_MOVE_HOME to "MOVE_HOME", KEYCODE_MOVE_END to "MOVE_END",
            KEYCODE_INSERT to "INSERT", KEYCODE_NUMPAD_ENTER to "NUMPAD_ENTER", KEYCODE_BACK to "BACK", KEYCODE_VOLUME_UP to "VOLUME_UP",
            KEYCODE_VOLUME_DOWN to "VOLUME_DOWN",
        )
    }
}

/** A touch, with the moves since the last one. Points are in pixels. */
class MotionEvent private constructor(
    var downTime: Long,
    var action: Int,
    private val properties: Array<PointerProperties>,
    var metaState: Int,
    var buttonState: Int,
    val xPrecision: Float,
    val yPrecision: Float,
    override val deviceId: Int,
    var edgeFlags: Int,
    override val source: Int,
    val flags: Int,
) : InputEvent() {
    class PointerProperties() {
        constructor(other: PointerProperties) : this() { copyFrom(other) }

        var id = 0
        var toolType = 0
        fun copyFrom(other: PointerProperties) { id = other.id; toolType = other.toolType }
        fun clear() { id = 0; toolType = 0 }
    }

    class PointerCoords() {
        constructor(other: PointerCoords) : this() { copyFrom(other) }

        var x = 0f
        var y = 0f
        var pressure = 0f
        var size = 0f
        fun copyFrom(other: PointerCoords) { x = other.x; y = other.y; pressure = other.pressure; size = other.size }
        fun clear() { x = 0f; y = 0f; pressure = 0f; size = 0f }
    }

    private class Sample(val time: Long, val points: Array<PointerCoords>)

    /** Oldest first; the last is the event itself. */
    private val samples = ArrayList<Sample>()

    override val eventTime: Long get() = samples.last().time
    val actionMasked: Int get() = action and ACTION_MASK
    val actionIndex: Int get() = action and ACTION_POINTER_INDEX_MASK shr ACTION_POINTER_INDEX_SHIFT
    val pointerCount: Int get() = properties.size
    val historySize: Int get() = samples.size - 1
    val x: Float get() = getX(0)
    val y: Float get() = getY(0)
    val rawX: Float get() = x
    val rawY: Float get() = y
    val pressure: Float get() = samples.last().points[0].pressure

    fun getX(pointerIndex: Int): Float = samples.last().points[pointerIndex].x
    fun getY(pointerIndex: Int): Float = samples.last().points[pointerIndex].y
    fun getPointerId(pointerIndex: Int): Int = properties[pointerIndex].id
    fun findPointerIndex(pointerId: Int): Int = properties.indexOfFirst { it.id == pointerId }
    fun getHistoricalEventTime(pos: Int): Long = samples[history(pos)].time
    fun getHistoricalX(pointerIndex: Int, pos: Int): Float = samples[history(pos)].points[pointerIndex].x
    fun getHistoricalY(pointerIndex: Int, pos: Int): Float = samples[history(pos)].points[pointerIndex].y
    fun getPointerProperties(pointerIndex: Int, outPointerProperties: PointerProperties) = outPointerProperties.copyFrom(properties[pointerIndex])
    fun getPointerCoords(pointerIndex: Int, outPointerCoords: PointerCoords) = outPointerCoords.copyFrom(samples.last().points[pointerIndex])
    fun getHistoricalPointerCoords(pointerIndex: Int, pos: Int, outPointerCoords: PointerCoords) =
        outPointerCoords.copyFrom(samples[history(pos)].points[pointerIndex])

    private fun history(pos: Int): Int = pos.also { require(it in 0 until historySize) { "historyPos out of range" } }

    fun addBatch(eventTime: Long, pointerCoords: Array<PointerCoords>, metaState: Int) {
        samples += Sample(eventTime, Array(pointerCount) { PointerCoords(pointerCoords[it]) })
        this.metaState = metaState
    }

    fun offsetLocation(deltaX: Float, deltaY: Float) = samples.forEach { s -> s.points.forEach { it.x += deltaX; it.y += deltaY } }
    fun recycle() = Unit

    companion object {
        const val ACTION_MASK = 0xff
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val ACTION_CANCEL = 3
        const val ACTION_OUTSIDE = 4
        const val ACTION_POINTER_DOWN = 5
        const val ACTION_POINTER_UP = 6
        const val ACTION_POINTER_INDEX_MASK = 0xff00
        const val ACTION_POINTER_INDEX_SHIFT = 8
        const val TOOL_TYPE_UNKNOWN = 0
        const val TOOL_TYPE_FINGER = 1

        fun obtain(
            downTime: Long, eventTime: Long, action: Int, pointerCount: Int, pointerProperties: Array<PointerProperties>,
            pointerCoords: Array<PointerCoords>, metaState: Int, buttonState: Int, xPrecision: Float, yPrecision: Float,
            deviceId: Int, edgeFlags: Int, source: Int, flags: Int,
        ): MotionEvent = MotionEvent(
            downTime, action, Array(pointerCount) { PointerProperties(pointerProperties[it]) }, metaState, buttonState,
            xPrecision, yPrecision, deviceId, edgeFlags, source, flags,
        ).also { it.addBatch(eventTime, pointerCoords, metaState) }

        fun obtain(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float, metaState: Int): MotionEvent = obtain(
            downTime, eventTime, action, 1, arrayOf(PointerProperties().also { it.toolType = TOOL_TYPE_FINGER }),
            arrayOf(PointerCoords().also { it.x = x; it.y = y; it.pressure = 1f; it.size = 1f }), metaState, 0, 1f, 1f, 0, 0, 0x1002, 0,
        )

        fun obtain(other: MotionEvent): MotionEvent {
            val copy = MotionEvent(
                other.downTime, other.action, Array(other.pointerCount) { PointerProperties(other.properties[it]) }, other.metaState,
                other.buttonState, other.xPrecision, other.yPrecision, other.deviceId, other.edgeFlags, other.source, other.flags,
            )
            other.samples.forEach { copy.addBatch(it.time, it.points, other.metaState) }
            return copy
        }
    }
}
