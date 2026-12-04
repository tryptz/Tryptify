package tf.tryptify.desktop.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import tf.tryptify.desktop.shell.ActionSurface
import tf.tryptify.desktop.shell.BarButton
import tf.tryptify.desktop.shell.ShellSlider
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.str

/** How the phone names what the listener saves: its view model's own two rules. */
internal object ThemeNames {
    /** A save under a name already taken (whatever its capitals) takes that one's place, at the end of the list. */
    fun <T> saved(list: List<T>, nameOf: (T) -> String, item: T): List<T> =
        list.filterNot { nameOf(it).equals(nameOf(item), ignoreCase = true) } + item

    /** An import never takes another's place: a name taken becomes "Name (2)", "Name (3)". */
    fun free(taken: Collection<String>, name: String): String {
        if (name !in taken) return name
        var n = 2
        while ("$name ($n)" in taken) n++
        return "$name ($n)"
    }
}

/** The phone's words for one kind of saved look: "theme" for the glass, "preset" for the lyrics. */
internal class ShelfWords(
    val title: String,
    val saveTitle: String,
    val nameLabel: String,
    val importTitle: String,
    val importBody: String,
    val codeLabel: String,
    val invalid: String,
    val manageBody: String,
) {
    val all: List<String> get() = listOf(title, saveTitle, nameLabel, importTitle, importBody, codeLabel, invalid, manageBody) + SHARED

    companion object {
        const val SAVE = "action_save"
        const val IMPORT = "action_import"
        const val CANCEL = "action_cancel"
        const val DELETE = "action_delete"
        const val CLOSE = "action_close"
        const val SHARE = "fx_share"
        const val MANAGE = "fx_manage_named"
        const val SAVED = "fx_saved_named"
        const val IMPORTED = "fx_imported_named"
        const val PASTE = "fx_paste_from_clipboard"
        val SHARED = listOf(SAVE, IMPORT, CANCEL, DELETE, CLOSE, SHARE, MANAGE, SAVED, IMPORTED, PASTE, K.THEME_CODE_COPIED)

        val GLASS = ShelfWords(
            title = "fx_themes", saveTitle = "fx_save_theme", nameLabel = "fx_theme_name", importTitle = "fx_import_theme",
            importBody = "fx_paste_a_player_glass_theme_code_someone_shared", codeLabel = "fx_theme_code",
            invalid = "fx_invalid_theme_code", manageBody = "fx_share_this_theme_or_remove_it_from_your_list",
        )
        val LYRICS = ShelfWords(
            title = "visualizer_presets", saveTitle = "fx_save_preset", nameLabel = "fx_preset_name", importTitle = "fx_import_preset",
            importBody = "fx_paste_a_preset_code_someone_shared_with_you", codeLabel = "fx_preset_code",
            invalid = "fx_invalid_preset_code", manageBody = "fx_share_this_preset_or_remove_it_from_your_list",
        )

        /**
         * The phone's lines for these that are not here: the subject and the
         * chooser's title of its share sheet. Windows has no such sheet, so
         * "Share" puts the code on the clipboard and says so.
         */
        val LEFT_OUT = setOf("fx_theme_subject", "fx_share_theme", "fx_preset_subject", "fx_share_preset")
    }
}

private sealed interface Open {
    data object Nothing : Open
    data object Save : Open
    data object Import : Open
    data class Manage(val name: String) : Open
}

