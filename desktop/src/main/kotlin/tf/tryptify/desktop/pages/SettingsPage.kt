package tf.tryptify.desktop.pages

import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tf.monochrome.android.ui.theme.MATERIAL_YOU_KEY
import tf.monochrome.android.ui.theme.getColorScheme
import tf.monochrome.android.ui.theme.themeDisplayNames
import tf.tryptify.desktop.shell.ActionSurface
import tf.tryptify.desktop.shell.AppMark
import tf.tryptify.desktop.shell.Command
import tf.tryptify.desktop.shell.LocalPageInsets
import tf.tryptify.desktop.shell.NavigationStyle
import tf.tryptify.desktop.shell.ScrollPage
import tf.tryptify.desktop.shell.ShellLayout
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.Shortcuts
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.str
import tf.tryptify.desktop.touch.WinTouch

enum class SettingsCategory(val labelKey: String) {
    Appearance(K.APPEARANCE),
    Fonts(K.FONTS),
    Visuals(GlassKnobs.TITLE),
    Input(K.INPUT),
    Shortcuts(K.SHORTCUTS),
    About(K.ABOUT),
}

private fun SettingsCategory.icon(): ImageVector = when (this) {
    SettingsCategory.Appearance -> Icons.Rounded.Palette
    SettingsCategory.Fonts -> Icons.Rounded.FontDownload
    SettingsCategory.Visuals -> Icons.Rounded.BlurOn
    SettingsCategory.Input -> Icons.Rounded.TouchApp
    SettingsCategory.Shortcuts -> Icons.Rounded.Keyboard
    SettingsCategory.About -> Icons.Rounded.Info
}

/** The themes a PC can show: all of the phone's but the two that read Android's own palette. */
val desktopThemes: List<Pair<String, String>> =
    themeDisplayNames.filterKeys { it != "system" && it != MATERIAL_YOU_KEY }.toList()

/**
 * Settings. Wide, its categories are a list beside the page, the phone's
 * Settings rail turned on its side; narrow, they are a row above it.
 */
@Composable
fun SettingsPage(state: ShellState, layout: ShellLayout) {
    val beside = layout.navigation != NavigationStyle.BottomBar
    // The categories do not scroll under the frame's glass: they start below it.
    val insets = LocalPageInsets.current
    val top = insets.calculateTopPadding()
    if (beside) {
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.width(264.dp).fillMaxHeight()
                    .padding(start = (layout.pagePaddingDp - 12).dp, end = 12.dp, top = top, bottom = insets.calculateBottomPadding()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (category in SettingsCategory.entries) CategoryItem(state, category, Modifier.fillMaxWidth())
            }
            Box(Modifier.weight(1f).fillMaxHeight()) { CategoryPage(state, layout) }
        }
    } else {
        Column(Modifier.fillMaxSize().padding(top = top)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = layout.pagePaddingDp.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (category in SettingsCategory.entries) CategoryItem(state, category, Modifier)
            }
            Spacer(Modifier.height(12.dp))
            // The page under them already starts below the glass.
            CompositionLocalProvider(
                LocalPageInsets provides PaddingValues(bottom = insets.calculateBottomPadding()),
            ) {
                Box(Modifier.weight(1f).fillMaxWidth()) { CategoryPage(state, layout) }
            }
        }
    }
}

@Composable
private fun CategoryItem(state: ShellState, category: SettingsCategory, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val selected = state.settingsCategory == category
    val shape = RoundedCornerShape(12.dp)
    val ink = if (selected) scheme.onSurface else scheme.onSurfaceVariant
    ActionSurface(
        onActivate = { state.settingsCategory = category },
        shape = shape,
        role = Role.Tab,
        modifier = modifier
            .height(44.dp)
            .background(if (selected) scheme.onSurface.copy(alpha = 0.10f) else Color.Transparent, shape)
            .semantics { this.selected = selected }
            .testTag("settings-${category.name}"),
    ) {
        Row(Modifier.fillMaxHeight().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(category.icon(), contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            // Shrunk to fit before it is cut: in a wide font "Player Visuals
            // Studio" is wider than the list.
            val type = if (selected) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium
            BasicText(
                str(category.labelKey),
                style = type.merge(TextStyle(color = ink)),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = type.fontSize, stepSize = 0.5.sp),
            )
        }
    }
}

