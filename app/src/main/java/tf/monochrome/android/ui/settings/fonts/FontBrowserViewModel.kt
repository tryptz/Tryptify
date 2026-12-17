package tf.monochrome.android.ui.settings.fonts

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tf.monochrome.android.data.fonts.FontImportReport
import tf.monochrome.android.data.fonts.FontLibrary
import tf.monochrome.android.data.fonts.GoogleFont
import tf.monochrome.android.data.fonts.GoogleFontsRepository
import tf.monochrome.android.data.fonts.ImportedFont
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.domain.model.TypeRole
import tf.monochrome.android.domain.model.TypeStyleOverride
import tf.monochrome.android.domain.model.TypographySettings
import java.io.IOException
import javax.inject.Inject

/** The key the built-in default is listed under; its stored id is null. */
const val DEFAULT_FONT_KEY = "default"

/** Turns a listing key back into what is stored as the active font. */
internal fun fontIdForKey(key: String): String? = key.takeUnless { it == DEFAULT_FONT_KEY }

/** A Google font on its way into the library: which, and how many of its files have landed. */
data class GoogleFontDownload(val id: String, val done: Int, val total: Int)

/** What went wrong in the Google Fonts browser. */
sealed interface GoogleFontsError {
    /** Neither the network nor a saved copy of the list. */
    data object List : GoogleFontsError

    /** A family's files could not be fetched; nothing of it was added. */
    data class Download(val family: String) : GoogleFontsError
}

/** What the Google Fonts browser shows. */
data class GoogleFontsUi(
    val fonts: List<GoogleFont> = emptyList(),
    val loading: Boolean = false,
    /** The list is a saved copy, shown because the network could not be reached. */
    val offline: Boolean = false,
    val error: GoogleFontsError? = null,
    val downloading: GoogleFontDownload? = null,
    /** Goes up with each Refresh: the rows on screen ask again for a preview they did not get. */
    val previewRound: Int = 0,
)

/**
 * The font browser: every font the app can use, previewed before it is chosen.
 *
 * Choosing used to be a tap on a name in a collapsed list, with the name drawn
 * in the current font — so nothing on screen said what a font looked like until
 * it was already the whole interface. Here a tap only *previews*; [apply] is
 * what changes the app.
 */
