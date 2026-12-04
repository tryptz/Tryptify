package tf.tryptify.desktop.pages

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.settings.fonts.GoogleFontsBrowser
import tf.monochrome.android.ui.settings.fonts.GoogleFontsWords
import tf.monochrome.android.ui.theme.MonoDimens
import tf.tryptify.desktop.shell.DesktopSettings
import tf.tryptify.desktop.shell.InterFamily
import tf.tryptify.desktop.shell.LocalPageInsets
import tf.tryptify.desktop.shell.OrbitronFamily
import tf.tryptify.desktop.shell.ShellLayout
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.googleFamily
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.str

/**
 * Settings › Fonts: the window's font. Orbitron (a new install's, the
 * owner's) and Inter (the phone's own) are here already; any Google Fonts
 * family can be searched for and downloaded, and used once it is here. The
 * owner's type table is laid over whichever is chosen.
 *
 * One list under one floating search bar, the phone's Google Fonts browser
 * (`shared/`), with the window's own fonts at its head.
 */
@Composable
internal fun FontsPage(state: ShellState, layout: ShellLayout) {
    val insets = LocalPageInsets.current
    val pad = layout.pagePaddingDp.dp
    val key = state.fontKey
    val google = key.takeIf { it.startsWith(DesktopSettings.GOOGLE_FONT) }?.removePrefix(DesktopSettings.GOOGLE_FONT)
    val words = googleFontsWords()
    val yours = str(K.GF_YOURS)
    val builtIn = str(K.GF_BUILT_IN)
    val inUse = str(K.FONTS_IN_USE)
    val use = str(K.GF_USE)
    val title = str(K.GF_TITLE)
    GoogleFontsBrowser(
        state = state.googleFonts,
        words = words,
        inUseId = google,
        onUse = { state.chooseFont(DesktopSettings.GOOGLE_FONT + it.id) },
        familyOf = ::googleFamily,
        contentPadding = PaddingValues(horizontal = pad),
        topPadding = insets.calculateTopPadding(),
        bottomPadding = insets.calculateBottomPadding(),
        barModifier = Modifier.padding(horizontal = (pad - 4.dp).coerceAtLeast(0.dp)),
        header = {
            item(key = "yours") { Heading(yours, Modifier.padding(horizontal = pad)) }
            for ((fontKey, name, family) in listOf(
                Triple(DesktopSettings.FONT_ORBITRON, "Orbitron", OrbitronFamily),
                Triple(DesktopSettings.FONT_INTER, "Inter", InterFamily),
            )) {
                item(key = "font-$fontKey") {
                    BuiltInRow(
                        name = name,
                        family = family,
                        details = builtIn,
                        chosen = key == fontKey || (fontKey == DesktopSettings.FONT_ORBITRON && google != null && state.googleFont == null),
                        inUse = inUse,
                        use = use,
                        tag = fontKey,
                        onUse = { state.chooseFont(fontKey) },
                        modifier = Modifier.padding(horizontal = pad),
                    )
                }
            }
            item(key = "google") { Heading(title, Modifier.padding(horizontal = pad).padding(top = 12.dp)) }
        },
    )
}

@Composable
private fun googleFontsWords() = GoogleFontsWords(
    search = str(K.GF_SEARCH),
    all = str(K.FONTS_ALL),
    categories = mapOf(
        "sans-serif" to str(K.GF_CAT_SANS_SERIF),
        "serif" to str(K.GF_CAT_SERIF),
        "display" to str(K.GF_CAT_DISPLAY),
        "handwriting" to str(K.GF_CAT_HANDWRITING),
        "monospace" to str(K.GF_CAT_MONOSPACE),
    ),
    download = str(K.DOWNLOAD),
    downloading = str(K.GF_DOWNLOADING),
    use = str(K.GF_USE),
    inUse = str(K.FONTS_IN_USE),
    delete = str(K.DELETE),
    retry = str(K.RETRY),
    downloadFailed = str(K.GF_FAILED),
    loading = str(K.GF_LOADING),
    offline = str(K.GF_OFFLINE),
    more = str(K.GF_MORE),
    noMatch = str(K.GF_NO_MATCH),
    capitalsOnly = str(K.GF_CAPITALS),
    credit = str(K.GF_CREDIT),
    weights = weightsWord(),
)

@Composable
private fun weightsWord(): (Int) -> String {
    // The table is read here: the lambda is called while the list is drawn.
    val strings = LocalStrings.current
    return { n -> strings.format(K.GF_WEIGHTS, n) }
}

@Composable
private fun Heading(text: String, modifier: Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = modifier.padding(top = 4.dp, bottom = 4.dp),
    )
}

/** One of the window's own fonts, its name in its own letters, as a Google family's row is drawn. */
@Composable
private fun BuiltInRow(
    name: String,
    family: FontFamily,
    details: String,
    chosen: Boolean,
    inUse: String,
    use: String,
    tag: String,
    onUse: () -> Unit,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .height(MonoDimens.listRowHeight)
            .materialSurface(shape = MonoDimens.shapeMd)
            .testTag("font-$tag")
            .padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = family),
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(details, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        if (chosen) {
            Text(
                inUse,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp).testTag("font-in-use-$tag"),
            )
        } else {
            FilledTonalButton(onClick = onUse, modifier = Modifier.testTag("use-$tag")) { Text(use) }
        }
    }
}
