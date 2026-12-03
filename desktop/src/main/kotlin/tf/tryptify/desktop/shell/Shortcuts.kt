package tf.tryptify.desktop.shell

import androidx.compose.ui.input.key.Key

/** Everything the keyboard can ask of the shell. */
enum class Command(
    /** The row of the string table that says what it does. */
    val labelKey: String,
    /**
     * Whether it still works while a text field has the keyboard. Only for
     * chords no text field uses: Shift+Left selects there, Ctrl+Left jumps a
     * word, and Space is a space.
     */
    val whileTyping: Boolean,
) {
    PlayPause("desktop_shortcut_play_pause", whileTyping = false),
    Next("desktop_shortcut_next", whileTyping = false),
    Previous("desktop_shortcut_previous", whileTyping = false),
    SeekForward("desktop_shortcut_seek_forward", whileTyping = false),
    SeekBack("desktop_shortcut_seek_back", whileTyping = false),
    VolumeUp("desktop_shortcut_volume_up", whileTyping = false),
    VolumeDown("desktop_shortcut_volume_down", whileTyping = false),
    Mute("desktop_shortcut_mute", whileTyping = true),
    Search("tab_search", whileTyping = true),
    GoHome("tab_home", whileTyping = true),
    GoDiscover("tab_discover", whileTyping = true),
    GoRadio("tab_radio", whileTyping = true),
    GoLibrary("tab_library", whileTyping = true),
    GoSettings("settings", whileTyping = true),
    Back("action_back", whileTyping = true),
    Forward("desktop_forward", whileTyping = true),
    FullScreen("action_fullscreen", whileTyping = true),
    Escape("desktop_shortcut_escape", whileTyping = true),
    ShowShortcuts("desktop_shortcuts", whileTyping = true),
    OpenFiles("desktop_open_files", whileTyping = true),
    NowPlaying("now_playing", whileTyping = true),
}

/** A key with the modifiers held. */
data class Chord(
    val key: Key,
    val ctrl: Boolean = false,
    val shift: Boolean = false,
    val alt: Boolean = false,
) {
    /** As the list of shortcuts prints it: Ctrl+Shift+F. */
    fun label(): String = buildString {
        if (ctrl) append("Ctrl+")
        if (alt) append("Alt+")
        if (shift) append("Shift+")
        append(keyName(key))
    }

    private companion object {
        fun keyName(key: Key): String = when (key) {
            Key.Spacebar -> "Space"
            Key.DirectionLeft -> "←"
            Key.DirectionRight -> "→"
            Key.DirectionUp -> "↑"
            Key.DirectionDown -> "↓"
            Key.Escape -> "Esc"
            Key.Enter -> "Enter"
            Key.Comma -> ","
            Key.Slash -> "/"
            Key.One -> "1"
            Key.Two -> "2"
            Key.Three -> "3"
            Key.Four -> "4"
            Key.F1 -> "F1"
            Key.F11 -> "F11"
            Key.F -> "F"
            Key.K -> "K"
            Key.M -> "M"
            Key.O -> "O"
            Key.P -> "P"
            else -> key.toString().removePrefix("Key: ")
        }
    }
}

/**
 * The keyboard's map. One table: the shell acts on it, Settings lists it,
 * the buttons' tooltips quote it, and `ShortcutsTest` holds it to the rules
 * a text field and a focused button need.
 *
 * The chords are the ones desktop players already taught people: Space,
 * Ctrl+arrows for the next song and the volume, Shift+arrows to seek. Plain
 * arrows, Tab and Enter are left alone: they move the focus and press what
 * has it, as everywhere on Windows.
 *
 * No media keys here. AWT gives a Compose window no dependable key event for
 * them; they come with Windows' media controls when the player does
 * (docs/windows-port.md).
 */
object Shortcuts {

    val table: List<Pair<Chord, Command>> = listOf(
        Chord(Key.Spacebar) to Command.PlayPause,
        Chord(Key.DirectionRight, ctrl = true) to Command.Next,
        Chord(Key.DirectionLeft, ctrl = true) to Command.Previous,
        Chord(Key.DirectionRight, shift = true) to Command.SeekForward,
        Chord(Key.DirectionLeft, shift = true) to Command.SeekBack,
        Chord(Key.DirectionUp, ctrl = true) to Command.VolumeUp,
        Chord(Key.DirectionDown, ctrl = true) to Command.VolumeDown,
        Chord(Key.M, ctrl = true) to Command.Mute,
        Chord(Key.F, ctrl = true) to Command.Search,
        Chord(Key.K, ctrl = true) to Command.Search,
        Chord(Key.Slash) to Command.Search,
        Chord(Key.One, ctrl = true) to Command.GoHome,
        Chord(Key.Two, ctrl = true) to Command.GoDiscover,
        Chord(Key.Three, ctrl = true) to Command.GoRadio,
        Chord(Key.Four, ctrl = true) to Command.GoLibrary,
        Chord(Key.Comma, ctrl = true) to Command.GoSettings,
        Chord(Key.DirectionLeft, alt = true) to Command.Back,
        Chord(Key.DirectionRight, alt = true) to Command.Forward,
        Chord(Key.F11) to Command.FullScreen,
        Chord(Key.Enter, alt = true) to Command.FullScreen,
        Chord(Key.Escape) to Command.Escape,
        Chord(Key.F1) to Command.ShowShortcuts,
        Chord(Key.O, ctrl = true) to Command.OpenFiles,
        Chord(Key.P, ctrl = true) to Command.NowPlaying,
    )

    /** The chords of a command, the first being the one to show. */
    fun chordsFor(command: Command): List<Chord> = table.filter { it.second == command }.map { it.first }

    /** True for a chord that types a character into a text field. */
    private fun types(chord: Chord): Boolean = !chord.ctrl && !chord.alt &&
        (chord.key == Key.Spacebar || chord.key == Key.Slash)

    /**
     * What [chord] asks for, or null when it is not the shell's to take.
     *
     * [typing]: a text field has the keyboard. [keyboardFocus]: the listener
     * is moving the focus with the keyboard and can see where it is; then
     * Space presses the control that has it, as on any Windows program.
     * After a mouse click the control clicked still holds the focus, unseen,
     * and Space is play and pause again, not a second click on it.
     */
    fun resolve(chord: Chord, typing: Boolean, keyboardFocus: Boolean): Command? {
        val command = table.firstOrNull { it.first == chord }?.second ?: return null
        if (typing && (!command.whileTyping || types(chord))) return null
        if (keyboardFocus && chord == Chord(Key.Spacebar)) return null
        return command
    }

    /** True for the keys that move the focus: pressing one means the keyboard is in use. */
    fun movesFocus(chord: Chord): Boolean = !chord.ctrl && !chord.alt && when (chord.key) {
        Key.Tab -> true
        Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight -> !chord.shift
        else -> false
    }
}
