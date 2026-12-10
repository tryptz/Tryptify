package tf.monochrome.android.ui.settings.fonts

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tf.monochrome.android.R
import tf.monochrome.android.data.fonts.GoogleFont
import tf.monochrome.android.data.fonts.GoogleFontCategory
import tf.monochrome.android.ui.components.SearchOverlay
import tf.monochrome.android.ui.eq.AlphabeticalIndexSidebar
import tf.monochrome.android.ui.eq.HeadphoneSearch
import tf.monochrome.android.ui.mixer.GlassChoiceChip
import tf.monochrome.android.ui.theme.FontFamilies
import tf.monochrome.android.ui.theme.MonoDimens

/**
 * Full-screen Google Fonts browser, from the Fonts page's "+ Google Fonts".
 *
 * Laid out as the headphone list is, on purpose (`HeadphoneSelectScreen`): a
 * header with the count, Refresh and Close; a row of category chips; the app's
 * search bar floating over the list, with the headphone list's forgiving
 * search ([HeadphoneSearch]); the families A to Z under sticky letters, with
 * the A–Z sidebar. Each family's name is drawn in that family, from a
 * preview of its name's letters alone ([rememberGooglePreview]). A tap
 * downloads the family whole into the font library
 * ([FontBrowserViewModel.getGoogleFont]) and the browser stays open: the row
 * turns "In library", and the page previews the last one picked, with its Use
 * button, once the browser is closed. A family already in the library is
 * marked and only previewed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GoogleFontsScreen(
    viewModel: FontBrowserViewModel,
    onDismiss: () -> Unit,
) {
    val state by viewModel.google.collectAsStateWithLifecycle()
    val imported by viewModel.imported.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<GoogleFontCategory?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { viewModel.loadGoogleFonts() }
    // The previews this screen has read, kept while it is open: a row
    // scrolled away and back is not read again.
    val previews = remember { recentPreviews<FontFamily>(PREVIEWS_KEPT) }

    // By the family the files name as well as the listed name (importedFamily).
    val inLibrary = remember(imported) {
        imported.filter { it.usable }
            .flatMap { listOf(FontFamilies.key(it.family), FontFamilies.key(it.name)) }
            .toSet()
    }
    // Each family's name prepared for the search once per list, not per
    // keystroke: there are some two thousand of them.
    data class Searchable(val font: GoogleFont, val name: HeadphoneSearch.Entry)

    val searchable = remember(state.fonts) {
        state.fonts.map { Searchable(it, HeadphoneSearch.entry(it.family)) }
    }
    val categories = remember(state.fonts) {
        GoogleFontCategory.entries.filter { c -> state.fonts.any { it.category == c } }
    }
    val rows = remember(searchable, query, category) {
        HeadphoneSearch.filter(
            items = searchable.filter { category == null || it.font.category == category },
            text = query,
            name = { it.name },
        ).map { it.font }
    }
    val grouped = remember(rows) {
        rows.groupBy {
            val first = it.family.firstOrNull()?.uppercaseChar() ?: '#'
            if (first in 'A'..'Z') first else '#'
        }.toSortedMap()
    }

    data class ListEntry(val letter: Char? = null, val font: GoogleFont? = null)

    val flatList = remember(grouped) {
        buildList {
            grouped.forEach { (letter, group) ->
                add(ListEntry(letter = letter))
                group.forEach { add(ListEntry(font = it)) }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = MonoDimens.cardAlpha)),
    ) {
        // ─── Header ───
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.fonts_google_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = category?.let { stringResource(it.label()) } ?: stringResource(R.string.fonts_google_all),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                pluralStringResource(R.plurals.fonts_google_count, rows.size, rows.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp),
            )
            IconButton(onClick = { viewModel.loadGoogleFonts(refresh = true) }, enabled = !state.loading) {
                Icon(Icons.Default.Refresh, stringResource(R.string.action_refresh), modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, stringResource(R.string.action_close), modifier = Modifier.size(20.dp))
            }
        }

        // ─── Category filter (horizontally scrollable chips) ───
        if (categories.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "cat_all") {
                    GlassChoiceChip(
                        label = stringResource(R.string.fonts_google_all),
                        selected = category == null,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = { category = null },
                    )
                }
                items(count = categories.size, key = { i -> "cat_${categories[i].name}" }) { i ->
                    val c = categories[i]
                    GlassChoiceChip(
                        label = stringResource(c.label()),
                        selected = category == c,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = { category = if (category == c) null else c },
                    )
                }
            }
        }

        // ─── Search bar, floating over the families ───
        //
        // Permanent, as on the headphone list: the list takes the bar's height
        // as content padding, so it starts below the glass and scrolls under it.
        SearchOverlay(
            open = true,
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(R.string.fonts_google_search),
            onClose = null,
            modifier = Modifier.weight(1f),
            // Arriving here is not a request to type: the chips and the A–Z
            // list are how most fonts are found.
            autoFocus = false,
        ) { searchTopInset ->
            Column(modifier = Modifier.fillMaxSize()) {
                val notice = noticeText(state.error, state.offline)
                val listTopInset = if (notice == null) searchTopInset else 0.dp

                // ─── Error, or the saved list shown offline ───
                if (notice != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = searchTopInset)
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .background(
                                if (state.error != null) MaterialTheme.colorScheme.errorContainer
                                else MaterialTheme.colorScheme.secondaryContainer,
                                RoundedCornerShape(8.dp),
                            )
                            .padding(12.dp),
                    ) {
                        Text(
                            notice,
                            color = if (state.error != null) MaterialTheme.colorScheme.onErrorContainer
                            else MaterialTheme.colorScheme.onSecondaryContainer,
                            fontSize = 12.sp,
                        )
                    }
                }

                // ─── Content: list + A–Z sidebar ───
                if (state.loading && state.fonts.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(top = listTopInset),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.fonts_google_loading),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else if (rows.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(top = listTopInset),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.fonts.isNotEmpty()) {
                            Text(
                                stringResource(R.string.fonts_google_no_match),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentPadding = PaddingValues(top = listTopInset),
                        ) {
                            flatList.forEach { entry ->
                                val letter = entry.letter
                                val font = entry.font
                                if (letter != null) {
                                    stickyHeader(key = "header_$letter") {
                                        Text(
                                            letter.toString(),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(MaterialTheme.colorScheme.surface.copy(alpha = MonoDimens.cardAlpha))
                                                .padding(horizontal = 16.dp, vertical = 6.dp),
                                        )
                                    }
                                } else if (font != null) {
                                    item(key = "f_${font.id}") {
                                        val download = state.downloading
                                        GoogleFontRow(
                                            font = font,
                                            family = rememberGooglePreview(viewModel, font, previews, state.previewRound),
                                            inLibrary = FontFamilies.key(font.family) in inLibrary || builtInKeyFor(font.family) != null,
                                            progress = download?.takeIf { it.id == font.id }?.let { it.done to it.total },
                                            enabled = download == null,
                                            onClick = { viewModel.getGoogleFont(font) },
                                        )
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                        )
                                    }
                                }
                            }
                        }

                        AlphabeticalIndexSidebar(
                            availableLetters = grouped.keys,
                            onLetterClicked = { letter ->
                                scope.launch {
                                    val index = flatList.indexOfFirst { it.letter == letter }
                                    if (index >= 0) listState.animateScrollToItem(index)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** One family: its name, its kind and how many styles, and In library, a progress ring or the arrow. */
