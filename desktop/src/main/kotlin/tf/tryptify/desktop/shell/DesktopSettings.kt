package tf.tryptify.desktop.shell

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * The few things the Windows shell remembers itself, in one small file in
 * the user's own folder. A stopgap with a narrow job: the app's real
 * settings are a DataStore (`PreferencesManager`), which has a desktop
 * build, and when that is ported these move into it under the phone's key
 * names (docs/windows-port.md). Nothing here is a secret.
 */
class DesktopSettings(private val file: File?) {

    private val props = Properties()

    init {
        val source = file
        if (source != null && source.isFile) {
            runCatching { source.inputStream().use(props::load) }
        }
    }

    var theme: String
        get() = props.getProperty(THEME) ?: DEFAULT_THEME
        set(value) = put(THEME, value)

    var volume: Float
        get() = props.getProperty(VOLUME)?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f
        set(value) = put(VOLUME, value.coerceIn(0f, 1f).toString())

    var windowPlacement: SavedPlacement?
        get() = WindowPlacementRules.decode(props.getProperty(WINDOW))
        set(value) {
            if (value == null) props.remove(WINDOW) else props.setProperty(WINDOW, WindowPlacementRules.encode(value))
            save()
        }

    private fun put(key: String, value: String) {
        if (props.getProperty(key) == value) return
        props.setProperty(key, value)
        save()
    }

    /** Written beside the file and moved over it: a crash mid-write leaves the old one. */
    private fun save() {
        val target = file ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.outputStream().use { props.store(it, "Tryptify for Windows") }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val THEME = "theme"
        private const val VOLUME = "volume"
        private const val WINDOW = "window"

        /** `%APPDATA%\Tryptify`, or the same idea elsewhere. */
        fun appDataDir(): File {
            System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let { return File(it, "Tryptify") }
            System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }?.let { return File(it, "tryptify") }
            return File(File(System.getProperty("user.home"), ".config"), "tryptify")
        }

        fun default(): DesktopSettings = DesktopSettings(File(appDataDir(), "desktop.properties"))

        /** Remembers nothing past the process: for tests and the self-test. */
        fun inMemory(): DesktopSettings = DesktopSettings(null)
    }
}
