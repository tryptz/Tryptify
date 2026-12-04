package tf.tryptify.desktop.shell

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import tf.monochrome.android.data.fonts.DownloadedFont
import tf.monochrome.android.data.fonts.GoogleFonts
import tf.monochrome.android.ui.settings.fonts.FolderGoogleFontsStore
import tf.monochrome.android.ui.settings.fonts.GoogleFontsState
import tf.monochrome.android.ui.theme.buildTypography
import java.io.File
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.BasicText
import tf.monochrome.android.ui.components.GlassOverlayHost
import tf.monochrome.android.ui.components.GlassOverlayLayer
import tf.monochrome.android.ui.components.LocalGlassOverlayHost
import tf.monochrome.android.ui.components.LocalOverlayBack
import tf.monochrome.android.ui.components.OverlayBack
import tf.monochrome.android.domain.model.PlayerGlassPreset
import tf.monochrome.android.domain.model.LyricsFxPreset
import tf.tryptify.desktop.pages.ThemeNames
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.domain.model.Spectrogram3DSettings
import tf.tryptify.desktop.visualizer.MilkDropEngine
import tf.tryptify.desktop.visualizer.MilkDropSettings
import tf.tryptify.desktop.audio.FilePlayer
import tf.tryptify.desktop.pages.TrackList
import tf.tryptify.desktop.player.rememberCover
import tf.tryptify.desktop.player.Cover
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import tf.monochrome.android.domain.model.LinkArea
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.monochrome.android.performance.LocalLowPerformance
import tf.monochrome.android.performance.LowPerformanceSettings
import tf.monochrome.android.ui.navigation.GlassTabBar
import tf.monochrome.android.ui.navigation.MIN_TAB_LABEL_SP
import tf.monochrome.android.ui.navigation.LocalMiniPlayerGlass
import tf.monochrome.android.ui.navigation.LocalAppHaze
import tf.monochrome.android.ui.navigation.TabBarHeight
import tf.monochrome.android.ui.player.rememberLiquidGlassAvailable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import tf.monochrome.android.ui.player.LocalGlassArea
import tf.monochrome.android.ui.player.lensSource
import tf.tryptify.desktop.pages.PageHost
import tf.tryptify.desktop.pages.SettingsCategory
import tf.tryptify.desktop.player.PlayerController
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.str

/**
 * Everything the shell holds between frames: where it is, what the keyboard
 * asked for, and the few settings it keeps. The window makes one and hands
 * it to [TryptifyShell]; the tests make one with a player of their own.
 */