@Composable
private fun CategoryPage(state: ShellState, layout: ShellLayout) {
    when (state.settingsCategory) {
        SettingsCategory.Appearance -> AppearancePage(state, layout)
        SettingsCategory.Fonts -> FontsPage(state, layout)
        SettingsCategory.Visuals -> VisualsPage(state, layout)
        SettingsCategory.Input -> InputPage(layout)
        SettingsCategory.Shortcuts -> ShortcutsPage(layout)
        SettingsCategory.About -> AboutPage(layout)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
    )
}

/** The colour theme, as a wall of the themes themselves: as many across as the window has room for. */
@Composable
private fun AppearancePage(state: ShellState, layout: ShellLayout) {
    // A grid fills the pane: more themes across on a wider window, not wider cards.
    ScrollPage(layout, maxWidthDp = null) {
        SectionTitle(str(K.COLOR_THEME))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val spacing = 16
            val columns = layout.gridColumns(maxWidth.value, spacingDp = spacing)
            Column(verticalArrangement = Arrangement.spacedBy(spacing.dp)) {
                for (row in desktopThemes.chunked(columns)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.dp)) {
                        for ((key, name) in row) {
                            ThemeCard(
                                key = key,
                                name = name,
                                selected = state.themeKey == key,
                                onChoose = { state.chooseTheme(key) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        // The last row keeps the grid's columns.
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeCard(key: String, name: String, selected: Boolean, onChoose: () -> Unit, modifier: Modifier) {
    val outer = MaterialTheme.colorScheme
    val scheme = remember(key) { getColorScheme(key) }
    val shape = RoundedCornerShape(14.dp)
    ActionSurface(
        onActivate = onChoose,
        shape = shape,
        role = Role.RadioButton,
        modifier = modifier
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) outer.primary else outer.outline.copy(alpha = 0.6f),
                shape = shape,
            )
            .semantics { this.selected = selected }
            .testTag("theme-$key"),
    ) {
        Column(Modifier.background(scheme.background)) {
            // The theme, drawn as the shell it would colour.
            Canvas(Modifier.fillMaxWidth().height(92.dp)) {
                val w = size.width
                val h = size.height
                val nav = w * 0.22f
                drawRect(scheme.surface, size = Size(nav, h))
                drawRect(scheme.surface, topLeft = Offset(0f, h * 0.80f), size = Size(w, h * 0.20f))
                val r = CornerRadius(4.dp.toPx())
                for (i in 0 until 3) {
                    drawRoundRect(
                        if (i == 0) scheme.onSurface.copy(alpha = 0.85f) else scheme.onSurfaceVariant.copy(alpha = 0.45f),
                        topLeft = Offset(nav * 0.18f, h * (0.14f + i * 0.17f)),
                        size = Size(nav * 0.64f, h * 0.07f),
                        cornerRadius = r,
                    )
                }
                for (i in 0 until 3) {
                    drawRoundRect(
                        scheme.surfaceVariant,
                        topLeft = Offset(nav + w * (0.06f + i * 0.235f), h * 0.16f),
                        size = Size(w * 0.19f, h * 0.44f),
                        cornerRadius = CornerRadius(6.dp.toPx()),
                    )
                }
                drawCircle(scheme.primary, radius = h * 0.055f, center = Offset(w * 0.5f, h * 0.90f))
                drawRoundRect(
                    scheme.primary.copy(alpha = 0.7f),
                    topLeft = Offset(w * 0.62f, h * 0.885f),
                    size = Size(w * 0.26f, h * 0.03f),
                    cornerRadius = r,
                )
            }
            Text(
                name,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    }
}

/** Touch: whether fingers reach the app as fingers, and a pad to see them on. */
@Composable
private fun InputPage(layout: ShellLayout) {
    val scheme = MaterialTheme.colorScheme
    ScrollPage(layout) {
        SectionTitle(str(K.INPUT))
        val status = WinTouch.status
        Text(
            text = when (status) {
                is WinTouch.Status.Active -> str(K.TOUCH_ON)
                is WinTouch.Status.Unavailable -> str(K.TOUCH_OFF, status.reason)
                WinTouch.Status.NotWindows -> str(K.TOUCH_OFF, System.getProperty("os.name").orEmpty())
                WinTouch.Status.NotStarted -> str(K.TOUCH_OFF, "-")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.testTag("touch-status"),
        )
        Spacer(Modifier.height(20.dp))
        SectionTitle(str(K.TOUCH_TEST))
        TouchPad()
        Spacer(Modifier.height(16.dp))
        // For a bug report: what the PC and the window told the touch layer.
        SelectionContainer {
            Text(
                WinTouch.describe(),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
        }
    }
}

private class Contact(val position: Offset, val type: PointerType, val pressure: Float)

/**
 * Every contact on the pad, drawn where it is: a ring a finger, a square a
 * pen, a dot the mouse, larger the harder it presses. Two fingers show as
 * two only when Windows' touch reaches the app as touch.
 */
@Composable
private fun TouchPad() {
    val scheme = MaterialTheme.colorScheme
    val contacts = remember { mutableStateMapOf<Long, Contact>() }
    var most by remember { mutableStateOf(0) }
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(260.dp)
            .clip(shape)
            .background(scheme.surface)
            .border(1.dp, scheme.outline.copy(alpha = 0.6f), shape)
            .testTag("touch-pad")
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        for (change in event.changes) {
                            if (change.pressed) {
                                contacts[change.id.value] = Contact(change.position, change.type, change.pressure)
                            } else {
                                contacts.remove(change.id.value)
                            }
                            // The pad keeps what lands on it: the page must not scroll under a finger here.
                            change.consume()
                        }
                        most = maxOf(most, contacts.size)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            for (contact in contacts.values) {
                val radius = (18.dp.toPx()) * (0.6f + contact.pressure.coerceIn(0f, 1f))
                when (contact.type) {
                    PointerType.Mouse -> drawCircle(scheme.primary, radius = 6.dp.toPx(), center = contact.position)
                    PointerType.Stylus, PointerType.Eraser -> drawRect(
                        scheme.primary,
                        topLeft = contact.position - Offset(radius / 2, radius / 2),
                        size = Size(radius, radius),
                        style = Stroke(2.dp.toPx()),
                    )
                    else -> drawCircle(scheme.primary, radius = radius, center = contact.position, style = Stroke(3.dp.toPx()))
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (contacts.isEmpty()) {
                Text(str(K.TOUCH_TEST_HINT), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
            }
            Text(
                str(K.TOUCH_CONTACTS, contacts.size),
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.testTag("touch-count"),
            )
        }
    }
}

/** The keyboard's map, straight from [Shortcuts.table]: what is listed is what works. */
@Composable
private fun ShortcutsPage(layout: ShellLayout) {
    val scheme = MaterialTheme.colorScheme
    ScrollPage(layout) {
        SectionTitle(str(K.SHORTCUTS))
        Text(str(K.SHORTCUT_FOCUS_HINT), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth().background(scheme.surface, RoundedCornerShape(16.dp)).padding(vertical = 4.dp)) {
            val commands = Command.entries.filter { Shortcuts.chordsFor(it).isNotEmpty() }
            commands.forEachIndexed { index, command ->
                Row(
                    Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 20.dp).testTag("shortcut-${command.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        str(command.labelKey),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (chord in Shortcuts.chordsFor(command)) KeyCap(chord.label())
                    }
                }
                if (index != commands.lastIndex) {
                    HorizontalDivider(color = scheme.outline.copy(alpha = 0.3f), modifier = Modifier.padding(horizontal = 20.dp))
                }
            }
        }
    }
}

@Composable
private fun KeyCap(label: String) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.background(scheme.surfaceVariant, shape).border(1.dp, scheme.outline.copy(alpha = 0.7f), shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurface)
    }
}

@Composable
private fun AboutPage(layout: ShellLayout) {
    val scheme = MaterialTheme.colorScheme
    ScrollPage(layout) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).background(Color.Black, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                AppMark(color = Color.White, modifier = Modifier.size(44.dp))
            }
            Spacer(Modifier.width(20.dp))
            Column {
                Text("Tryptify", style = MaterialTheme.typography.headlineLarge, color = scheme.onBackground)
                Text(
                    str(K.VERSION_LINE, AppVersion.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("version-line"),
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(str(K.PREVIEW_NOTE), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
    }
}

/** The app's version: the phone's `versionName`, written into the build by `desktop/build.gradle.kts`. */
object AppVersion {
    val name: String by lazy {
        AppVersion::class.java.getResourceAsStream("/desktop/version.txt")?.use { it.readBytes().decodeToString().trim() }
            ?.takeIf { it.isNotEmpty() } ?: "dev"
    }
}
