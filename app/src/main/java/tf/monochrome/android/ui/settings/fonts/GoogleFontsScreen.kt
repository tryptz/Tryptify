package tf.monochrome.android.ui.settings.fonts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tf.monochrome.android.R
import tf.monochrome.android.data.fonts.DownloadedFont
import tf.monochrome.android.data.fonts.FontLibrary
import tf.monochrome.android.data.fonts.GoogleFont
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.ui.navigation.LocalBottomChromeInset
import tf.monochrome.android.ui.navigation.popBackStackSafe
import javax.inject.Inject

/**
 * Google Fonts on the phone: the shared browser (search, categories,
 * download, use) over the font library. A family downloaded here is in the
 * library like an import, a chip on the Fonts page in its own letters, and
 * Use makes it the app's font as the Fonts page's Use does.
 */
@HiltViewModel
class GoogleFontsViewModel @Inject constructor(
    private val preferences: PreferencesManager,
    private val library: FontLibrary,
) : ViewModel() {

    val state = GoogleFontsState(
        object : GoogleFontsStore {
            override suspend fun catalog(): List<GoogleFont> = library.googleCatalog()
            override suspend fun downloaded(): List<DownloadedFont> = library.googleFonts()
            override suspend fun download(font: GoogleFont): DownloadedFont = library.downloadGoogle(font)
            override suspend fun delete(id: String) = library.deleteGoogle(id)
        },
        viewModelScope,
    )

    /** The Google family the app is drawn in, by id: the folder of the font file chosen. */
    val inUseId: StateFlow<String?> = preferences.customFontUri
        .map { path -> path?.let(library::googleIdOf) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun use(font: DownloadedFont) {
        viewModelScope.launch { preferences.setCustomFontUri(library.fileToUse(font).absolutePath) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoogleFontsScreen(navController: NavController, viewModel: GoogleFontsViewModel = hiltViewModel()) {
    val inUse by viewModel.inUseId.collectAsStateWithLifecycle()
    BackHandler(enabled = true) { navController.popBackStackSafe() }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.fonts_google_title)) },
            navigationIcon = {
                IconButton(onClick = { navController.popBackStackSafe() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                }
            },
        )
        GoogleFontsBrowser(
            state = viewModel.state,
            words = googleFontsWords(),
            inUseId = inUse,
            onUse = viewModel::use,
            bottomPadding = LocalBottomChromeInset.current + 16.dp,
        )
    }
}

@Composable
internal fun googleFontsWords(): GoogleFontsWords {
    val resources = LocalContext.current.resources
    return GoogleFontsWords(
        search = stringResource(R.string.fonts_google_search),
        all = stringResource(R.string.fonts_filter_all),
        categories = mapOf(
            "sans-serif" to stringResource(R.string.fonts_google_cat_sans_serif),
            "serif" to stringResource(R.string.fonts_google_cat_serif),
            "display" to stringResource(R.string.fonts_google_cat_display),
            "handwriting" to stringResource(R.string.fonts_google_cat_handwriting),
            "monospace" to stringResource(R.string.fonts_google_cat_monospace),
        ),
        download = stringResource(R.string.action_download),
        downloading = stringResource(R.string.fonts_google_downloading),
        use = stringResource(R.string.fonts_google_use),
        inUse = stringResource(R.string.fonts_in_use),
        delete = stringResource(R.string.action_delete),
        retry = stringResource(R.string.action_retry),
        downloadFailed = stringResource(R.string.fonts_google_failed),
        loading = stringResource(R.string.fonts_google_loading),
        offline = stringResource(R.string.fonts_google_offline),
        more = stringResource(R.string.fonts_google_more),
        noMatch = stringResource(R.string.fonts_google_no_match),
        capitalsOnly = stringResource(R.string.fonts_google_capitals),
        credit = stringResource(R.string.fonts_google_credit),
        weights = { n -> resources.getString(R.string.fonts_google_weights, n) },
    )
}