/**
 * The themes of one part of the look, as the phone's studio has them: the
 * ones it ships, then the listener's own; "Save" keeps the look as it is
 * now under a name, "Import" takes a code someone shared, and a saved one's
 * mark opens "Share" and "Delete".
 *
 * Where the phone opens a dialog, this opens a card in the page under the
 * heading: the page is inside the frame's glass and a dialog over it would
 * be a window of its own. Where the phone opens its share sheet, the code
 * goes to the clipboard. Where the phone shows a toast, the line under the
 * heading says it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.ThemeShelf(
    words: ShelfWords,
    /** The start of every tag here: "visuals" or "lyrics". */
    tag: String,
    builtIn: List<String>,
    saved: List<String>,
    selected: (name: String, saved: Boolean) -> Boolean,
    onApply: (name: String, saved: Boolean) -> Unit,
    onSave: (name: String) -> Unit,
    /** The name the code was kept under, or null where it is no code of this kind. */
    onImport: (code: String) -> String?,
    codeOf: (name: String) -> String?,
    onDelete: (name: String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    var open by remember { mutableStateOf<Open>(Open.Nothing) }
    var said by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    fun show(what: Open) {
        typed = ""
        open = if (open == what) Open.Nothing else what
    }

    Row(Modifier.fillMaxWidth().widthIn(max = 720.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { VisualsSection(str(words.title)) }
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(str(ShelfWords.SAVE), open == Open.Save, "$tag-theme-save") { show(Open.Save) }
            Choice(str(ShelfWords.IMPORT), open == Open.Import, "$tag-theme-import") { show(Open.Import) }
        }
    }
    said?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp).testTag("$tag-theme-said"))
    }

    val savedLine = str(ShelfWords.SAVED, typed.trim())
    val invalidLine = str(words.invalid)
    when (val at = open) {
        Open.Nothing -> Unit
        Open.Save -> Card(str(words.saveTitle), null, "$tag-theme-save-card") {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                label = { Text(str(words.nameLabel)) },
                modifier = Modifier.fillMaxWidth().testTag("$tag-theme-name"),
            )
            Buttons {
                // A blank name saves nothing, as on the phone, where the button is off for it.
                Choice(str(ShelfWords.SAVE), false, "$tag-theme-save-do") {
                    if (typed.isNotBlank()) {
                        onSave(typed.trim())
                        said = savedLine
                        open = Open.Nothing
                    }
                }
                Choice(str(ShelfWords.CANCEL), false, "$tag-theme-cancel") { open = Open.Nothing }
            }
        }
        Open.Import -> Card(str(words.importTitle), str(words.importBody), "$tag-theme-import-card") {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                label = { Text(str(words.codeLabel)) },
                modifier = Modifier.fillMaxWidth().height(140.dp).testTag("$tag-theme-code"),
            )
            val importedWords = str(ShelfWords.IMPORTED, "%s")
            Buttons {
                Choice(str(ShelfWords.PASTE), false, "$tag-theme-paste") { clipboard.getText()?.text?.let { typed = it } }
                Choice(str(ShelfWords.IMPORT), false, "$tag-theme-import-do") {
                    if (typed.isNotBlank()) {
                        val name = onImport(typed)
                        said = if (name != null) importedWords.replace("%s", name) else invalidLine
                        open = Open.Nothing
                    }
                }
                Choice(str(ShelfWords.CANCEL), false, "$tag-theme-cancel") { open = Open.Nothing }
            }
        }
        is Open.Manage -> Card(at.name, str(words.manageBody), "$tag-theme-manage-card") {
            val copied = str(K.THEME_CODE_COPIED, at.name)
            Buttons {
                Choice(str(ShelfWords.SHARE), false, "$tag-theme-share") {
                    codeOf(at.name)?.let {
                        clipboard.setText(AnnotatedString(it))
                        said = copied
                    }
                    open = Open.Nothing
                }
                Choice(str(ShelfWords.DELETE), false, "$tag-theme-delete") {
                    onDelete(at.name)
                    open = Open.Nothing
                }
                Choice(str(ShelfWords.CLOSE), false, "$tag-theme-close") { open = Open.Nothing }
            }
        }
    }

    // Wrapped, not a strip to scroll sideways: a mouse wheel does not scroll sideways.
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (name in builtIn) Choice(name, selected(name, false), "$tag-theme-$name") { onApply(name, false) }
        // The listener's own, after the ones that ship, each with its mark: to share it, or take it off the list.
        for (name in saved) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Choice(name, selected(name, true), "$tag-saved-$name") { onApply(name, true) }
                BarButton(Icons.Rounded.Share, str(ShelfWords.MANAGE, name), tag = "$tag-manage-$name", iconDp = 16) { show(Open.Manage(name)) }
            }
        }
    }
}

