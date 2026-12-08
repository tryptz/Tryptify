package tf.monochrome.android.ui.settings.fonts

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import tf.monochrome.android.ui.components.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tf.monochrome.android.R
import tf.monochrome.android.data.fonts.FontImportReport
import tf.monochrome.android.data.fonts.FontSkipReason
import tf.monochrome.android.data.fonts.ImportedFont
import tf.monochrome.android.domain.model.TypeStyleOverride
import tf.monochrome.android.ui.components.GlassPanel
import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.navigation.LocalBottomChromeInset
import tf.monochrome.android.ui.navigation.LocalMiniPlayerGlass
import tf.monochrome.android.ui.settings.LocalSettingsSearchInset
import tf.monochrome.android.ui.theme.BundledFonts
import tf.monochrome.android.ui.theme.InterFontFamily
import tf.monochrome.android.ui.theme.loadAppFontFamily
import tf.monochrome.android.ui.theme.loadSampleFontFamily

/** One entry in the browser: the default, a font that ships, or an import. */
internal data class FontChoice(
    val key: String,
    val name: String,
    val note: String?,
    val origin: Origin,
    val imported: ImportedFont? = null,
) {
    enum class Origin { DEFAULT, INCLUDED, IMPORTED }

    val usable: Boolean get() = imported?.usable ?: true
}

/**
 * Settings › Fonts: the font the app is drawn in, its size and letter width,
 * and the typography table, condensed so the whole page reads in a few
 * screens rather than a long scroll of large cards.
 *
 * Top to bottom: the font being tried, in a single row with its Use button;
 * the text panel, the size steps and the Width slider; the fonts as chips in
 * their own letters (a tap tries one, holding an imported one deletes it,
 * "+ Import" adds more); and the typography table, every style edited in its
 * own row. A page of the Settings pager, under its own chip, so it has no bar
 * of its own.
 *
 * Its glass is the app's, not this screen's: the panels are [GlassPanel]s cut
 * from the UI panels material that Visual Studio tunes ([LocalMiniPlayerGlass]),
 * and "Remove liquid glass" flattens them like everywhere else. The panels
 * frost a backdrop drawn for them underneath — the screen's own source, as a
 * sibling, never the app-wide one they are drawn inside.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun FontBrowserPage(
    viewModel: FontBrowserViewModel = hiltViewModel(),
    /** The app's text size, in the text panel: Settings' own state, so passed in. */
    fontSize: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val activeKey by viewModel.activeKey.collectAsStateWithLifecycle()
    val previewKey by viewModel.previewKey.collectAsStateWithLifecycle()
    val imported by viewModel.imported.collectAsStateWithLifecycle()
    val importing by viewModel.importing.collectAsStateWithLifecycle()
    val report by viewModel.report.collectAsStateWithLifecycle()
    val pendingDelete by viewModel.pendingDelete.collectAsStateWithLifecycle()
    val typography by viewModel.typography.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.import(uris)
    }
    val launchPicker = { picker.launch(FONT_MIME_TYPES) }
    var showGoogleFonts by remember { mutableStateOf(false) }

    val defaultNote = stringResource(R.string.settings_the_default_neutral_ui_grotesque)
    val choices = remember(imported, defaultNote) {
        buildList {
            add(FontChoice(DEFAULT_FONT_KEY, "Inter", defaultNote, FontChoice.Origin.DEFAULT))
            BundledFonts.ALL.forEach { font ->
                add(FontChoice(BundledFonts.idOf(font), font.displayName, font.note, FontChoice.Origin.INCLUDED))
            }
            imported.forEach { font ->
                add(FontChoice(font.id, font.name, null, FontChoice.Origin.IMPORTED, font))
            }
        }
    }
    val previewChoice = choices.firstOrNull { it.key == previewKey } ?: choices.first()
    // What the page has loaded, kept while it is open: a chip scrolled out of
    // the list and back is not read again.
    val loadedFonts = remember { HashMap<String, FontFamily>() }
    val previewFamily = rememberFontFamily(context, previewChoice, loadedFonts)
    val mainFont = choices.firstOrNull { it.key == activeKey } ?: choices.first()

    pendingDelete?.let { font ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text(stringResource(R.string.fonts_delete_title, font.name)) },
            text = { Text(stringResource(R.string.fonts_delete_body)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelDelete) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    if (showGoogleFonts) {
        // Full screen, as the equalizer opens the headphone list.
        AlertDialog(
            onDismissRequest = { showGoogleFonts = false },
            modifier = Modifier.fillMaxSize().background(Color.Transparent),
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnBackPress = true,
                dismissOnClickOutside = true,
            ),
            content = {
                GoogleFontsScreen(viewModel = viewModel, onDismiss = { showGoogleFonts = false })
            },
        )
    }

    val haze = rememberHazeState()
    val panel: @Composable (@Composable () -> Unit) -> Unit = { content ->
        GlassPanel(
            hazeState = haze,
            glass = LocalMiniPlayerGlass.current,
            avoidNavigationBar = false,
            // In a scrolling list: a swipe on the pane scrolls it.
            blockTouchesBelow = false,
        ) { content() }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        FontBackdrop(
            family = previewFamily,
            modifier = Modifier.fillMaxSize().hazeSource(haze),
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            // The settings search bar floats over the pager; its height
            // comes down as top padding so the first panel starts clear of it.
            contentPadding = PaddingValues(
                top = LocalSettingsSearchInset.current,
                bottom = 96.dp + LocalBottomChromeInset.current,
            ),
        ) {
            item(key = "preview") {
                panel {
                    PreviewRow(
                        choice = previewChoice,
                        family = previewFamily,
                        inUse = previewChoice.key == activeKey,
                        onApply = viewModel::apply,
                    )
                }
            }
            item(key = "text") {
                panel {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        fontSize()
                        WidthRow(percent = typography.widthPercent, onCommit = viewModel::setTypographyWidth)
                    }
                }
            }
            item(key = "fonts") {
                FontGrid(
                    choices = choices,
                    loadedFonts = loadedFonts,
                    previewKey = previewKey,
                    activeKey = activeKey,
                    importing = importing,
                    onPreview = viewModel::preview,
                    onDelete = viewModel::requestDelete,
                    onImport = launchPicker,
                    onGoogleFonts = { showGoogleFonts = true },
                )
            }
            report?.let { r ->
                item(key = "report") {
                    panel { ImportReport(r, onDismiss = viewModel::dismissReport) }
                }
            }
            item(key = "typography") {
                panel {
                    TypographyTable(
                        settings = typography,
                        fonts = choices,
                        mainFont = mainFont,
                        onChange = viewModel::setTypographyStyle,
                        onResetAll = viewModel::resetTypography,
                    )
                }
            }
        }
    }
}