@Stable
class ShellState(
    val player: PlayerController,
    val settings: DesktopSettings = DesktopSettings.inMemory(),
    val nav: ShellNav = ShellNav(),
    /** MilkDrop, where the window has one to show (`Main.kt` makes it; a test may make its own). */
    val milkdrop: MilkDropEngine? = null,
    /** How Google Fonts are fetched: the network, or a test's own answers. */
    fontFetch: (String, Int) -> ByteArray = GoogleFonts::httpGet,
) {
    /**
     * Where downloaded Google Fonts go: beside the settings file, or for
     * settings kept in memory a folder of this process's own, made only
     * when something is downloaded.
     */
    private val fontsDir: File by lazy {
        settings.fontsDir ?: File(System.getProperty("java.io.tmpdir"), "tryptify-fonts-${ProcessHandle.current().pid()}-${System.identityHashCode(this)}")
    }

    /** Downloads carry on when the page is left; they end with the process. */
    private val fontScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Settings › Fonts: the Google Fonts catalogue and the families downloaded. */
    val googleFonts = GoogleFontsState(FolderGoogleFontsStore({ fontsDir }, fontFetch), fontScope)

    /** The window's font: see [DesktopSettings.font]. */
    var fontKey: String by mutableStateOf(settings.font)
        private set

    /**
     * The Google family chosen when the window opened, read at once: the
     * page's list of downloads is read only when the page is first shown,
     * and the window should not start in Orbitron and change a frame later.
     */
    internal val startFont: DownloadedFont? =
        settings.font.takeIf { it.startsWith(DesktopSettings.GOOGLE_FONT) }
            ?.let { key -> settings.fontsDir?.let { GoogleFonts.read(File(it, key.removePrefix(DesktopSettings.GOOGLE_FONT))) } }

    fun chooseFont(key: String) {
        fontKey = key
        settings.font = key
    }

    /** The Google family [fontKey] names, if it names one that is here. */
    val googleFont: DownloadedFont?
        get() = fontKey.takeIf { it.startsWith(DesktopSettings.GOOGLE_FONT) }
            ?.removePrefix(DesktopSettings.GOOGLE_FONT)
            ?.let { id -> googleFonts.downloadedOf(id) ?: startFont?.takeIf { it.id == id } }

    /** What moves behind the song on its page. */
    var stageView: StageView by mutableStateOf(settings.stageView)
        private set

    fun chooseStageView(view: StageView) {
        stageView = view
        settings.stageView = view
    }

    /** MilkDrop's settings: what the tab shows, and what the engine runs by. */
    var milkdropSettings: MilkDropSettings by mutableStateOf(settings.milkdrop.also { milkdrop?.settings = it })
        private set

    /** [keep] false while a slider is held: the engine follows the hand, and the file is written when it lets go. */
    fun changeMilkdrop(to: MilkDropSettings, keep: Boolean = true) {
        val clamped = to.clamped()
        milkdropSettings = clamped
        milkdrop?.settings = clamped
        if (keep) settings.milkdrop = clamped
    }

    fun keepMilkdrop() {
        settings.milkdrop = milkdropSettings
    }

    var themeKey: String by mutableStateOf(settings.theme)
        private set

    /** The window follows this (`Main.kt`): the shell only asks. */
    var fullScreen: Boolean by mutableStateOf(false)

    private var panelShown: Boolean by mutableStateOf(false)

    /**
     * The panel beside the page: what is playing and what comes next (the
     * player bar's queue button opens it), or MilkDrop's presets
     * ([openPresets]). Closed, it is the queue's again.
     */
    var panelOpen: Boolean
        get() = panelShown
        set(value) {
            if (!value) panelView = PanelView.Queue
            panelShown = value
        }

    var panelView: PanelView by mutableStateOf(PanelView.Queue)
        private set

    /** Where the preset browser stands: what is typed, which drawer is open. */
    val presetBrowser = PresetBrowserState()

    /** MilkDrop's presets, in the panel beside the page, from the top: to pick what is drawn now. */
    fun openPresets() {
        presetBrowser.reset()
        presetBrowser.choosingDefault = false
        panelView = PanelView.Presets
        panelShown = true
    }

    /**
     * The same library from the settings, to say which preset MilkDrop opens
     * on, or none in particular (the phone's "Default Preset"). MilkDrop is
     * not running there, so the catalogue is read for it.
     */
    fun openDefaultPreset() {
        milkdrop?.loadCatalog()
        presetBrowser.reset()
        presetBrowser.choosingDefault = true
        panelView = PanelView.Presets
        panelShown = true
    }

    /** The preset MilkDrop opens on, as kept: its id and its name. Null for none in particular. */
    var defaultPreset: Pair<String, String>? by mutableStateOf(settings.milkdropPresetId?.let { it to (settings.milkdropPresetName ?: it) })
        private set

    /** [preset] is what MilkDrop opens on from now; null lets it pick one of the pack. */
    fun chooseDefaultPreset(preset: VisualizerPreset?) {
        defaultPreset = preset?.let { it.id to it.displayName }
        settings.milkdropPresetId = preset?.id
        settings.milkdropPresetName = preset?.displayName
        milkdrop?.startPresetId = preset?.id
    }

    /** The player bar's queue button: the queue where the presets were, else open or shut. */
    fun toggleQueue() {
        if (panelShown && panelView == PanelView.Presets) panelView = PanelView.Queue else panelOpen = !panelOpen
    }

    /** The presets the listener keeps, by their id in the catalogue. */
    var favoritePresets: Set<String> by mutableStateOf(settings.favoritePresets)
        private set

    fun toggleFavoritePreset(id: String) {
        val now = if (id in favoritePresets) favoritePresets - id else favoritePresets + id
        favoritePresets = now
        settings.favoritePresets = now
    }

    init {
        // MilkDrop opens on the preset last chosen, and a choice (a pick, "Next") is kept as it lands.
        milkdrop?.let { engine ->
            engine.startPresetId = settings.milkdropPresetId
            engine.onChosen = { chosen -> chooseDefaultPreset(chosen) }
        }
    }

    var settingsCategory: SettingsCategory by mutableStateOf(SettingsCategory.Appearance)

    /** Which part of the look the visual settings show. 0: the frame's glass, 1: the player's, 2: the 3D spectrogram, 3: the lyrics, 4: MilkDrop. */
    var visualsTab: Int by mutableStateOf(0)

    /** Set by the Search page while it is on screen. */
    var searchField: FocusRequester? = null

    /** Where a glass menu or dialog is shown: the phone's overlay, over the whole window. */
    val overlays = GlassOverlayHost()

    /** What Escape closes before anything of the shell's own. */
    val overlayBack = OverlayBack()

    /** Search was asked for from elsewhere: the page takes the keyboard when it appears. */
    var searchFocusPending: Boolean by mutableStateOf(false)

    val input: ShellInput = ShellInput(::run)

    /** The player, where it is the one that plays files: the queue, the spectra, what could not be played. */
    val files: FilePlayer? get() = player as? FilePlayer

    /**
     * Asks the listener for music files. The window sets it (`Main.kt`): it
     * is Windows' own file dialog, which a test has no hand for.
     */
    var pickFiles: () -> List<File> = { emptyList() }

    /** The 3D spectrogram's look: the phone's settings, the phone's defaults. */
    var spectrogram: Spectrogram3DSettings by mutableStateOf(settings.spectrogram3d)
        private set

    fun changeSpectrogram(to: Spectrogram3DSettings, keep: Boolean = true) {
        val clamped = to.clamped()
        spectrogram = clamped
        files?.let {
            it.fftBase = clamped.fftSize
            it.overlap = clamped.overlapPct / 100f
        }
        if (keep) settings.spectrogram3d = clamped
    }

    /** The lyrics' look: the phone's settings, the phone's first look. */
    var lyricsFx: LyricsFxSettings by mutableStateOf(settings.lyricsFx)
        private set

    fun changeLyricsFx(to: LyricsFxSettings, keep: Boolean = true) {
        val clamped = to.clamped()
        lyricsFx = clamped
        if (keep) settings.lyricsFx = clamped
    }

    fun keepLyricsFx() {
        settings.lyricsFx = lyricsFx
    }

    /** Writes the spectrogram's look as it stands: a slider let go. */
    fun keepSpectrogram() {
        settings.spectrogram3d = spectrogram
    }

    /** Files chosen in the dialog: they are the queue now, and the first plays. */
    fun openFiles(picked: List<File>) {
        if (picked.isEmpty()) return
        files?.open(picked)
    }

    /** Files dropped on the window: after what is there. */
    fun addFiles(dropped: List<File>) {
        if (dropped.isEmpty()) return
        files?.add(dropped)
    }

    init {
        files?.let {
            it.fftBase = spectrogram.fftSize
            it.overlap = spectrogram.overlapPct / 100f
        }
    }

    /** The glass of the frame: the phone's "UI panels" material. */
    var panelsGlass: PlayerGlassSettings by mutableStateOf(settings.panelsGlass)
        private set

    /** The glass of what is playing: the phone's "Player" material. */
    var playerGlass: PlayerGlassSettings by mutableStateOf(settings.playerGlass)
        private set

    /** The phone's "Remove liquid glass": every pane a plain surface. */
    var removeGlass: Boolean by mutableStateOf(settings.removeGlass)
        private set

    fun glassOf(area: LinkArea): PlayerGlassSettings = if (area == LinkArea.PLAYER) playerGlass else panelsGlass

    /**
     * Changes the glass of [area]. [keep] false while a slider is being
     * dragged: the window follows the hand and the file is written once,
     * when it lets go.
     */
    fun changeGlass(area: LinkArea, glass: PlayerGlassSettings, keep: Boolean = true) {
        val clamped = glass.clamped()
        if (area == LinkArea.PLAYER) {
            playerGlass = clamped
            if (keep) settings.playerGlass = clamped
        } else {
            panelsGlass = clamped
            if (keep) settings.panelsGlass = clamped
        }
    }

    /** Writes the glass of [area] as it is now: the end of a slider's drag. */
    /** The glass themes the listener saved: one list for both materials, as on the phone. */
    var glassThemes: List<PlayerGlassPreset> by mutableStateOf(settings.glassPresets)
        private set

    /** The glass of [area] as it is now, kept under [name]. A name already there, whatever its capitals, is replaced. */
    fun saveGlassTheme(area: LinkArea, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        glassThemes = ThemeNames.saved(glassThemes, { it.name }, PlayerGlassPreset(clean, glassOf(area).clamped()))
        settings.glassPresets = glassThemes
    }

    /**
     * A theme from a code someone shared: added to the list, not put on.
     * The name it was kept under, or null where [code] is no glass theme. A
     * lyric preset's code is refused by its mark: read as a glass theme it
     * would be one with nothing set, under the preset's name.
     */
    fun importGlassTheme(code: String): String? {
        if (code.trimStart().startsWith(LyricsFxPreset.CODE_PREFIX)) return null
        val theme = PlayerGlassPreset.decode(code) ?: return null
        val name = ThemeNames.free(glassThemes.map { it.name }, theme.name)
        glassThemes = glassThemes + theme.copy(name = name)
        settings.glassPresets = glassThemes
        return name
    }

    fun deleteGlassTheme(name: String) {
        glassThemes = glassThemes.filterNot { it.name == name }
        settings.glassPresets = glassThemes
    }

    /** The lyric looks the listener saved. */
    var lyricsThemes: List<LyricsFxPreset> by mutableStateOf(settings.lyricsPresets)
        private set

    fun saveLyricsTheme(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        lyricsThemes = ThemeNames.saved(lyricsThemes, { it.name }, LyricsFxPreset(clean, lyricsFx.clamped()))
        settings.lyricsPresets = lyricsThemes
    }

    fun importLyricsTheme(code: String): String? {
        if (code.trimStart().startsWith(PlayerGlassPreset.CODE_PREFIX)) return null
        val theme = LyricsFxPreset.decode(code) ?: return null
        val name = ThemeNames.free(lyricsThemes.map { it.name }, theme.name)
        lyricsThemes = lyricsThemes + theme.copy(name = name)
        settings.lyricsPresets = lyricsThemes
        return name
    }

    fun deleteLyricsTheme(name: String) {
        lyricsThemes = lyricsThemes.filterNot { it.name == name }
        settings.lyricsPresets = lyricsThemes
    }

    fun keepGlass(area: LinkArea) {
        if (area == LinkArea.PLAYER) settings.playerGlass = playerGlass else settings.panelsGlass = panelsGlass
    }

    fun chooseRemoveGlass(remove: Boolean) {
        removeGlass = remove
        settings.removeGlass = remove
    }

    /** Clears the focus; set by the shell while it is composed. */
    internal var clearFocus: (() -> Unit)? = null

    fun chooseTheme(key: String) {
        themeKey = key
        settings.theme = key
    }

    /** Does what the keyboard, a mouse button or a control asked. True: done, the key is taken. */
    fun run(command: Command): Boolean {
        when (command) {
            Command.PlayPause -> player.playPause()
            Command.Next -> player.next()
            Command.Previous -> player.previous()
            Command.SeekForward -> player.seekBy(PlayerController.SEEK_STEP_MILLIS)
            Command.SeekBack -> player.seekBy(-PlayerController.SEEK_STEP_MILLIS)
            Command.VolumeUp -> player.changeVolume(player.volume + PlayerController.VOLUME_STEP)
            Command.VolumeDown -> player.changeVolume(player.volume - PlayerController.VOLUME_STEP)
            Command.Mute -> player.toggleMute()
            Command.Search -> {
                if (nav.current == Section.Search) {
                    runCatching { searchField?.requestFocus() }
                } else {
                    searchFocusPending = true
                    nav.go(Section.Search)
                }
            }
            Command.GoHome -> nav.go(Section.Home)
            Command.GoDiscover -> nav.go(Section.Discover)
            Command.GoRadio -> nav.go(Section.Radio)
            Command.GoLibrary -> nav.go(Section.Library)
            Command.GoSettings -> nav.go(Section.Settings)
            Command.Back -> nav.back()
            Command.Forward -> nav.forward()
            Command.FullScreen -> fullScreen = !fullScreen
            Command.ShowShortcuts -> {
                settingsCategory = SettingsCategory.Shortcuts
                nav.go(Section.Settings)
            }
            Command.OpenFiles -> openFiles(pickFiles())
            // The same key leaves it again, as F11 does full screen.
            Command.NowPlaying -> if (nav.current == Section.NowPlaying) nav.back() else nav.go(Section.NowPlaying)
            // Escape backs out of one thing at a time, the nearest first.
            Command.Escape -> when {
                input.typing -> clearFocus?.invoke()
                // A menu or a dialog is over everything else, so it goes first.
                overlayBack.open -> overlayBack.back()
                // The preset browser backs out a step at a time first: the search, then a drawer.
                panelOpen && panelView == PanelView.Presets && presetBrowser.back() -> Unit
                panelOpen -> panelOpen = false
                fullScreen -> fullScreen = false
                // Nothing to close: not ours, so a dialog or a menu gets it.
                else -> return false
            }
        }
        return true
    }
}

