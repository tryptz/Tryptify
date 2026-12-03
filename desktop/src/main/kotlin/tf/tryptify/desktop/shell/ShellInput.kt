package tf.tryptify.desktop.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor

/**
 * The keyboard and the mouse, for the whole window.
 *
 * Three things a phone app never had to know, and a Compose window does not
 * work out for itself (each checked against Compose 1.8.2 and 1.9.3, `ShellInputTest`):
 *
 * - **A text field has the keyboard** ([typing]). A key pressed in a text
 *   field is still offered to the rest of the window, so without this Space
 *   would pause the song with every word typed into the search bar. Known
 *   from the window's text-input sessions, so it is true of every text field
 *   there is, including the ones a ported screen brings.
 * - **The focus is being moved with the keyboard** ([keyboardFocus]). Compose
 *   on the desktop is always in "keyboard mode": a button clicked with the
 *   mouse keeps the focus and Space or Enter presses it again. Here Tab and
 *   the arrows turn this on and any press of a mouse or finger turns it off.
 *   While it is off the focus is not drawn and Space is play and pause;
 *   while it is on there is a ring round what has the focus and Space
 *   presses it, as on any Windows program.
 * - **A held key repeats.** Volume and seeking should; play and pause must
 *   not, or holding Space toggles twenty times a second.
 */
@Stable
class ShellInput(private val onCommand: (Command) -> Boolean) {

    var typing: Boolean by mutableStateOf(false)
        private set

    var keyboardFocus: Boolean by mutableStateOf(false)
        private set

    private var sessions = 0
    private var lastHeard: Any? = null
    private val held = HashSet<Long>()
    private val taken = HashSet<Long>()

    @OptIn(ExperimentalComposeUiApi::class)
    internal val textInput = PlatformTextInputInterceptor { request, next ->
        sessions++
        typing = true
        try {
            next.startInputMethod(request)
        } finally {
            sessions--
            typing = sessions > 0
        }
    }

    /**
     * The window's key events, before anything in it sees them. True: taken.
     *
     * Two places call this, the window and [ShellInputHost]'s root, and a
     * key the window's call leaves alone goes on to the root's. The second
     * hearing of the same event is not a second key press.
     */
    fun onPreviewKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        if (native === lastHeard) return false
        lastHeard = native
        val chord = Chord(event.key, ctrl = event.isCtrlPressed, shift = event.isShiftPressed, alt = event.isAltPressed)
        val code = event.key.keyCode
        when (event.type) {
            KeyEventType.KeyDown -> {
                val repeat = !held.add(code)
                // Tab leaves a text field; an arrow in one moves the caret.
                if (Shortcuts.movesFocus(chord) && (!typing || chord.key == Key.Tab)) {
                    keyboardFocus = true
                }
                val command = Shortcuts.resolve(chord, typing, keyboardFocus) ?: return false
                if (repeat && !command.repeats) return code in taken
                return onCommand(command).also { if (it) taken += code }
            }
            KeyEventType.KeyUp -> {
                held -= code
                // The release of a key whose press was taken is ours too, or
                // the control under the focus would see half a key press.
                return taken.remove(code)
            }
            else -> return false
        }
    }

    /** The window lost the keyboard: a key released elsewhere must not count as held for ever. */
    fun releaseAll() {
        held.clear()
        taken.clear()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    internal fun onPointerPressed(event: PointerEvent) {
        keyboardFocus = false
        // The two thumb buttons of a mouse, as in a browser.
        if (event.changes.any { it.type == PointerType.Mouse }) {
            when (event.button) {
                PointerButton.Back -> onCommand(Command.Back)
                PointerButton.Forward -> onCommand(Command.Forward)
                else -> Unit
            }
        }
    }

    private val Command.repeats: Boolean
        get() = this == Command.VolumeUp || this == Command.VolumeDown ||
            this == Command.SeekForward || this == Command.SeekBack
}

/** Null outside the shell (a preview, a test of one control): then nothing draws a focus ring. */
val LocalShellInput = staticCompositionLocalOf<ShellInput?> { null }

/**
 * Wraps the window's content so [input] hears its keys, its presses and
 * its text fields. The window passes [ShellInput.onPreviewKeyEvent] to
 * `Window(onPreviewKeyEvent = ...)` as well: that one also hears keys when
 * nothing in the window has the focus.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ShellInputHost(input: ShellInput, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    InterceptPlatformTextInput(input.textInput) {
        CompositionLocalProvider(
            LocalShellInput provides input,
            // Material draws the focus as a tint over the control. After a
            // mouse click that tint would sit on the button last clicked
            // until something else is, which reads as "stuck". Drawn only
            // while the keyboard is steering; the ring says the rest.
            LocalRippleConfiguration provides RippleConfiguration(
                rippleAlpha = RippleAlpha(
                    draggedAlpha = 0.16f,
                    focusedAlpha = if (input.keyboardFocus) 0.10f else 0f,
                    hoveredAlpha = 0.08f,
                    pressedAlpha = 0.10f,
                ),
            ),
        ) {
            Box(
                modifier
                    .onPreviewKeyEvent(input::onPreviewKeyEvent)
                    .pointerInput(input) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press) input.onPointerPressed(event)
                            }
                        }
                    },
            ) { content() }
        }
    }
}