/** The font being tried, as one row: a sample in it, its name, and Use (or In use). */
@Composable
private fun PreviewRow(choice: FontChoice, family: FontFamily?, inUse: Boolean, onApply: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.fonts_preview_track),
                style = MaterialTheme.typography.bodyLarge.inFamily(family),
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${stringResource(R.string.fonts_preview_artist)} · ${choice.name}",
                style = MaterialTheme.typography.bodyMedium.inFamily(family),
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (inUse) {
            InUseBadge()
        } else {
            FilledTonalButton(
                onClick = onApply,
                contentPadding = PaddingValues(horizontal = 14.dp),
                modifier = Modifier.heightIn(min = 36.dp),
            ) { Text(stringResource(R.string.typo_use_short)) }
        }
    }
}

/**
 * The page's Width: how wide every style's letters are drawn, 70% (condensed)
 * to 130% (wide), unless a style in the table says otherwise. A font with a
 * width axis draws it itself; any other is squeezed (loadWidthFont).
 */
@Composable
private fun WidthRow(percent: Int, onCommit: (Int) -> Unit) {
    var draft by remember(percent) { mutableFloatStateOf(percent.toFloat()) }
    val steps = (TypeStyleOverride.MAX_WIDTH - TypeStyleOverride.MIN_WIDTH) / TypeStyleOverride.WIDTH_STEP - 1
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.typo_width), style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(64.dp))
        Column(modifier = Modifier.weight(1f)) {
            Slider(
                value = draft,
                onValueChange = { draft = it },
                // Written when the finger lifts: every screen re-lays its text.
                onValueChangeFinished = { onCommit(draft.roundToInt()) },
                valueRange = TypeStyleOverride.MIN_WIDTH.toFloat()..TypeStyleOverride.MAX_WIDTH.toFloat(),
                steps = steps,
                modifier = Modifier.height(32.dp),
            )
            Row {
                listOf(R.string.typo_condensed, R.string.typo_normal, R.string.typo_wide).forEachIndexed { i, label ->
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = when (i) { 0 -> TextAlign.Start; 1 -> TextAlign.Center; else -> TextAlign.End },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Text(
            "${TypeStyleOverride.clampWidth(draft.roundToInt())}%",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            modifier = Modifier.width(44.dp),
        )
    }
}

/**
 * The fonts as a grid, in two sections: Built in (the default, then the rest
 * A to Z) and Your fonts (imports and Google Fonts downloads, A to Z, held to
 * delete), with Import and Google Fonts under them. Two equal columns of
 * tiles of one height, each name in its own letters at one size and cut with
 * an ellipsis, so the page reads in rows: as a flow of chips each sized by its
 * own font, a wide face took a whole line and a small one shrank to a sliver
 * (the owner's screenshot of 2026-12-04, "chaotic"). A tap tries a font in
 * the row above; the one in use carries a check.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FontGrid(
    choices: List<FontChoice>,
    loadedFonts: MutableMap<String, FontFamily>,
    previewKey: String,
    activeKey: String,
    importing: Boolean,
    onPreview: (String) -> Unit,
    onDelete: (ImportedFont) -> Unit,
    onImport: () -> Unit,
    onGoogleFonts: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val builtIn = remember(choices) {
        choices.filter { it.origin == FontChoice.Origin.DEFAULT } +
            choices.filter { it.origin == FontChoice.Origin.INCLUDED }.sortedBy { it.name.lowercase() }
    }
    val yours = remember(choices) { choices.filter { it.origin == FontChoice.Origin.IMPORTED } }

    @Composable
    fun Section(title: String, hint: String?, fonts: List<FontChoice>) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = scheme.primary,
            modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = if (hint == null) 6.dp else 0.dp),
        )
        if (hint != null) {
            Text(
                hint,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
        fonts.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                pair.forEach { choice ->
                    FontTile(
                        choice = choice,
                        family = rememberFontFamily(context, choice, loadedFonts, TILE_WEIGHT),
                        selected = choice.key == previewKey,
                        inUse = choice.key == activeKey,
                        onClick = { onPreview(choice.key) },
                        onLongClick = choice.imported?.let { font -> { onDelete(font) } },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }

    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Section(stringResource(R.string.fonts_section_built_in), null, builtIn)
        if (yours.isNotEmpty()) {
            Section(stringResource(R.string.fonts_section_yours), stringResource(R.string.typo_hold_to_delete), yours)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            AddButton(
                if (importing) stringResource(R.string.fonts_checking) else "+ " + stringResource(R.string.fonts_import),
                enabled = !importing,
                onClick = onImport,
                modifier = Modifier.weight(1f),
            )
            AddButton(
                "+ " + stringResource(R.string.fonts_google_title),
                enabled = !importing,
                onClick = onGoogleFonts,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The one weight a tile is drawn at, so every font is read once for the grid. */
private val TILE_WEIGHT = FontWeight.Medium

/** The grid's tiles are this tall, whatever the font: a row of them lines up. */
private val TILE_HEIGHT = 44.dp

/** One font in the grid: its name in its own letters, a check when it is the one in use. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FontTile(
    choice: FontChoice,
    family: FontFamily?,
    selected: Boolean,
    inUse: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val ink = when {
        !choice.usable -> scheme.error
        selected -> scheme.onPrimary
        else -> scheme.onSurface
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(TILE_HEIGHT)
            .clip(shape)
            .then(
                if (selected) Modifier.background(scheme.primary)
                else Modifier.materialSurface(shape = shape).border(1.dp, scheme.outlineVariant, shape),
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = choice.imported?.let { stringResource(R.string.settings_delete_font, choice.name) },
            )
            .padding(horizontal = 12.dp),
    ) {
        Text(
            choice.name,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = TILE_WEIGHT).inFamily(family),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (inUse) {
            // In the theme's font: a check in a display face can be anything.
            Text(" ✓", style = MaterialTheme.typography.labelLarge, color = ink)
        }
    }
}

/** Import and Google Fonts, under the grid: outlined, half the width each. */
@Composable
private fun AddButton(label: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(TILE_HEIGHT)
            .clip(shape)
            .border(1.dp, scheme.primary, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = scheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The family a choice is drawn in: the whole family, or with [weight] only the
 * one weight a sample of it needs. An import that cannot be read is drawn in
 * the default rather than handed to the renderer, which would fail on it.
 *
 * Read off the main thread, file and all, and null until then: the caller
 * draws in the theme's font meanwhile. A page of every font used to read each
 * one in the frame that first drew it, and an imported one's whole library
 * beside it to find its family, so a long list of fonts froze the app.
 * [cache] keeps what the page has read.
 */
@Composable
internal fun rememberFontFamily(
    context: android.content.Context,
    choice: FontChoice,
    cache: MutableMap<String, FontFamily>,
    weight: FontWeight? = null,
): FontFamily? {
    if (choice.origin == FontChoice.Origin.DEFAULT || !choice.usable) return InterFontFamily
    val key = "${choice.key}@${weight?.weight ?: 0}"
    val resolver = LocalFontFamilyResolver.current
    val family by produceState(cache[key], key) {
        if (value != null) return@produceState
        val loaded = withContext(Dispatchers.IO) {
            val family = (if (weight == null) loadAppFontFamily(context, choice.key) else loadSampleFontFamily(context, choice.key, weight))
                ?: InterFontFamily
            // The files are read here, so the frame that draws them only draws.
            runCatching { resolver.preload(family) }
            family
        }
        cache[key] = loaded
        value = loaded
    }
    return family
}

/** This style in [family], or as it is while there is none yet. */
private fun TextStyle.inFamily(family: FontFamily?): TextStyle = if (family == null) this else copy(fontFamily = family)

/**
 * What the glass frosts: two soft fields of the theme's own colours and the
 * previewed font's letters, oversized. It changes with the preview, so the
 * panes over it shift as fonts are tried.
 */
@Composable
private fun FontBackdrop(family: FontFamily?, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier = modifier.background(scheme.background)) {
        Box(
            modifier = Modifier
                .offset(x = (-60).dp, y = 40.dp)
                .size(340.dp)
                .background(Brush.radialGradient(listOf(scheme.primary.copy(alpha = 0.30f), Color.Transparent)), CircleShape),
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .offset(x = 80.dp)
                .size(360.dp)
                .background(Brush.radialGradient(listOf(scheme.tertiary.copy(alpha = 0.26f), Color.Transparent)), CircleShape),
        )
        Text(
            text = "Aa",
            fontFamily = family,
            fontWeight = FontWeight.Bold,
            fontSize = 260.sp,
            color = scheme.onBackground.copy(alpha = 0.07f),
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 40.dp, y = 60.dp)
                .rotate(-8f),
        )
    }
}

@Composable
private fun InUseBadge() {
    Text(
        text = stringResource(R.string.fonts_in_use),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** What the last import did: the fonts it added and each file it turned away, and why. */
@Composable
private fun ImportReport(r: FontImportReport, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (r.added.isNotEmpty()) {
            Text(
                text = stringResource(R.string.fonts_added, r.added.joinToString(", ") { it.name }),
                style = type.bodyMedium,
                color = scheme.onSurface,
            )
        }
        r.skipped.forEach { skip ->
            Text(
                text = when (skip.reason) {
                    FontSkipReason.NOT_A_FONT -> stringResource(R.string.fonts_skip_not_a_font, skip.file)
                    FontSkipReason.WEB_FONT -> stringResource(R.string.fonts_skip_web_font, skip.file)
                    FontSkipReason.TYPE1 -> stringResource(R.string.fonts_skip_type1, skip.file)
                    FontSkipReason.EMPTY -> stringResource(R.string.fonts_skip_empty, skip.file)
                    FontSkipReason.TOO_LARGE -> stringResource(R.string.fonts_skip_too_large, skip.file)
                    FontSkipReason.ALREADY_THERE ->
                        stringResource(R.string.fonts_skip_duplicate, skip.file, skip.existing.orEmpty())
                    FontSkipReason.UNREADABLE -> stringResource(R.string.fonts_skip_unreadable, skip.file)
                },
                style = type.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.action_dismiss))
        }
    }
}

/**
 * What the picker offers. File managers label fonts inconsistently — some as
 * font/ttf, some as an application type, many as plain octet-stream — so the
 * list is wide, and the inspector is what actually decides.
 */
private val FONT_MIME_TYPES = arrayOf(
    "font/ttf", "font/otf", "font/sfnt", "font/collection",
    "application/x-font-ttf", "application/x-font-otf", "application/font-sfnt",
    "application/vnd.ms-opentype", "application/octet-stream",
)
