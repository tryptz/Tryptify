package tf.tryptify.desktop.shell

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tf.monochrome.android.domain.model.PlayerGlassPreset
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.monochrome.android.domain.model.Spectrogram3DSettings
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

    /**
     * The glass of the bars and panes (the phone's "UI panels" material), as
     * the phone stores it: the same JSON under the same key, read back
     * through the same clamp (`PreferencesManager.miniPlayerGlass`).
     */
    var panelsGlass: PlayerGlassSettings
        get() = glassOf(PANELS_GLASS)
        set(value) = put(PANELS_GLASS, json.encodeToString(value.clamped()))

    /** The player's own glass (the phone's "Player glass"). */
    var playerGlass: PlayerGlassSettings
        get() = glassOf(PLAYER_GLASS)
        set(value) = put(PLAYER_GLASS, json.encodeToString(value.clamped()))

    /** "Remove liquid glass": every pane a plain Material surface. */
    var removeGlass: Boolean
        get() = props.getProperty(REMOVE_GLASS) == "true"
        set(value) = put(REMOVE_GLASS, value.toString())

    /** The glass themes the listener saved, by name; the phone's `player_glass_custom_presets_json`. */
    var glassPresets: List<PlayerGlassPreset>
        get() = props.getProperty(GLASS_PRESETS)
            ?.let { runCatching { json.decodeFromString<List<PlayerGlassPreset>>(it) }.getOrNull() }
            ?.map { it.copy(settings = it.settings.clamped()) }
            .orEmpty()
        set(value) = put(GLASS_PRESETS, json.encodeToString(value))

    /** The 3D spectrogram's look, as the phone stores it (`spectrogram_3d_json`). */
    var spectrogram3d: Spectrogram3DSettings
        get() = props.getProperty(SPECTROGRAM_3D)
            ?.let { saved -> runCatching { Spectrogram3DSettings.fromSaved(saved, json.decodeFromString<Spectrogram3DSettings>(saved)) }.getOrNull() }
            ?.clamped()
            ?: Spectrogram3DSettings.DEFAULT
        set(value) = put(SPECTROGRAM_3D, json.encodeToString(value.clamped()))

    /**
     * The lyrics' look, as the phone stores it (`lyrics_fx_json`). Nothing
     * saved is the phone's own first look, which is not the class's defaults
     * (`PreferencesManager.lyricsFx`).
     */
    var lyricsFx: LyricsFxSettings
        get() = props.getProperty(LYRICS_FX)
            ?.let { runCatching { json.decodeFromString<LyricsFxSettings>(it) }.getOrNull() }
            ?.clamped()
            ?: FIRST_LYRICS_FX
        set(value) = put(LYRICS_FX, json.encodeToString(value.clamped()))

    /** The files in the queue when the app was last closed, and which was loaded. */
    var openFiles: List<String>
        get() = props.getProperty(OPEN_FILES)
            ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
            .orEmpty()
        set(value) = put(OPEN_FILES, json.encodeToString(value))

    /** What moves behind the song on its page: the 3D spectrogram's water, or MilkDrop. */
    var stageView: StageView
        get() = StageView.entries.firstOrNull { it.key == props.getProperty(STAGE_VIEW) } ?: StageView.Water
        set(value) = put(STAGE_VIEW, value.key)

    /** The folder the file dialog was last in. */
    var openFolder: String?
        get() = props.getProperty(OPEN_FOLDER)
        set(value) {
            if (value != null) put(OPEN_FOLDER, value)
        }

    var openFileIndex: Int
        get() = props.getProperty(OPEN_FILE_INDEX)?.toIntOrNull() ?: 0
        set(value) = put(OPEN_FILE_INDEX, value.toString())

    private fun glassOf(key: String): PlayerGlassSettings =
        props.getProperty(key)
            ?.let { runCatching { json.decodeFromString<PlayerGlassSettings>(it) }.getOrNull() }
            ?.clamped()
            ?: PlayerGlassSettings.INITIAL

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

        // The phone's own key names, so these move into its DataStore as they are.
        private const val PANELS_GLASS = "mini_player_glass_json"
        private const val PLAYER_GLASS = "player_glass_json"
        private const val REMOVE_GLASS = "disable_liquid_glass"
        private const val GLASS_PRESETS = "player_glass_custom_presets_json"
        private const val SPECTROGRAM_3D = "spectrogram_3d_json"
        private const val LYRICS_FX = "lyrics_fx_json"

        /** A new install's lyrics, as the phone makes them. */
        val FIRST_LYRICS_FX: LyricsFxSettings =
            LyricsFxSettings(rotationDegrees = 12f, waveSpeed = 1f, shadowDepth = 0.7f, bassReact = 0.8f).clamped()
        private const val OPEN_FILES = "open_files_json"
        private const val OPEN_FILE_INDEX = "open_file_index"
        private const val OPEN_FOLDER = "open_folder"
        private const val STAGE_VIEW = "stage_view"

        private val json = Json { ignoreUnknownKeys = true }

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

/** What moves behind the song on its page. */
enum class StageView(val key: String) {
    /** The cover's 3D spectrogram. */
    Water("water"),

    /** MilkDrop: projectM's presets. */
    MilkDrop("milkdrop"),
}