@HiltViewModel
class FontBrowserViewModel @Inject constructor(
    private val preferences: PreferencesManager,
    private val library: FontLibrary,
    private val googleFonts: GoogleFontsRepository,
) : ViewModel() {

    val imported: StateFlow<List<ImportedFont>> = library.imported

    /**
     * The font in use, as a listing key. A font chosen as one file of a family
     * the library now lists as one entry (its other cuts imported since) is
     * that entry.
     */
    val activeKey: StateFlow<String> = combine(preferences.customFontUri, library.imported) { id, fonts ->
        if (id == null) return@combine DEFAULT_FONT_KEY
        fonts.firstOrNull { font -> font.files.any { it.absolutePath == id } }?.id ?: id
    }.stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_FONT_KEY)

    private val _picked = MutableStateFlow<String?>(null)

    /** The font being previewed: the one in use until another is tapped. */
    val previewKey: StateFlow<String> = combine(_picked, activeKey) { picked, active -> picked ?: active }
        .stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_FONT_KEY)

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing.asStateFlow()

    private val _report = MutableStateFlow<FontImportReport?>(null)
    val report: StateFlow<FontImportReport?> = _report.asStateFlow()

    /** The typography table: per text style, its font, weight, size and spacing. */
    val typography: StateFlow<TypographySettings> = preferences.typography
        .stateIn(viewModelScope, SharingStarted.Eagerly, TypographySettings.DEFAULT)

    // Edits read the stored table, not the state above, which can lag a fast
    // second edit and would write the first one away.
    private val typographyLock = Mutex()

    private fun editTypography(change: (TypographySettings) -> TypographySettings) {
        viewModelScope.launch {
            typographyLock.withLock { preferences.setTypography(change(preferences.typography.first())) }
        }
    }

    fun setTypographyStyle(role: TypeRole, style: TypeStyleOverride) = editTypography { it.with(role, style) }

    /** Every style back to the app's own; the page's Width, which has its own control, stays. */
    fun resetTypography() = editTypography { TypographySettings(widthPercent = it.widthPercent) }

    /** How wide every style's letters are drawn, unless a style says otherwise. */
    fun setTypographyWidth(percent: Int) = editTypography { it.withWidth(percent) }

    private val _pendingDelete = MutableStateFlow<ImportedFont?>(null)
    val pendingDelete: StateFlow<ImportedFont?> = _pendingDelete.asStateFlow()

    init {
        viewModelScope.launch { library.refresh() }
    }

    fun preview(key: String) {
        _picked.value = key
    }

    /** Makes the previewed font the app's font. */
    fun apply() {
        val key = previewKey.value
        viewModelScope.launch { preferences.setCustomFontUri(fontIdForKey(key)) }
    }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _importing.value = true
            try {
                val result = library.import(uris)
                _report.value = result
                // The first new font goes straight into the preview: the
                // reason to import one is to see it.
                result.added.firstOrNull()?.let { _picked.value = it.id }
            } finally {
                _importing.value = false
            }
        }
    }

    fun dismissReport() {
        _report.value = null
    }

    fun requestDelete(font: ImportedFont) {
        _pendingDelete.value = font
    }

    fun cancelDelete() {
        _pendingDelete.value = null
    }

    fun confirmDelete() {
        val font = _pendingDelete.value ?: return
        _pendingDelete.value = null
        viewModelScope.launch {
            // Deleting the font in use hands the app back to the default
            // first, so it is never pointed at a file that is gone.
            if (activeKey.value == font.id) preferences.setCustomFontUri(null)
            if (_picked.value == font.id) _picked.value = null
            // Likewise any text style that used it goes back to the main font.
            val gone = font.files.map { it.absolutePath }.toSet()
            editTypography { table ->
                TypeRole.entries.fold(table) { t, role ->
                    if (t[role].fontId in gone) t.with(role, t[role].copy(fontId = null)) else t
                }
            }
            library.delete(font)
        }
    }

    private val _google = MutableStateFlow(GoogleFontsUi())

    /** The Google Fonts browser: the list, and the family being downloaded. */
    val google: StateFlow<GoogleFontsUi> = _google.asStateFlow()

    /** Loads the list; [refresh] asks the network even when a recent copy is saved. */
    fun loadGoogleFonts(refresh: Boolean = false) {
        val now = _google.value
        if (now.loading) return
        if (!refresh && now.fonts.isNotEmpty() && !now.offline) return
        _google.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val listing = googleFonts.list(refresh)
                _google.update {
                    it.copy(
                        fonts = listing.fonts,
                        offline = listing.offline,
                        loading = false,
                        previewRound = if (refresh) it.previewRound + 1 else it.previewRound,
                    )
                }
            } catch (e: IOException) {
                _google.update { it.copy(loading = false, error = GoogleFontsError.List) }
            }
        }
    }

    /** [font]'s name-only preview file, for its row; null when there is none. */
    suspend fun googlePreview(font: GoogleFont): java.io.File? = googleFonts.preview(font)

    /** A preview Android could not draw: dropped, and not fetched again this session. */
    fun forgetGooglePreview(font: GoogleFont) = googleFonts.forgetPreview(font)

    /**
     * The listing key of a font the app already has under [font]'s name: one
     * that ships with it (Inter, the default, among them) before an import.
     * Google Fonts downloaded the built-in ones again before this, as copies.
     */
    fun existingKeyFor(font: GoogleFont): String? =
        builtInKeyFor(font.family) ?: libraryEntryFor(font)?.id

    /** The library's entry for [font] when it is there already ([importedFamily]). */
    fun libraryEntryFor(font: GoogleFont): ImportedFont? = importedFamily(imported.value, font.family)

    /**
     * Brings [font] into the library and makes it the page's preview. The
     * browser stays open (the owner's call): its row turns "In library" and
     * more can be picked; the last one is waiting in the preview row when the
     * browser closes. A family already there is only previewed: downloading
     * it again would add nothing but a list of duplicates.
     */
    fun getGoogleFont(font: GoogleFont) {
        existingKeyFor(font)?.let { key ->
            _picked.value = key
            return
        }
        if (_google.value.downloading != null) return
        _google.update { it.copy(downloading = GoogleFontDownload(font.id, 0, font.styles), error = null) }
        viewModelScope.launch {
            try {
                val result = googleFonts.download(font) { done, total ->
                    _google.update { it.copy(downloading = GoogleFontDownload(font.id, done, total)) }
                }
                _report.value = result
                // The family as the library lists it, else its first file:
                // as with an import, the reason to get a font is to see it.
                (libraryEntryFor(font)?.id ?: result.added.firstOrNull()?.id)?.let { _picked.value = it }
            } catch (e: IOException) {
                _google.update { it.copy(error = GoogleFontsError.Download(font.family)) }
            } finally {
                _google.update { it.copy(downloading = null) }
            }
        }
    }
}

/**
 * The entry among [fonts] for the Google Fonts family [family], if the
 * library has it: by the family its files name, however they are cased or
 * dashed ([FontFamilies.key]), or by the name it is listed under.
 *
 * By the listed name alone, a family whose one cut is not Regular was never
 * found: the library lists Buda, which comes only as Light, as "Buda Light".
 * Its row kept its arrow after the download, and a second tap fetched it
 * again for the import to turn away as a duplicate.
 */
internal fun importedFamily(fonts: List<ImportedFont>, family: String): ImportedFont? {
    val key = tf.monochrome.android.ui.theme.FontFamilies.key(family)
    return fonts.firstOrNull {
        it.usable && (tf.monochrome.android.ui.theme.FontFamilies.key(it.family) == key || it.name.equals(family, ignoreCase = true))
    }
}

/** The listing key of the font that ships with the app under [family], if one does. */
internal fun builtInKeyFor(family: String): String? = when {
    family.equals("Inter", ignoreCase = true) -> DEFAULT_FONT_KEY
    else -> tf.monochrome.android.ui.theme.BundledFonts.ALL
        .firstOrNull { it.displayName.equals(family, ignoreCase = true) }
        ?.let(tf.monochrome.android.ui.theme.BundledFonts::idOf)
}
