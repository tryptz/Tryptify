package tf.monochrome.android.ui.settings.fonts

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tf.monochrome.android.data.fonts.DownloadedFont
import tf.monochrome.android.data.fonts.GoogleFont
import tf.monochrome.android.data.fonts.GoogleFonts
import tf.monochrome.android.ui.components.SearchOverlay
import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.theme.MonoDimens
import java.io.File

/**
 * Where downloaded Google Fonts are kept. Windows keeps them in a folder of
 * their own ([FolderGoogleFontsStore]); the phone keeps them with the fonts
 * it imports, so they are chips on its Fonts page like any other.
 */
interface GoogleFontsStore {
    suspend fun catalog(): List<GoogleFont>
    suspend fun downloaded(): List<DownloadedFont>
    suspend fun download(font: GoogleFont): DownloadedFont
    suspend fun delete(id: String)
}

/** [GoogleFonts] over a folder, off the main thread. */
class FolderGoogleFontsStore(
    private val root: () -> File,
    private val fetch: (String, Int) -> ByteArray = GoogleFonts::httpGet,
) : GoogleFontsStore {
    override suspend fun catalog(): List<GoogleFont> = withContext(Dispatchers.IO) { GoogleFonts.catalog(fetch) }
    override suspend fun downloaded(): List<DownloadedFont> = withContext(Dispatchers.IO) { GoogleFonts.downloaded(root()) }
    override suspend fun download(font: GoogleFont): DownloadedFont = withContext(Dispatchers.IO) { GoogleFonts.download(font, root(), fetch) }
    override suspend fun delete(id: String) = withContext(Dispatchers.IO) { GoogleFonts.delete(root(), id) }
}

/**
 * The browser's state: the catalogue (read once, when the browser is first
 * shown), what is typed and which category is picked, and the families on
 * this device. A download runs in [scope], so it carries on when the page
 * is left; one that fails is marked and can be tried again.
 */
@Stable
class GoogleFontsState(private val store: GoogleFontsStore, private val scope: CoroutineScope) {

    var catalog: List<GoogleFont>? by mutableStateOf(null)
        private set

    /** The catalogue could not be had (no network, the helper down). */
    var catalogFailed: Boolean by mutableStateOf(false)
        private set

    var downloaded: List<DownloadedFont> by mutableStateOf(emptyList())
        private set

    /** Families being downloaded, and those whose last download failed, by id. */
    var busy: Set<String> by mutableStateOf(emptySet())
        private set
    var failed: Set<String> by mutableStateOf(emptySet())
        private set

    var query: String by mutableStateOf("")
        private set

    /** One of [GoogleFonts.CATEGORIES], or null for all. */
    var category: String? by mutableStateOf(null)
        private set

    /** How many results are listed: a page more each time "Show more" is pressed. */
    var shown: Int by mutableStateOf(PAGE)
        private set

    /** What is listed: the catalogue as searched, before [shown] is applied. */
    val results: List<GoogleFont> by derivedStateOf {
        catalog?.let { GoogleFonts.search(it, query, category) }.orEmpty()
    }

    private var catalogJob: Job? = null

    fun search(text: String) {
        query = text
        shown = PAGE
    }

    fun pick(category: String?) {
        this.category = category
        shown = PAGE
    }

    fun showMore() {
        shown += PAGE
    }

    /** Reads what is on the device, and the catalogue unless it is here or on its way. */
    fun start() {
        refresh()
        loadCatalog()
    }

    fun loadCatalog() {
        if (catalog != null || catalogJob?.isActive == true) return
        catalogFailed = false
        catalogJob = scope.launch {
            try {
                catalog = store.catalog()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                catalogFailed = true
            }
        }
    }

    fun refresh() {
        scope.launch {
            downloaded = try {
                store.downloaded()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                downloaded
            }
        }
    }