@Composable
private fun Card(title: String, body: String?, tag: String, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().widthIn(max = 720.dp).padding(bottom = 12.dp)
            .background(scheme.onSurface.copy(alpha = 0.06f), RoundedCornerShape(14.dp)).padding(14.dp).testTag(tag),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
        if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/** The names of the glass's tint picker's strings, the phone's. */
internal object TintWords {
    const val LABEL = "fx_button_tint"
    const val TITLE = "fx_button_glass_tint"
    const val CUSTOM = "fx_custom"
    const val CURRENT = "current"
    const val HUE = "fx_hue"
    const val SATURATION = "fx_saturation"
    const val BRIGHTNESS = "fx_brightness"
    const val ALBUM = "fx_use_current_album_colour"
    const val SELECT = "action_select"
    val all = listOf(LABEL, TITLE, CUSTOM, CURRENT, HUE, SATURATION, BRIGHTNESS, ALBUM, SELECT, ShelfWords.CANCEL)

    /**
     * The phone's other swatch, "Background", colours its studio's preview.
     * There is no preview here: the window round the page is the glass.
     */
    val LEFT_OUT = setOf("fx_background", "fx_preview_background")
}

/** Hue (0 to 360), saturation and brightness (0 to 1) of an ARGB colour, and back: the phone's picker's three sliders. */
internal object Hsv {
    fun of(argb: Int): FloatArray {
        val hsb = java.awt.Color.RGBtoHSB((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, null)
        return floatArrayOf(hsb[0] * 360f, hsb[1], hsb[2])
    }

    fun argb(hue: Float, saturation: Float, value: Float): Int =
        Color.hsv(hue.coerceIn(0f, 360f) % 360f, saturation.coerceIn(0f, 1f), value.coerceIn(0f, 1f)).toArgb()
}

/**
 * The glass's own tint, as the phone picks it: a swatch that says "Current"
 * while the glass takes the theme's accent (the value 0) and "Custom" for a
 * colour of the listener's, and under it the three sliders of the phone's
 * picker. It is the listener's own: no theme changes it.
 */
@Composable
internal fun TintPicker(tint: Int, accent: Color, onPick: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    // Where the phone's picker starts for a tint that is not set.
    val start = if (tint != 0) Hsv.of(tint) else floatArrayOf(210f, 0.55f, 0.95f)
    var hue by remember(open) { mutableStateOf(start[0]) }
    var saturation by remember(open) { mutableStateOf(start[1]) }
    var value by remember(open) { mutableStateOf(start[2]) }

    ActionSurface(
        onActivate = { open = !open },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.padding(top = 14.dp).testTag("visuals-tint"),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (tint != 0) Color(tint) else accent))
            Spacer(Modifier.width(12.dp))
            Column {
                Text(str(TintWords.LABEL), style = MaterialTheme.typography.bodyLarge, color = scheme.onBackground)
                Text(
                    str(if (tint != 0) TintWords.CUSTOM else TintWords.CURRENT),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("visuals-tint-state"),
                )
            }
        }
    }
    if (!open) return
    Card(str(TintWords.TITLE), null, "visuals-tint-card") {
        Box(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(10.dp)).background(Color(Hsv.argb(hue, saturation, value))).testTag("visuals-tint-preview"))
        for ((label, at, set, key) in listOf(
            Slide(str(TintWords.HUE), hue / 360f, { hue = it * 360f }, "hue"),
            Slide(str(TintWords.SATURATION), saturation, { saturation = it }, "saturation"),
            Slide(str(TintWords.BRIGHTNESS), value, { value = it }, "brightness"),
        )) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = scheme.onBackground, modifier = Modifier.padding(top = 10.dp))
            ShellSlider(value = at, onValueChange = set, keyStep = 0.02f, modifier = Modifier.fillMaxWidth().testTag("visuals-tint-$key"))
        }
        Buttons {
            Choice(str(TintWords.SELECT), false, "visuals-tint-select") {
                onPick(Hsv.argb(hue, saturation, value))
                open = false
            }
            Choice(str(TintWords.ALBUM), false, "visuals-tint-album") {
                onPick(0)
                open = false
            }
            Choice(str(ShelfWords.CANCEL), false, "visuals-tint-cancel") { open = false }
        }
    }
}

private data class Slide(val label: String, val at: Float, val set: (Float) -> Unit, val key: String)
