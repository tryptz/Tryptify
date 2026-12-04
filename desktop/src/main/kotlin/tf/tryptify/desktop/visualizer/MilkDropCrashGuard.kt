package tf.tryptify.desktop.visualizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import tf.tryptify.desktop.shell.DesktopSettings
import java.io.File

/** The presets this PC has flagged as crashing it, by their place under the presets' folder (`Category/name.milk`). */
interface FlaggedPresets {
    fun all(): Set<String>
    fun add(relative: String)
}

/** [FlaggedPresets] in the settings file, under the phone's name for them, with a count the settings page shows. */
class FlaggedPresetStore(private val settings: DesktopSettings) : FlaggedPresets {
    var count: Int by mutableIntStateOf(settings.crashedPresets.size)
        private set

    override fun all(): Set<String> = settings.crashedPresets

    override fun add(relative: String) {
        val now = settings.crashedPresets + relative
        settings.crashedPresets = now
        count = now.size
    }

    /** Another chance for all of them: after a new graphics driver, say. Taken up when MilkDrop next starts. */
    fun forgive() {
        settings.crashedPresets = emptySet()
        count = 0
    }
}

/**
 * Notices a preset that took the app down with it, so it is not loaded
 * again: the phone's `PresetCrashGuard`, for a PC.
 *
 * A preset whose shaders crash a graphics driver ends the whole process;
 * there is nothing to catch. So the bridge writes the preset it is about to
 * load to [note] before every load and deletes the file when it is released
 * cleanly. A note found at the next start means the last process ended with
 * that preset on screen.
 *
 * Ended is not crashed, and Windows keeps no record of why a process ended
 * as Android does. What tells them apart here is how long the preset had
 * been drawn: the engine says when one has been on screen for
 * [SETTLE_NANOS] ([settled]), and only a preset that never got that far is
 * flagged. A crash in a preset's shaders comes with its first frames; a PC
 * switched off, or the app ended from Task Manager, mostly finds a preset
 * that had been drawing for a while. Mostly: the settings page can forgive
 * what was flagged.
 */
internal class MilkDropCrashGuard(
    private val note: File,
    private val thisProcess: Long = ProcessHandle.current().pid(),
    private val running: (Long) -> Boolean = { id -> ProcessHandle.of(id).map { it.isAlive }.orElse(false) },
) {
    private val settledNote = File(note.parentFile, note.name + ".settled")

    /**
     * The preset the last process died on while it was still new, as the path
     * the bridge wrote. Both notes are used up, so one death is judged once.
     */
    fun takeCrashedPreset(): String? {
        if (!note.exists()) {
            settledNote.delete()
            return null
        }
        val lines = runCatching { note.readLines() }.getOrNull()
        val owner = lines?.getOrNull(0)?.trim()?.toLongOrNull()
        val path = lines?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        // A second Tryptify that is running wrote it, and is showing that preset now.
        if (owner != null && owner != thisProcess && running(owner)) return null
        val settled = runCatching { settledNote.readText().trim() }.getOrNull()
        note.delete()
        settledNote.delete()
        // This process's own note: nothing died.
        if (owner == null || path == null || owner == thisProcess) return null
        return path.takeIf { it != settled }
    }

    /** [path], as the bridge's note names it, has been drawn long enough to be past its own first frames. */
    fun settled(path: String) {
        runCatching { settledNote.writeText(path) }
    }

    /** A clean stop: the bridge removed its note, and this one goes with it. */
    fun stopped() {
        settledNote.delete()
    }

    companion object {
        const val SETTLE_NANOS = 3_000_000_000L

        /**
         * A flagged preset as projectM may spell its path, for the bridge to
         * match against its list: with the system's separators, with
         * forward ones, and with the folder's own followed by forward ones.
         */
        fun spellings(presetDir: File, relative: String): List<String> {
            val native = File(presetDir, relative).absolutePath
            val forward = relative.replace('\\', '/')
            return listOf(
                native,
                native.replace('\\', '/'),
                presetDir.absolutePath + "/" + forward,
                presetDir.absolutePath + File.separator + forward,
            ).distinct()
        }
    }
}