/**
 * The app's frame on Windows: navigation, the page, the player, laid out by
 * [ShellLayout] for the window's size. See that class for why a wide window
 * is not the phone's layout stretched.
 */
@Composable
fun TryptifyShell(state: ShellState, modifier: Modifier = Modifier) {
    // The window's font is the listener's (Settings › Fonts), under the owner's type table.
    val google = state.googleFont
    val key = state.fontKey
    val typography = remember(key, google) {
        when {
            google != null -> buildTypography(googleFamily(google), 1f, FIRST_TYPOGRAPHY)
            key == DesktopSettings.FONT_INTER -> buildTypography(InterFamily, 1f, FIRST_TYPOGRAPHY)
            else -> AppTypography
        }
    }
    MaterialTheme(colorScheme = MaterialTheme.colorScheme, shapes = MaterialTheme.shapes, typography = typography) {
        ShellBody(state, modifier)
    }
}

@Composable
private fun ShellBody(state: ShellState, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    state.clearFocus = { focus.clearFocus() }
    val haze = rememberHazeState()
    ShellInputHost(state.input, modifier.fillMaxSize().background(scheme.background)) {
        CompositionLocalProvider(
            // Outside a Material Surface Material draws every icon and
            // unstyled text black: on a dark theme the Back arrow and the
            // volume icon were black on black.
            LocalContentColor provides scheme.onSurface,
            LocalAppHaze provides haze,
            LocalGlassOverlayHost provides state.overlays,
            LocalOverlayBack provides state.overlayBack,
            LocalLowPerformance provides LowPerformanceSettings(disableLiquidGlass = state.removeGlass),
            LocalGlassArea provides LinkArea.PANELS,
        ) {
        FrameGlass(state.panelsGlass) {
        BoxWithConstraints(Modifier.fillMaxSize().filesDropped(state::addFiles)) {
            val layout = remember(maxWidth, maxHeight) { ShellLayout.forWindow(maxWidth.value, maxHeight.value) }
            val playingFile = state.files?.let { it.queue.getOrNull(it.index)?.file }
            val cover = rememberCover(playingFile)
            val tabs = layout.navigation == NavigationStyle.BottomBar
            val navWidth = layout.navigationWidthDp.dp
            val barHeight = layout.playerBarHeightDp.dp
            // What the glass at the foot of the window covers: the player
            // bar, and under it the tabs where the window is a phone's.
            val foot = ChromeGap + barHeight + ChromeGap + if (tabs) TabsHeight + ChromeGap else 0.dp
            val head = ChromeGap + TopBarHeight
            val panelBeside = layout.sidePanelFits
            val panelWidth by animateDpAsState(
                if (panelBeside && state.panelOpen) layout.sidePanelWidthDp.dp else 0.dp,
            )

            // The page: behind everything, and what the glass shows. It has a
            // layer of its own so that the frame drawing again (a glass
            // surface moving, a button pressed) does not draw the page again
            // (LensPlatform.kt).
            Box(Modifier.fillMaxSize().graphicsLayer().hazeSource(haze).lensSource()) {
                ShellGround(Modifier.fillMaxSize())
                CompositionLocalProvider(
                    LocalPageInsets provides PaddingValues(top = head + 12.dp, bottom = foot),
                    // Glass in the page is inside the haze source, and a pane
                    // cannot bend the page it is part of: its lens would hold
                    // the page, which holds it (a native crash, on the phone
                    // and here). With no backdrop a pane there is the slab
                    // alone, as a pill is on a phone page that gives it none.
                    LocalAppHaze provides null,
                ) {
                    PageHost(state, layout, Modifier.fillMaxSize(), beside = PaddingValues(start = navWidth, end = panelWidth))
                }
            }

            // The frame: glass, beside the page it bends and never inside it.
            if (!tabs) {
                SideNavigation(
                    state,
                    layout,
                    Modifier.align(Alignment.TopStart).padding(start = ChromeGap, top = ChromeGap, bottom = foot),
                )
            }
            TopBar(
                state,
                layout,
                Modifier.align(Alignment.TopStart).padding(
                    start = navWidth + if (tabs) ChromeGap else layout.pagePaddingDp.dp - 8.dp,
                    end = panelWidth + if (tabs) ChromeGap else layout.pagePaddingDp.dp,
                    top = ChromeGap,
                ),
            )
            if (panelBeside) {
                AnimatedVisibility(
                    visible = state.panelOpen,
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally { it } + fadeOut(),
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = ChromeGap, end = ChromeGap, bottom = foot),
                ) {
                    SidePanel(state, layout.sidePanelWidthDp.dp - ChromeGap, cover, beside = true)
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).padding(ChromeGap), verticalArrangement = Arrangement.spacedBy(ChromeGap)) {
                PlayerBar(
                    player = state.player,
                    style = layout.playerBar,
                    heightDp = layout.playerBarHeightDp,
                    fullScreen = state.fullScreen,
                    onCommand = { state.run(it) },
                    panelOpen = state.panelOpen && state.panelView == PanelView.Queue,
                    onTogglePanel = { state.toggleQueue() },
                    cover = cover?.image,
                    coverFile = playingFile,
                )
                if (tabs) BottomTabs(state)
            }
            // No room beside the page: the panel covers it, over a scrim that closes it.
            if (!panelBeside) {
                AnimatedVisibility(visible = state.panelOpen, enter = fadeIn(), exit = fadeOut()) {
                    Box(
                        Modifier.testTag("panel-scrim").fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { state.panelOpen = false },
                    )
                }
                AnimatedVisibility(
                    visible = state.panelOpen,
                    enter = slideInHorizontally { it },
                    exit = slideOutHorizontally { it },
                    modifier = Modifier.align(Alignment.CenterEnd).padding(ChromeGap),
                ) {
                    SidePanel(state, minOf(layout.sidePanelWidthDp.dp, maxWidth - 48.dp) - ChromeGap, cover, beside = false)
                }
            }
            // Menus and dialogs: the phone's overlay, last and so over the
            // frame as well, bending the page as the frame's own glass does.
            GlassOverlayLayer(
                host = state.overlays,
                hazeState = haze,
                glass = state.panelsGlass,
                bottomClearance = foot,
                maxPaneWidth = OverlayMaxWidth,
            )
        }
        }
        }
    }
}