@Composable
private fun GoogleFontRow(
    font: GoogleFont,
    /** The family's own letters for its name; null until its preview is read, or when it has none. */
    family: FontFamily?,
    inLibrary: Boolean,
    /** Files landed and files in all, while this family downloads. */
    progress: Pair<Int, Int>?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Default.FontDownload,
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = scheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            // A fixed height, so a row keeps its place when its font arrives:
            // a display face's tall letters may reach past it, never move the list.
            Box(modifier = Modifier.height(30.dp), contentAlignment = Alignment.CenterStart) {
                Text(
                    font.family,
                    style = if (family != null) {
                        // The preview holds one weight; a bolder one would be faked.
                        MaterialTheme.typography.titleLarge.copy(fontFamily = family, fontWeight = FontWeight.Normal)
                    } else {
                        MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = if (progress != null) {
                    stringResource(R.string.fonts_google_downloading, progress.first, progress.second)
                } else {
                    stringResource(font.category.label()) + " · " +
                        pluralStringResource(R.plurals.fonts_google_styles, font.styles, font.styles)
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            progress != null -> if (progress.second > 0) {
                CircularProgressIndicator(
                    progress = { progress.first.toFloat() / progress.second },
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            inLibrary -> Text(
                stringResource(R.string.fonts_google_in_library),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onPrimary,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(scheme.primary)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
            else -> Text(">", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
        }
    }
}

/**
 * [font]'s row's family: its name-only preview, read off the main thread and
 * preloaded there, so the frame that draws it only draws (the Fonts page's own
 * rule). Null meanwhile and when there is none; the row is then in the theme's
 * font. Leaving the screen cancels a fetch still running. A new [round] (a
 * Refresh) asks again for one that could not be had.
 */
@Composable
private fun rememberGooglePreview(
    viewModel: FontBrowserViewModel,
    font: GoogleFont,
    cache: MutableMap<String, FontFamily>,
    round: Int,
): FontFamily? {
    val resolver = LocalFontFamilyResolver.current
    val family by produceState(cache[font.id], font.id, round) {
        if (value != null) return@produceState
        val file = viewModel.googlePreview(font) ?: return@produceState
        val loaded = withContext(Dispatchers.IO) {
            val candidate = FontFamily(Font(file))
            runCatching { resolver.preload(candidate) }.map { candidate }.getOrNull()
        }
        if (loaded == null) {
            viewModel.forgetGooglePreview(font)
            return@produceState
        }
        cache[font.id] = loaded
        value = loaded
    }
    return family
}

/**
 * How many previews the browser keeps read. Each is a font Android holds
 * open, and the list is some 1,800 families long: kept without a bound, a
 * scroll to the end held every one of them until the browser closed. The rows
 * on screen keep their own; one let go here is read again from its file.
 */
private const val PREVIEWS_KEPT = 200

/** A map of the [max] previews most lately shown, for the one thread that draws. */
internal fun <V> recentPreviews(max: Int): MutableMap<String, V> =
    object : LinkedHashMap<String, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean = size > max
    }

/** The line over the list: what went wrong, or that the list is a saved copy; null for none. */
@Composable
private fun noticeText(error: GoogleFontsError?, offline: Boolean): String? = when (error) {
    GoogleFontsError.List -> stringResource(R.string.fonts_google_err_list)
    is GoogleFontsError.Download -> stringResource(R.string.fonts_google_err_download, error.family)
    null -> if (offline) stringResource(R.string.fonts_google_offline) else null
}

private fun GoogleFontCategory.label(): Int = when (this) {
    GoogleFontCategory.SANS_SERIF -> R.string.fonts_google_sans_serif
    GoogleFontCategory.SERIF -> R.string.fonts_google_serif
    GoogleFontCategory.DISPLAY -> R.string.fonts_google_display
    GoogleFontCategory.HANDWRITING -> R.string.fonts_google_handwriting
    GoogleFontCategory.MONOSPACE -> R.string.fonts_google_monospace
    GoogleFontCategory.OTHER -> R.string.fonts_google_other
}
