package tf.tryptify.desktop.shell

import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The keyboard's map, and the rules that keep it out of a text field's way. */
class ShortcutsTest {

    private fun resolve(chord: Chord, typing: Boolean = false, keyboardFocus: Boolean = false) =
        Shortcuts.resolve(chord, typing, keyboardFocus)

    @Test
    fun `no chord means two things`() {
        val chords = Shortcuts.table.map { it.first }
        assertEquals(chords.size, chords.toSet().size)
    }

    @Test
    fun `every command can be reached from the keyboard`() {
        for (command in Command.entries) {
            assertTrue("$command has no key", Shortcuts.chordsFor(command).isNotEmpty())
        }
    }

    @Test
    fun `the keys people already know`() {
        assertEquals(Command.PlayPause, resolve(Chord(Key.Spacebar)))
        assertEquals(Command.Next, resolve(Chord(Key.DirectionRight, ctrl = true)))
        assertEquals(Command.Previous, resolve(Chord(Key.DirectionLeft, ctrl = true)))
        assertEquals(Command.SeekForward, resolve(Chord(Key.DirectionRight, shift = true)))
        assertEquals(Command.SeekBack, resolve(Chord(Key.DirectionLeft, shift = true)))
        assertEquals(Command.VolumeUp, resolve(Chord(Key.DirectionUp, ctrl = true)))
        assertEquals(Command.VolumeDown, resolve(Chord(Key.DirectionDown, ctrl = true)))
        assertEquals(Command.Mute, resolve(Chord(Key.M, ctrl = true)))
        assertEquals(Command.Search, resolve(Chord(Key.F, ctrl = true)))
        assertEquals(Command.Search, resolve(Chord(Key.K, ctrl = true)))
        assertEquals(Command.Search, resolve(Chord(Key.Slash)))
        assertEquals(Command.Back, resolve(Chord(Key.DirectionLeft, alt = true)))
        assertEquals(Command.Forward, resolve(Chord(Key.DirectionRight, alt = true)))
        assertEquals(Command.FullScreen, resolve(Chord(Key.F11)))
        assertEquals(Command.FullScreen, resolve(Chord(Key.Enter, alt = true)))
        assertEquals(Command.Escape, resolve(Chord(Key.Escape)))
        assertEquals(Command.ShowShortcuts, resolve(Chord(Key.F1)))
    }

    @Test
    fun `Ctrl and a number is a section, in the navigation's order`() {
        val keys = listOf(Key.One, Key.Two, Key.Three, Key.Four)
        val commands = listOf(Command.GoHome, Command.GoDiscover, Command.GoRadio, Command.GoLibrary)
        for (i in keys.indices) assertEquals(commands[i], resolve(Chord(keys[i], ctrl = true)))
        assertEquals(Section.numbered.size, keys.size)
    }

    @Test
    fun `the keys that move the focus and press what has it are left alone`() {
        for (key in listOf(Key.Tab, Key.Enter, Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown)) {
            assertNull("$key is taken", resolve(Chord(key)))
        }
        assertNull(resolve(Chord(Key.Tab, shift = true)))
    }

    @Test
    fun `typing is typing`() {
        // What a text field needs for itself.
        assertNull("Space types a space", resolve(Chord(Key.Spacebar), typing = true))
        assertNull("the slash types a slash", resolve(Chord(Key.Slash), typing = true))
        assertNull("Shift+Left selects", resolve(Chord(Key.DirectionLeft, shift = true), typing = true))
        assertNull("Shift+Right selects", resolve(Chord(Key.DirectionRight, shift = true), typing = true))
        assertNull("Ctrl+Left jumps a word", resolve(Chord(Key.DirectionLeft, ctrl = true), typing = true))
        assertNull("Ctrl+Right jumps a word", resolve(Chord(Key.DirectionRight, ctrl = true), typing = true))
        assertNull(resolve(Chord(Key.DirectionUp, ctrl = true), typing = true))
        assertNull(resolve(Chord(Key.DirectionDown, ctrl = true), typing = true))
        // What still works there, because no text field uses it.
        assertEquals(Command.Escape, resolve(Chord(Key.Escape), typing = true))
        assertEquals(Command.Mute, resolve(Chord(Key.M, ctrl = true), typing = true))
        assertEquals(Command.Search, resolve(Chord(Key.F, ctrl = true), typing = true))
        assertEquals(Command.GoLibrary, resolve(Chord(Key.Four, ctrl = true), typing = true))
        assertEquals(Command.Back, resolve(Chord(Key.DirectionLeft, alt = true), typing = true))
        assertEquals(Command.FullScreen, resolve(Chord(Key.F11), typing = true))
    }

