package tf.tryptify.desktop.shell

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
) {
    var themeKey: String by mutableStateOf(settings.theme)
        private set

    /** The window follows this (`Main.kt`): the shell only asks. */
    var fullScreen: Boolean by mutableStateOf(false)

    /** The panel beside the page: what is playing and what comes next. The player bar's queue button opens it. */
    var panelOpen: Boolean by mutableStateOf(false)

    var settingsCategory: SettingsCategory by mutableStateOf(SettingsCategory.Appearance)

    /** Set by the Search page while it is on screen. */
    var searchField: FocusRequester? = null

    /** Search was asked for from elsewhere: the page takes the keyboard when it appears. */
    var searchFocusPending: Boolean by mutableStateOf(false)

    val input: ShellInput = ShellInput(::run)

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
            // Escape backs out of one thing at a time, the nearest first.
            Command.Escape -> when {
                input.typing -> clearFocus?.invoke()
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
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    state.clearFocus = { focus.clearFocus() }
    ShellInputHost(state.input, modifier.fillMaxSize().background(scheme.background)) {
        // Nothing here sits in a Material Surface, and outside one Material
        // draws every icon and unstyled text black: on a dark theme the
        // Back arrow and the volume icon were black on black.
        CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val layout = remember(maxWidth, maxHeight) { ShellLayout.forWindow(maxWidth.value, maxHeight.value) }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (layout.navigation != NavigationStyle.BottomBar) {
                        SideNavigation(state, layout)
                        VerticalDivider(color = scheme.outline.copy(alpha = 0.5f), thickness = 1.dp)
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        TopBar(state, layout)
                        PageHost(state, layout, Modifier.weight(1f).fillMaxWidth())
                    }
                    if (layout.sidePanelFits) {
                        AnimatedVisibility(
                            visible = state.panelOpen,
                            enter = slideInHorizontally { it } + fadeIn(),
                            exit = slideOutHorizontally { it } + fadeOut(),
                        ) {
                            SidePanel(state, layout.sidePanelWidthDp.dp)
                        }
                    }
                }
                PlayerBar(
                    player = state.player,
                    style = layout.playerBar,
                    heightDp = layout.playerBarHeightDp,
                    fullScreen = state.fullScreen,
                    onCommand = { state.run(it) },
                    panelOpen = state.panelOpen,
                    onTogglePanel = { state.panelOpen = !state.panelOpen },
                )
                if (layout.navigation == NavigationStyle.BottomBar) BottomTabs(state)
            }
            // No room beside the page: the panel covers it, over a scrim that closes it.
            if (!layout.sidePanelFits) {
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
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    SidePanel(state, minOf(layout.sidePanelWidthDp.dp, maxWidth - 48.dp))
                }
            }
        }
        }
    }
}

/**
 * Beside the page on a wide window: the song that is playing, large, and
 * what comes after it. A 16:9 window has the width for it; a phone gives the
 * same things a screen of their own.
 */
@Composable
private fun SidePanel(state: ShellState, width: Dp) {
    val scheme = MaterialTheme.colorScheme
    val song = state.player.nowPlaying
    Row(Modifier.testTag("side-panel").width(width).fillMaxHeight().background(scheme.surface)) {
        VerticalDivider(color = scheme.outline.copy(alpha = 0.5f), thickness = 1.dp)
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
                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(scheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    AppMark(color = scheme.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.fillMaxSize(0.4f))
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
                // There is no queue on Windows yet (docs/windows-port.md).
                Text(str(K.QUEUE_EMPTY), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }
    }
}

/** The rail or the sidebar: the phone's tabs down the left edge, Settings at its foot. */
@Composable
private fun SideNavigation(state: ShellState, layout: ShellLayout) {
    val scheme = MaterialTheme.colorScheme
    val wide = layout.navigation == NavigationStyle.Sidebar
    Column(
        Modifier
            .testTag("side-navigation")
            .width(layout.navigationWidthDp.dp)
            .fillMaxHeight()
            .background(scheme.surface.copy(alpha = 0.55f))
            .padding(horizontal = if (wide) 12.dp else 6.dp, vertical = 12.dp),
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

@Composable
private fun sectionIcon(section: Section): ImageVector =
    if (section.icon.isEmpty()) Icons.Rounded.Settings else appIcon(section.icon)

@Composable
private fun NavItem(state: ShellState, section: Section, wide: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val selected = state.nav.current == section
    val shape = RoundedCornerShape(12.dp)
    val ink = if (selected) scheme.onSurface else scheme.onSurfaceVariant
    val label = str(section.labelKey)
    val numbered = Section.numbered.indexOf(section)
    val command = when (section) {
        Section.Home -> Command.GoHome
        Section.Discover -> Command.GoDiscover
        Section.Radio -> Command.GoRadio
        Section.Library -> Command.GoLibrary
        Section.Search -> Command.Search
        Section.Settings -> Command.GoSettings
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
                .background(if (selected) scheme.onSurface.copy(alpha = 0.10f) else Color.Transparent, shape)
                .semantics { this.selected = selected }
                .testTag("nav-${section.name}"),
        ) {
            if (wide) {
                Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(sectionIcon(section), contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(
                        label,
                        style = if (selected) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
                    Text(label, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The phone's tab bar, for a window as narrow as a phone. */
@Composable
private fun BottomTabs(state: ShellState) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.testTag("bottom-tabs").fillMaxWidth().height(64.dp).background(scheme.surface).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (section in Section.entries) {
            if (section.primary) NavItem(state, section, wide = false, modifier = Modifier.weight(1f))
        }
    }
}

/** Back, Forward and the page's name; Settings too where the navigation has no room for it. */
@Composable
private fun TopBar(state: ShellState, layout: ShellLayout) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(start = (layout.pagePaddingDp - 8).dp, end = layout.pagePaddingDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarButton(Icons.AutoMirrored.Rounded.ArrowBack, str(K.BACK), Command.Back, enabled = state.nav.canGoBack, tag = "nav-back") {
            state.run(Command.Back)
        }
        BarButton(
            Icons.AutoMirrored.Rounded.ArrowForward,
            str(K.FORWARD),
            Command.Forward,
            enabled = state.nav.canGoForward,
            tag = "nav-forward",
        ) { state.run(Command.Forward) }
        Spacer(Modifier.width(8.dp))
        Text(
            str(state.nav.current.labelKey),
            style = MaterialTheme.typography.headlineMedium,
            color = scheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag("page-title"),
        )
        if (layout.navigation == NavigationStyle.BottomBar) {
            BarButton(Icons.Rounded.Settings, str(K.SETTINGS), Command.GoSettings, tag = "top-settings") {
                state.run(Command.GoSettings)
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
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().verticalScroll(state).testTag("page-scroll"), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .then(if (maxWidthDp != null) Modifier.widthIn(max = (maxWidthDp + 2 * layout.pagePaddingDp).dp) else Modifier)
                    .fillMaxWidth()
                    .padding(PaddingValues(start = layout.pagePaddingDp.dp, end = layout.pagePaddingDp.dp, bottom = 32.dp)),
                content = content,
            )
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(state),
            style = shellScrollbarStyle(),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 3.dp),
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
