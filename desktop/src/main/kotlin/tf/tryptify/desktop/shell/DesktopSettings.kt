package tf.tryptify.desktop.shell

import tf.monochrome.android.domain.model.LyricsFxPreset
import tf.monochrome.android.visualizer.PresetRotationMode
import tf.tryptify.desktop.visualizer.MilkDropSettings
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

    /**
     * The window's font: [FONT_ORBITRON] (a new install's, the owner's),
     * [FONT_INTER] (the phone's own) or a downloaded Google family as
     * `google:<id>`. A family that is no longer here reads as Orbitron
     * (`ShellState.typography`).
     */
    var font: String
        get() = props.getProperty(FONT)?.takeIf { it.isNotBlank() } ?: FONT_ORBITRON
        set(value) = put(FONT, value)

    /**
     * Where downloaded Google Fonts are kept: a `fonts` folder beside this
     * file. Null when nothing is kept past the process ([inMemory]).
     */
    val fontsDir: File? get() = file?.absoluteFile?.parentFile?.let { File(it, "fonts") }

    var volume: Float
        get() = props.getProperty(VOLUME)?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f
        set(value) = put(VOLUME, value.coerceIn(0f, 1f).toString())

    /**
     * The glass of the bars and panes (the phone's "UI panels" material), as
     * the phone stores it: the same JSON under the same key, read back
     * through the same clamp (`PreferencesManager.miniPlayerGlass`).
     */
    var panelsGlass: PlayerGlassSettings
        get() = glassOf(PANELS_GLASS, FIRST_PANELS_GLASS)
        set(value) = put(PANELS_GLASS, json.encodeToString(value.clamped()))

    /** The player's own glass (the phone's "Player glass"). */
    var playerGlass: PlayerGlassSettings
        get() = glassOf(PLAYER_GLASS, FIRST_PLAYER_GLASS)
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

    /** The lyric looks the listener saved, as the phone stores them (`lyrics_fx_custom_presets_json`). */
    var lyricsPresets: List<LyricsFxPreset>
        get() = props.getProperty(LYRICS_PRESETS)
            ?.let { runCatching { json.decodeFromString<List<LyricsFxPreset>>(it) }.getOrNull() }
            ?.map { it.copy(settings = it.settings.clamped()) }
            .orEmpty()
        set(value) = put(LYRICS_PRESETS, json.encodeToString(value))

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

    /** MilkDrop's settings, each under the phone's own key (`visualizer_*`). */
    var milkdrop: MilkDropSettings
        get() {
            val first = MilkDropSettings()
            fun whole(key: String, otherwise: Int) = props.getProperty(key)?.toIntOrNull() ?: otherwise
            return MilkDropSettings(
                rotation = PresetRotationMode.fromKey(props.getProperty(MILKDROP_ROTATION)),
                rotationSeconds = whole(MILKDROP_SECONDS, first.rotationSeconds),
                sensitivity = whole(MILKDROP_SENSITIVITY, first.sensitivity),
                brightness = whole(MILKDROP_BRIGHTNESS, first.brightness),
                meshX = whole(MILKDROP_MESH_X, first.meshX),
                meshY = whole(MILKDROP_MESH_Y, first.meshY),
                targetFps = whole(MILKDROP_FPS, first.targetFps),
            ).clamped()
        }
        set(value) {
            val kept = value.clamped()
            props.setProperty(MILKDROP_ROTATION, kept.rotation.key)
            props.setProperty(MILKDROP_SECONDS, kept.rotationSeconds.toString())
            props.setProperty(MILKDROP_SENSITIVITY, kept.sensitivity.toString())
            props.setProperty(MILKDROP_BRIGHTNESS, kept.brightness.toString())
            props.setProperty(MILKDROP_MESH_X, kept.meshX.toString())
            props.setProperty(MILKDROP_MESH_Y, kept.meshY.toString())
            props.setProperty(MILKDROP_FPS, kept.targetFps.toString())
            save()
        }

    /** The presets MilkDrop crashed this PC on, by their place in the pack; the phone's name for the same list. */
    var crashedPresets: Set<String>
        get() = props.getProperty(MILKDROP_CRASHED)
            ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
            .orEmpty().toSet()
        set(value) = put(MILKDROP_CRASHED, json.encodeToString(value.sorted()))

    /** The preset MilkDrop opens on: the one last chosen, by its id in the catalogue (the phone's `visualizer_preset_id`). */
    var milkdropPresetId: String?
        get() = props.getProperty(MILKDROP_PRESET)?.takeIf { it.isNotBlank() }
        set(value) {
            if (value.isNullOrBlank()) {
                if (props.remove(MILKDROP_PRESET) != null) save()
            } else put(MILKDROP_PRESET, value)
        }

    /** That preset's name, kept beside its id so the settings can name it before the presets are read. */
    var milkdropPresetName: String?
        get() = props.getProperty(MILKDROP_PRESET_NAME)?.takeIf { it.isNotBlank() && milkdropPresetId != null }
        set(value) {
            if (value.isNullOrBlank()) {
                if (props.remove(MILKDROP_PRESET_NAME) != null) save()
            } else put(MILKDROP_PRESET_NAME, value)
        }

    /** The presets the listener keeps, by id (the phone's `visualizer_favorite_presets`). */
    var favoritePresets: Set<String>
        get() = props.getProperty(MILKDROP_FAVOURITES)
            ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
            .orEmpty().toSet()
        set(value) = put(MILKDROP_FAVOURITES, json.encodeToString(value.sorted()))

    /** The folder the file dialog was last in. */
    var openFolder: String?
        get() = props.getProperty(OPEN_FOLDER)
        set(value) {
            if (value != null) put(OPEN_FOLDER, value)
        }

    var openFileIndex: Int
        get() = props.getProperty(OPEN_FILE_INDEX)?.toIntOrNull() ?: 0
        set(value) = put(OPEN_FILE_INDEX, value.toString())

    private fun glassOf(key: String, first: PlayerGlassSettings): PlayerGlassSettings =
        props.getProperty(key)
            ?.let { runCatching { json.decodeFromString<PlayerGlassSettings>(it) }.getOrNull() }
            ?.clamped()
            ?: first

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
    @Synchronized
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
        private const val FONT = "font"
        const val FONT_ORBITRON = "orbitron"
        const val FONT_INTER = "inter"
        const val GOOGLE_FONT = "google:"
        private const val VOLUME = "volume"
        private const val WINDOW = "window"

        // The phone's own key names, so these move into its DataStore as they are.
        private const val PANELS_GLASS = "mini_player_glass_json"
        private const val PLAYER_GLASS = "player_glass_json"
        private const val REMOVE_GLASS = "disable_liquid_glass"
        private const val GLASS_PRESETS = "player_glass_custom_presets_json"
        private const val SPECTROGRAM_3D = "spectrogram_3d_json"
        private const val LYRICS_FX = "lyrics_fx_json"
        private const val LYRICS_PRESETS = "lyrics_fx_custom_presets_json"

        /**
         * A new install's glass: the owner's own two looks, chosen for this
         * build on 2026-12-04 (their codes are in `DesktopSettingsTest`, which
         * holds each to its code). The phone's own first glass
         * (`PlayerGlassSettings.INITIAL`, Float) is unchanged, and a look the
         * listener chose here is theirs, whatever these say. Both leave the
         * tint at 0, the theme's accent, so the glass takes the theme's
         * colour (cyan on Ocean).
         *
         * The panels ("w": the bars, the tabs, the sidebar and every pane):
         * clear and bright, a thin body (0.29), the rim and the reflection
         * up, strong dispersion, light from the upper left, almost no frost
         * and almost no shadow, a 38 dp backdrop blur with no darkening, and
         * no progress line on the mini player.
         */
        val FIRST_PANELS_GLASS: PlayerGlassSettings = PlayerGlassSettings(
            enabled = true,
            bodyOpacity = 0.28989476f, refraction = 0.3490171f, rimBrightness = 0.8375169f, dispersion = 0.8923969f,
            sampleRings = 3, roundness = 1.6123122f, depth = 0.94326925f, shadowDepth = 0.004700855f,
            reflection = 1.3836188f, gloss = 1f, surfaceMotion = 0f, tiltReactivity = 0f,
            lightAngleDeg = 260.21155f, edgeWidth = 0.7864583f, frost = 0.0053952993f,
            shadowSoftness = 0.69732904f, shadowTint = 0.018219985f, tintColor = 0, previewBg = 0,
            progressGlass = true, hazeBlurDp = 38.144333f, hazeTint = 0f, miniProgressBar = false,
        ).clamped()

        /**
         * The player ("wp": the panel with the song, and the player's own
         * buttons): a thin body (0.27) with little bending and a dim rim, the
         * reflection at its most, deeper, with a soft shadow, light from the
         * upper left, a 34 dp backdrop blur with no darkening.
         */
        val FIRST_PLAYER_GLASS: PlayerGlassSettings = PlayerGlassSettings(
            enabled = true,
            bodyOpacity = 0.26747584f, refraction = 0.1206331f, rimBrightness = 0.14488725f, dispersion = 0.5682744f,
            sampleRings = 3, roundness = 1.6323067f, depth = 1.1936558f, shadowDepth = 0.17736076f,
            reflection = 2f, gloss = 0.5298142f, surfaceMotion = 0f, tiltReactivity = 0.01700576f,
            lightAngleDeg = 257.20602f, edgeWidth = 0.7904944f, frost = 0.011858975f,
            shadowSoftness = 1f, shadowTint = 0f, tintColor = 0, previewBg = 0,
            progressGlass = true, hazeBlurDp = 33.620895f, hazeTint = 0f, miniProgressBar = true,
        ).clamped()

        /** A new install's glass for [area]: [FIRST_PLAYER_GLASS] or [FIRST_PANELS_GLASS]. */
        fun firstGlass(area: tf.monochrome.android.domain.model.LinkArea): PlayerGlassSettings =
            if (area == tf.monochrome.android.domain.model.LinkArea.PLAYER) FIRST_PLAYER_GLASS else FIRST_PANELS_GLASS

        /** A new install's lyrics, as the phone makes them. */
        val FIRST_LYRICS_FX: LyricsFxSettings =
            LyricsFxSettings(rotationDegrees = 12f, waveSpeed = 1f, shadowDepth = 0.7f, bassReact = 0.8f).clamped()
        private const val OPEN_FILES = "open_files_json"
        private const val OPEN_FILE_INDEX = "open_file_index"
        private const val OPEN_FOLDER = "open_folder"
        private const val STAGE_VIEW = "stage_view"
        private const val MILKDROP_ROTATION = "visualizer_preset_rotation_mode"
        private const val MILKDROP_SECONDS = "visualizer_rotation_seconds"
        private const val MILKDROP_SENSITIVITY = "visualizer_sensitivity"
        private const val MILKDROP_BRIGHTNESS = "visualizer_brightness"
        private const val MILKDROP_MESH_X = "visualizer_mesh_x"
        private const val MILKDROP_MESH_Y = "visualizer_mesh_y"
        private const val MILKDROP_FPS = "visualizer_target_fps"
        private const val MILKDROP_CRASHED = "visualizer_crashed_presets"
        private const val MILKDROP_PRESET = "visualizer_preset_id"
        private const val MILKDROP_PRESET_NAME = "visualizer_preset_name"
        private const val MILKDROP_FAVOURITES = "visualizer_favorite_presets"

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

/** What the panel beside the page holds. */
enum class PanelView {
    /** What is playing and what comes next. */
    Queue,

    /** MilkDrop's presets, to pick from. */
    Presets,
}
