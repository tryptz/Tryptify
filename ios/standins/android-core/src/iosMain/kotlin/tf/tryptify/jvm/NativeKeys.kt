package tf.tryptify.jvm

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.uikit.uikitEventOrNull
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

// On Android a Compose key event's nativeKeyEvent is an android.view.KeyEvent;
// on iOS it is Compose's own, typed Any. These are the three things the phone's
// code asks of it, in Android's terms. A real KeyEvent has them as members,
// which come first. In this package because port.py imports it everywhere.

val Any.keyCode: Int get() = AndroidKeys.of(ComposeKeyEvent(this).key)

/** iOS tells a key's press once, however long it is held. */
val Any.repeatCount: Int get() = 0

/** When the key moved, on the clock touches are stamped with. */
val Any.eventTime: Long
    get() = ComposeKeyEvent(this).uikitEventOrNull?.let { (it.timestamp * 1000).toLong() } ?: SystemClock.uptimeMillis()

/** The keys of a keyboard: iOS's numbers (USB's), as Android's. */
internal object AndroidKeys {
    fun of(key: Key): Int = ofUsage(key.keyCode)

    fun ofUsage(usage: Long): Int = when (usage) {
        in 0x04L..0x1DL -> KeyEvent.KEYCODE_A + (usage - 0x04).toInt()
        in 0x1EL..0x26L -> KeyEvent.KEYCODE_0 + 1 + (usage - 0x1E).toInt()
        0x27L -> KeyEvent.KEYCODE_0
        in 0x3AL..0x45L -> KeyEvent.KEYCODE_F1 + (usage - 0x3A).toInt()
        in 0x59L..0x61L -> KeyEvent.KEYCODE_NUMPAD_0 + 1 + (usage - 0x59).toInt()
        0x62L -> KeyEvent.KEYCODE_NUMPAD_0
        else -> others[usage] ?: KeyEvent.KEYCODE_UNKNOWN
    }

    private val others = mapOf(
        0x28L to KeyEvent.KEYCODE_ENTER, 0x29L to KeyEvent.KEYCODE_ESCAPE, 0x2AL to KeyEvent.KEYCODE_DEL, 0x2BL to KeyEvent.KEYCODE_TAB,
        0x2CL to KeyEvent.KEYCODE_SPACE, 0x2DL to KeyEvent.KEYCODE_MINUS, 0x2EL to KeyEvent.KEYCODE_EQUALS,
        0x2FL to KeyEvent.KEYCODE_LEFT_BRACKET, 0x30L to KeyEvent.KEYCODE_RIGHT_BRACKET, 0x31L to KeyEvent.KEYCODE_BACKSLASH,
        0x33L to KeyEvent.KEYCODE_SEMICOLON, 0x34L to KeyEvent.KEYCODE_APOSTROPHE, 0x35L to KeyEvent.KEYCODE_GRAVE,
        0x36L to KeyEvent.KEYCODE_COMMA, 0x37L to KeyEvent.KEYCODE_PERIOD, 0x38L to KeyEvent.KEYCODE_SLASH, 0x39L to KeyEvent.KEYCODE_CAPS_LOCK,
        0x49L to KeyEvent.KEYCODE_INSERT, 0x4AL to KeyEvent.KEYCODE_MOVE_HOME, 0x4BL to KeyEvent.KEYCODE_PAGE_UP,
        0x4CL to KeyEvent.KEYCODE_FORWARD_DEL, 0x4DL to KeyEvent.KEYCODE_MOVE_END, 0x4EL to KeyEvent.KEYCODE_PAGE_DOWN,
        0x4FL to KeyEvent.KEYCODE_DPAD_RIGHT, 0x50L to KeyEvent.KEYCODE_DPAD_LEFT, 0x51L to KeyEvent.KEYCODE_DPAD_DOWN,
        0x52L to KeyEvent.KEYCODE_DPAD_UP, 0x53L to KeyEvent.KEYCODE_NUM_LOCK, 0x54L to KeyEvent.KEYCODE_NUMPAD_DIVIDE,
        0x55L to KeyEvent.KEYCODE_NUMPAD_MULTIPLY, 0x56L to KeyEvent.KEYCODE_NUMPAD_SUBTRACT, 0x57L to KeyEvent.KEYCODE_NUMPAD_ADD,
        0x58L to KeyEvent.KEYCODE_NUMPAD_ENTER, 0x63L to KeyEvent.KEYCODE_NUMPAD_DOT, 0x67L to KeyEvent.KEYCODE_NUMPAD_EQUALS,
        0x7FL to KeyEvent.KEYCODE_VOLUME_MUTE, 0x80L to KeyEvent.KEYCODE_VOLUME_UP, 0x81L to KeyEvent.KEYCODE_VOLUME_DOWN,
        0xE0L to KeyEvent.KEYCODE_CTRL_LEFT, 0xE1L to KeyEvent.KEYCODE_SHIFT_LEFT, 0xE2L to KeyEvent.KEYCODE_ALT_LEFT,
        0xE3L to KeyEvent.KEYCODE_META_LEFT, 0xE4L to KeyEvent.KEYCODE_CTRL_RIGHT, 0xE5L to KeyEvent.KEYCODE_SHIFT_RIGHT,
        0xE6L to KeyEvent.KEYCODE_ALT_RIGHT, 0xE7L to KeyEvent.KEYCODE_META_RIGHT,
    )
}