    fun download(font: GoogleFont) {
        if (font.id in busy) return
        busy = busy + font.id
        failed = failed - font.id
        scope.launch {
            try {
                val got = store.download(font)
                downloaded = (downloaded.filter { it.id != got.id } + got).sortedBy { it.family.lowercase() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = failed + font.id
            } finally {
                busy = busy - font.id
            }
        }
    }

    fun delete(id: String) {
        scope.launch {
            try {
                store.delete(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            downloaded = try {
                store.downloaded()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                downloaded.filter { it.id != id }
            }
        }
    }

    fun downloadedOf(id: String): DownloadedFont? = downloaded.firstOrNull { it.id == id }

    companion object {
        const val PAGE = 40
    }
}

/** What the browser says: each build passes its own words, in its own language. */
class GoogleFontsWords(
    val search: String,
    val all: String,
    /** Each of [GoogleFonts.CATEGORIES], named. */
    val categories: Map<String, String>,
    val download: String,
    val downloading: String,
    val use: String,
    val inUse: String,
    val delete: String,
    val retry: String,
    val downloadFailed: String,
    val loading: String,
    val offline: String,
    val more: String,
    val noMatch: String,
    val capitalsOnly: String,
    val credit: String,
    val weights: (Int) -> String,
)

/**
 * Google Fonts, to search and download: the catalogue as Material rows under
 * a floating search bar with the categories in its pane, as every search in
 * the app is (docs/ui-invariants.md, "Search bars"). A family downloaded is
 * marked so, with Use; the one in use says so. [header] is what a build lists
 * above the catalogue, in the same list (Windows: the fonts it has).
 *
 * Shared by the phone's Google Fonts screen and Windows' Settings › Fonts.
 */
@Composable
fun GoogleFontsBrowser(
    state: GoogleFontsState,
    words: GoogleFontsWords,
    /** The id of the Google family in use, if one is. */
    inUseId: String?,
    onUse: (DownloadedFont) -> Unit,
    modifier: Modifier = Modifier,
    /** A downloaded family's own letters, for its name; null draws it in the app's font. */
    familyOf: (DownloadedFont) -> FontFamily? = { null },
    header: LazyListScope.() -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    /** Room above the bar for chrome over the page (a window's top bar): the bar starts below it, the rows travel under it. */
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
    barModifier: Modifier = Modifier,
) {
    LaunchedEffect(state) { state.start() }
    val scheme = MaterialTheme.colorScheme
    SearchOverlay(
        open = true,
        query = state.query,
        onQueryChange = state::search,
        placeholder = words.search,
        onClose = null,
        modifier = modifier,
        autoFocus = false,
        barContent = { CategoryPills(state, words) },
        barModifier = Modifier.padding(top = topPadding).then(barModifier),
        fieldModifier = Modifier.testTag("gf-search"),
    ) { topInset ->
        val results = state.results
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("gf-list"),
            contentPadding = PaddingValues(top = topPadding + topInset + 8.dp, bottom = bottomPadding + 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            header()
            val catalog = state.catalog
            when {
                catalog == null && state.catalogFailed -> item(key = "offline") {
                    Note(words.offline, Modifier.padding(contentPadding)) {
                        TextButton(onClick = state::loadCatalog, modifier = Modifier.testTag("gf-retry-catalog")) { Text(words.retry) }
                    }
                }
                catalog == null -> item(key = "loading") {
                    Note(words.loading, Modifier.padding(contentPadding)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
                results.isEmpty() -> item(key = "none") { Note(words.noMatch, Modifier.padding(contentPadding)) {} }
                else -> {
                    items(results.take(state.shown), key = { "gf-${it.id}" }) { font ->
                        FontRow(state, font, words, inUseId, onUse, familyOf, Modifier.padding(contentPadding))
                    }
                    if (results.size > state.shown) {
                        item(key = "more") {
                            Box(Modifier.fillMaxWidth().padding(contentPadding), contentAlignment = Alignment.Center) {
                                TextButton(onClick = state::showMore, modifier = Modifier.testTag("gf-more")) { Text(words.more) }
                            }
                        }
                    }
                }
            }
            item(key = "credit") {
                Text(
                    words.credit,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(contentPadding).padding(top = 8.dp),
                )
            }
        }
    }
}

/** All, then each category, as the Fonts page's chips are drawn: one row that scrolls sideways. */
@Composable
private fun CategoryPills(state: GoogleFontsState, words: GoogleFontsWords) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Pill(words.all, state.category == null, "gf-cat-all") { state.pick(null) }
        for (category in GoogleFonts.CATEGORIES) {
            Pill(words.categories[category] ?: category, state.category == category, "gf-cat-$category") { state.pick(category) }
        }
    }
}

@Composable
private fun Pill(text: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) scheme.onPrimary else scheme.onSurface,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .then(
                if (selected) Modifier.background(scheme.primary)
                else Modifier.materialSurface(shape = shape).border(1.dp, scheme.outlineVariant, shape),
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .testTag(tag)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** A family: its name (in its own letters once it is here), what it is, and what can be done with it. */
@Composable
private fun FontRow(
    state: GoogleFontsState,
    font: GoogleFont,
    words: GoogleFontsWords,
    inUseId: String?,
    onUse: (DownloadedFont) -> Unit,
    familyOf: (DownloadedFont) -> FontFamily?,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val here = state.downloadedOf(font.id)
    val busy = font.id in state.busy
    val failed = font.id in state.failed
    val details = buildList {
        add(words.categories[font.category] ?: font.category)
        add(words.weights(here?.files?.size ?: font.weights.size))
        if (here?.capitalsOnly == true) add(words.capitalsOnly)
        if (failed) add(words.downloadFailed)
    }.filter { it.isNotBlank() }.joinToString(" · ")
    Row(
        modifier
            .fillMaxWidth()
            .height(MonoDimens.listRowHeight)
            .materialSurface(shape = MonoDimens.shapeMd)
            .testTag("gf-row-${font.id}")
            .padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                font.family,
                style = MaterialTheme.typography.bodyLarge.let { style -> here?.let(familyOf)?.let { style.copy(fontFamily = it) } ?: style },
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                details,
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) scheme.error else scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        when {
            busy -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("gf-busy-${font.id}")) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(words.downloading, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            }
            here != null && here.id == inUseId -> Text(
                words.inUse,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp).testTag("gf-in-use-${font.id}"),
            )
            here != null -> {
                FilledTonalButton(onClick = { onUse(here) }, modifier = Modifier.testTag("gf-use-${font.id}")) { Text(words.use) }
                IconButton(onClick = { state.delete(font.id) }, modifier = Modifier.testTag("gf-delete-${font.id}")) {
                    Icon(Icons.Rounded.Delete, contentDescription = words.delete, tint = scheme.onSurfaceVariant)
                }
            }
            else -> OutlinedButton(onClick = { state.download(font) }, modifier = Modifier.testTag("gf-download-${font.id}")) {
                Text(if (failed) words.retry else words.download)
            }
        }
    }
}

@Composable
private fun Note(text: String, modifier: Modifier, action: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        action()
    }
}