    @Test
    fun `no command that works while typing sits on a key a text field uses`() {
        // Ctrl+A, C, V, X, Z, Y and the caret keys belong to the field.
        val fieldsOwn = setOf(Key.A, Key.C, Key.V, Key.X, Key.Z, Key.Y, Key.Backspace, Key.Delete, Key.MoveHome, Key.MoveEnd)
        for ((chord, command) in Shortcuts.table) {
            assertFalse("$command is on ${chord.label()}", chord.key in fieldsOwn)
            if (command.whileTyping && !chord.ctrl && !chord.alt) {
                val plainKeyThatTypesNothing = chord.key in setOf(Key.Escape, Key.F1, Key.F11) || chord.key == Key.Slash
                assertTrue("${chord.label()} would be typed", plainKeyThatTypesNothing)
            }
        }
    }

    @Test
    fun `Space presses what the keyboard has the focus on, and plays otherwise`() {
        assertEquals(Command.PlayPause, resolve(Chord(Key.Spacebar), keyboardFocus = false))
        assertNull(resolve(Chord(Key.Spacebar), keyboardFocus = true))
        // Only Space: the rest are the same either way.
        assertEquals(Command.Next, resolve(Chord(Key.DirectionRight, ctrl = true), keyboardFocus = true))
        assertEquals(Command.Escape, resolve(Chord(Key.Escape), keyboardFocus = true))
    }

    @Test
    fun `which keys mean the keyboard is steering`() {
        assertTrue(Shortcuts.movesFocus(Chord(Key.Tab)))
        assertTrue(Shortcuts.movesFocus(Chord(Key.Tab, shift = true)))
        assertTrue(Shortcuts.movesFocus(Chord(Key.DirectionDown)))
        assertFalse("Shift+Left seeks", Shortcuts.movesFocus(Chord(Key.DirectionLeft, shift = true)))
        assertFalse("Ctrl+Right is the next song", Shortcuts.movesFocus(Chord(Key.DirectionRight, ctrl = true)))
        assertFalse("Alt+Tab is Windows'", Shortcuts.movesFocus(Chord(Key.Tab, alt = true)))
        assertFalse(Shortcuts.movesFocus(Chord(Key.Spacebar)))
        assertFalse(Shortcuts.movesFocus(Chord(Key.A)))
    }

    @Test
    fun `a chord reads as Windows writes it`() {
        assertEquals("Space", Chord(Key.Spacebar).label())
        assertEquals("Ctrl+→", Chord(Key.DirectionRight, ctrl = true).label())
        assertEquals("Shift+←", Chord(Key.DirectionLeft, shift = true).label())
        assertEquals("Alt+Enter", Chord(Key.Enter, alt = true).label())
        assertEquals("Ctrl+,", Chord(Key.Comma, ctrl = true).label())
        assertEquals("Ctrl+Alt+Shift+F", Chord(Key.F, ctrl = true, shift = true, alt = true).label())
        // Every chord in the table has a short, plain name.
        for ((chord, _) in Shortcuts.table) {
            val label = chord.label()
            assertFalse("$label is not a name", "Key" in label || "Unknown" in label || label.length > 12)
        }
    }
}