/** A dialog's width in a wide window: a column of text, not a banner. */
internal val OverlayMaxWidth = 480.dp

/** The strip at the head of the page: Back, Forward and where this is. */
internal val TopBarHeight = 52.dp

/** The phone's tab bar's height: its pill and the round Search button beside it. */
internal val TabsHeight = TabBarHeight

/**
 * Beside the page on a wide window: the song that is playing, large, and
 * what comes after it. A 16:9 window has the width for it; a phone gives the
 * same things a screen of their own.
 */
@Composable
private fun SidePanel(state: ShellState, width: Dp, cover: Cover?, beside: Boolean) {
    val song = state.player.nowPlaying
    // What is playing wears the player's own glass, frosted: it holds text
    // over the page, as the phone's player sheets do.
    GlassPane(
        Modifier.testTag("side-panel").width(width).fillMaxHeight(),
        glass = state.playerGlass,
        frosted = true,
    ) {
        val scheme = MaterialTheme.colorScheme
        val engine = state.milkdrop
        if (state.panelView == PanelView.Presets && engine != null) {
            // Beside the page the browser stays for the next pick; over the page it gets out of the way, as the phone's does.
            PresetBrowser(state, engine, closeOnPick = !beside)
            return@GlassPane
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 20.dp)) {
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    str(K.NOW_PLAYING),
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                BarButton(Icons.Rounded.Close, str(K.CLOSE), Command.Escape, tag = "panel-close") { state.panelOpen = false }
            }
            Spacer(Modifier.height(12.dp))
            Column(Modifier.padding(end = 8.dp)) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(scheme.onSurface.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (cover != null) {
                        Image(cover.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().testTag("panel-cover"))
                    } else {
                        AppMark(color = scheme.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.fillMaxSize(0.4f))
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    song?.title ?: str(K.NOT_PLAYING),
                    style = MaterialTheme.typography.titleLarge,
                    color = if (song != null) scheme.onSurface else scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("panel-title"),
                )
                if (song != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        song.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(20.dp))
                HorizontalDivider(color = scheme.outline.copy(alpha = 0.5f), thickness = 1.dp)
                Spacer(Modifier.height(16.dp))
                Text(str(K.UP_NEXT), style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Spacer(Modifier.height(8.dp))
                // What comes after the song that is loaded.
                val files = state.files
                if (files != null && files.index + 1 < files.queue.size) {
                    TrackList(files, Modifier.fillMaxWidth().testTag("panel-queue"), from = files.index + 1, compact = true)
                } else {
                    Text(str(K.QUEUE_EMPTY), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** The rail or the sidebar: the phone's tabs down the left edge, Settings at its foot. */
@Composable
private fun SideNavigation(state: ShellState, layout: ShellLayout, modifier: Modifier = Modifier) {
    val wide = layout.navigation == NavigationStyle.Sidebar
    GlassPane(modifier.testTag("side-navigation").width(layout.navigationWidthDp.dp - ChromeGap).fillMaxHeight()) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(horizontal = if (wide) 10.dp else 6.dp, vertical = 12.dp),
        horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        // A low window keeps its height for the sections.
        if (!layout.short) {
            Row(
                Modifier.height(44.dp).padding(horizontal = if (wide) 12.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppMark(color = scheme.onSurface, modifier = Modifier.size(26.dp))
                if (wide) {
                    Spacer(Modifier.width(10.dp))
                    Text("Tryptify", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        // Lower still, the sections scroll and Settings keeps its place at the foot.
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally,
        ) {
            for (section in Section.entries) {
                if (!section.primary) continue
                NavItem(state, section, wide)
                Spacer(Modifier.height(4.dp))
            }
        }
        NavItem(state, Section.Settings, wide)
    }
    }
}

@Composable
private fun sectionIcon(section: Section): ImageVector =
    if (section.icon.isEmpty()) Icons.Rounded.Settings else appIcon(section.icon)

@Composable
private fun NavItem(state: ShellState, section: Section, wide: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val selected = state.nav.current == section
    val shape = RoundedCornerShape(12.dp)
    // On glass the selected one takes the accent, as the phone's tab does.
    val ink = if (selected) scheme.primary else scheme.onSurfaceVariant
    val label = str(section.labelKey)
    val numbered = Section.numbered.indexOf(section)
    val command = when (section) {
        Section.Home -> Command.GoHome
        Section.Discover -> Command.GoDiscover
        Section.Radio -> Command.GoRadio
        Section.Library -> Command.GoLibrary
        Section.Search -> Command.Search
        Section.Settings -> Command.GoSettings
        Section.NowPlaying -> Command.NowPlaying
    }.takeIf { numbered >= 0 || section == Section.Search || section == Section.Settings }
    // The size is the tooltip's wrapper's: it is what the row or column lays out.
    Tip(label, command, modifier) {
        ActionSurface(
            onActivate = { state.nav.go(section) },
            shape = shape,
            role = Role.Tab,
            modifier = Modifier
                // Wide: a line. Narrow: the icon over its name, as wide as
                // the rail or its share of the tab bar allows, so that
                // "Einstellungen" and "Bibliothèque" are not cut short.
                .then(if (wide) Modifier.fillMaxWidth().height(44.dp) else Modifier.fillMaxWidth().height(58.dp))
                .background(if (selected) scheme.onSurface.copy(alpha = 0.12f) else Color.Transparent, shape)
                .semantics { this.selected = selected }
                .testTag("nav-${section.name}"),
        ) {
            if (wide) {
                Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(sectionIcon(section), contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    // Shrunk to fit too: "Einstellungen" in a wide font is wider than the sidebar.
                    val body = if (selected) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium
                    BasicText(
                        label,
                        style = body.merge(TextStyle(color = ink)),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        autoSize = TextAutoSize.StepBased(minFontSize = MIN_TAB_LABEL_SP.sp, maxFontSize = body.fontSize, stepSize = 0.5.sp),
                    )
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(sectionIcon(section), contentDescription = null, tint = ink, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.height(3.dp))
                    // Shrunk to fit before it is cut, as the phone's tab label is:
                    // a wide font ("Bibliothèque" in Orbitron) is wider than the slot.
                    val small = MaterialTheme.typography.labelSmall
                    BasicText(
                        label,
                        style = small.merge(TextStyle(color = ink, textAlign = TextAlign.Center)),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        autoSize = TextAutoSize.StepBased(minFontSize = MIN_TAB_LABEL_SP.sp, maxFontSize = small.fontSize, stepSize = 0.5.sp),
                    )
                }
            }
        }
    }
}

/**
 * The phone's tab bar, for a window as narrow as a phone: the pill with
 * Home, Discover, Radio and Library carved out of its glass, and Search the
 * round button beside it, as the phone's `TabChrome` draws them open. It is
 * the phone's own [GlassTabBar], from `shared/`, over this window's
 * sections: their glyphs are the phone's `ic_glass_tab_*` drawables.
 *
 * Where the glass cannot run ("Remove liquid glass", the panels' glass
 * switched off) the phone shows Material's flat bar with every tab in it,
 * Search included, since the pill without its shader is a shape with
 * nothing in it; so does this window ([FlatTabs]).
 */
@Composable
private fun BottomTabs(state: ShellState) {
    if (!rememberLiquidGlassAvailable(LocalMiniPlayerGlass.current)) {
        FlatTabs(state)
        return
    }
    val accent = MaterialTheme.colorScheme.primary
    val haze = LocalAppHaze.current
    val current = state.nav.current
    val glyph: @Composable (Section) -> Painter = { rememberVectorPainter(sectionIcon(it)) }
    val label: @Composable (Section) -> String = { str(it.labelKey) }
    // The keyboard's ring, drawn only while the keys move the focus, and
    // the name the tests reach a tab by: the same as the sidebar's.
    val slot: (Section) -> Modifier = {
        Modifier.focusRing(RoundedCornerShape(TabsHeight / 2)).testTag("nav-${it.name}")
    }
    Row(
        Modifier.testTag("bottom-tabs").fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ChromeGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassTabBar(
            tabs = PillSections,
            selected = current.takeIf { it in PillSections },
            onSelect = { state.nav.go(it) },
            glyph = glyph,
            label = label,
            accent = accent,
            hazeState = haze,
            modifier = Modifier.weight(1f),
            slotModifier = slot,
        )
        GlassTabBar(
            tabs = listOf(Section.Search),
            selected = current,
            onSelect = { state.nav.go(it) },
            glyph = glyph,
            label = label,
            accent = accent,
            hazeState = haze,
            modifier = Modifier.width(TabBarHeight),
            slotModifier = slot,
        )
    }
}

/** The tabs in the phone's pill, in its order: Search is the round button beside it. */
private val PillSections = listOf(Section.Home, Section.Discover, Section.Radio, Section.Library)

/** Material's flat bar with every tab in it, where the glass cannot run (the phone's `FlatTabChrome`). */
@Composable
private fun FlatTabs(state: ShellState) {
    GlassPane(Modifier.testTag("bottom-tabs").fillMaxWidth().height(TabsHeight), corner = TabsHeight / 2) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (section in Section.entries) {
                if (section.primary) NavItem(state, section, wide = false, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Back, Forward and the page's name; Settings too where the navigation has no room for it. */
@Composable
private fun TopBar(state: ShellState, layout: ShellLayout, modifier: Modifier = Modifier) {
    GlassPane(modifier.fillMaxWidth().height(TopBarHeight), corner = TopBarHeight / 2) {
        val scheme = MaterialTheme.colorScheme
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassIconButton(
                Icons.AutoMirrored.Rounded.ArrowBack,
                str(K.BACK),
                onClick = { state.run(Command.Back) },
                command = Command.Back,
                enabled = state.nav.canGoBack,
                tag = "nav-back",
            )
            Spacer(Modifier.width(6.dp))
            GlassIconButton(
                Icons.AutoMirrored.Rounded.ArrowForward,
                str(K.FORWARD),
                onClick = { state.run(Command.Forward) },
                command = Command.Forward,
                enabled = state.nav.canGoForward,
                tag = "nav-forward",
            )
            Spacer(Modifier.width(14.dp))
            Text(
                str(state.nav.current.labelKey),
                style = MaterialTheme.typography.titleLarge,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).testTag("page-title"),
            )
            if (layout.navigation == NavigationStyle.BottomBar) {
                GlassIconButton(
                    Icons.Rounded.Settings,
                    str(K.SETTINGS),
                    onClick = { state.run(Command.GoSettings) },
                    command = Command.GoSettings,
                    tag = "top-settings",
                )
            }
        }
    }
}

/**
 * A page that scrolls, with a scrollbar a mouse can take hold of. A wheel, a
 * finger and the keyboard scroll it as well; the bar is for the mouse, and
 * for seeing how long the page is. [maxWidthDp] keeps a page of text from
 * running the width of a monitor: beyond it the page is centred.
 */
@Composable
fun ScrollPage(
    layout: ShellLayout,
    modifier: Modifier = Modifier,
    maxWidthDp: Int? = layout.readingWidthDp,
    state: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    // The page runs the window's height and scrolls under the frame's glass;
    // what it holds starts and ends clear of it.
    val insets = LocalPageInsets.current
    val top = insets.calculateTopPadding()
    val bottom = insets.calculateBottomPadding()
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().verticalScroll(state).testTag("page-scroll"), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .then(if (maxWidthDp != null) Modifier.widthIn(max = (maxWidthDp + 2 * layout.pagePaddingDp).dp) else Modifier)
                    .fillMaxWidth()
                    .padding(
                        PaddingValues(
                            start = layout.pagePaddingDp.dp,
                            end = layout.pagePaddingDp.dp,
                            top = top,
                            bottom = bottom + 32.dp,
                        ),
                    ),
                content = content,
            )
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(state),
            style = shellScrollbarStyle(),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                .padding(top = top, bottom = bottom).padding(vertical = 4.dp, horizontal = 3.dp),
        )
    }
}

@Composable
fun shellScrollbarStyle(): ScrollbarStyle {
    val ink = MaterialTheme.colorScheme.onSurface
    return ScrollbarStyle(
        minimalHeight = 40.dp,
        thickness = 8.dp,
        shape = RoundedCornerShape(4.dp),
        hoverDurationMillis = 200,
        unhoverColor = ink.copy(alpha = 0.22f),
        hoverColor = ink.copy(alpha = 0.50f),
    )
}

/** The app's mark: the five bars of its launcher icon. */
@Composable
fun AppMark(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        // The launcher icon's own numbers, on its 72-unit inner square.
        val bars = listOf(16f to (18f to 54f), 26f to (12f to 60f), 36f to (8f to 64f), 46f to (12f to 60f), 56f to (18f to 54f))
        val unit = size.minDimension / 72f
        val left = (size.width - 72f * unit) / 2f
        val top = (size.height - 72f * unit) / 2f
        for ((x, span) in bars) {
            drawLine(
                color = color,
                start = Offset(left + x * unit, top + span.first * unit),
                end = Offset(left + x * unit, top + span.second * unit),
                strokeWidth = 5f * unit,
                cap = StrokeCap.Round,
            )
        }
    }
}
