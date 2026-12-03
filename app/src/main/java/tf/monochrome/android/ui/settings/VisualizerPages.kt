package tf.monochrome.android.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tf.monochrome.android.R

/**
 * The Player Visuals Studio's Visualizer tab: a menu of the visualizers, each
 * opening a page of its own with its preview pinned at the top and its
 * settings scrolling under it, as the Player tab has its preview over its
 * sliders (the owner, 2026-12-03). [SHARED] is the menu's own part: the
 * analyzer every cover visualizer draws from.
 */
internal enum class VisualizerPart { SHARED, WATERFALL, WAVE_CANDY, SPECTROGRAM_3D, MILKDROP }

/** The visualizers with a page, in the order the cover's button walks them, MilkDrop last. */
internal val VISUALIZER_PAGES = listOf(
    VisualizerPart.WATERFALL,
    VisualizerPart.WAVE_CANDY,
    VisualizerPart.SPECTROGRAM_3D,
    VisualizerPart.MILKDROP,
)

@Composable
internal fun visualizerTitle(part: VisualizerPart): String = when (part) {
    VisualizerPart.WATERFALL -> stringResource(R.string.settings_spectrum_waterfall)
    // Names that are never translated (app/l10n/GLOSSARY.md).
    VisualizerPart.WAVE_CANDY -> "Wave Candy"
    VisualizerPart.SPECTROGRAM_3D -> stringResource(R.string.settings_spectrogram_3d)
    VisualizerPart.MILKDROP -> "MilkDrop"
    VisualizerPart.SHARED -> stringResource(R.string.visualizer)
}

@Composable
private fun visualizerDescription(part: VisualizerPart): String = when (part) {
    VisualizerPart.WATERFALL -> stringResource(R.string.visualizer_menu_spectrum_desc)
    VisualizerPart.WAVE_CANDY -> stringResource(R.string.visualizer_menu_wave_candy_desc)
    VisualizerPart.SPECTROGRAM_3D -> stringResource(R.string.visualizer_menu_spectrogram_desc)
    VisualizerPart.MILKDROP -> stringResource(R.string.visualizer_menu_milkdrop_desc)
    VisualizerPart.SHARED -> ""
}

/**
 * The tab's first view: a row a visualizer, then what they share (the lyrics
 * over them, and the analyzer they draw from). Laid in the caller's scroll.
 */
@Composable
internal fun ColumnScope.VisualizerMenu(
    viewModel: SettingsViewModel,
    underLyrics: Boolean,
    onUnderLyrics: (Boolean) -> Unit,
    onOpen: (VisualizerPart) -> Unit,
    onOpenPresetBrowser: () -> Unit,
) {
    SettingsGroupHeader(stringResource(R.string.visualizer_menu_heading))
    VISUALIZER_PAGES.forEach { part ->
        SettingItem(
            title = visualizerTitle(part),
            subtitle = visualizerDescription(part),
            onClick = { onOpen(part) },
        )
    }
    Spacer(Modifier.height(8.dp))
    SettingSwitchItem(
        title = stringResource(R.string.fx_visualizer_under_lyrics),
        subtitle = stringResource(R.string.fx_visualizer_under_lyrics_desc),
        checked = underLyrics,
        onCheckedChange = onUnderLyrics,
    )
    VisualizerSettings(viewModel, VisualizerPart.SHARED, onOpenPresetBrowser)
}

/**
 * One visualizer's page: its name and a way back, its preview pinned under
 * them, and its settings scrolling below, so the picture stays in view while
 * every setting is tuned. The preview and the sliders share one draft: a drag
 * on either moves the other, and saves on release. MilkDrop has no preview
 * (its engine draws in one place at a time; the owner chose none): a line says
 * so, and [milkdropSettings] (the Studio's background-visualizer controls) go
 * first in its list.
 */
@Composable
internal fun VisualizerPage(
    part: VisualizerPart,
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenPresetBrowser: () -> Unit,
    /** The player's colour for the 3D spectrogram's tops, so its preview is in the player's colours. */
    spectrogramGlow: Color?,
    /** Room at the bottom of the scroll for what the app draws over it (the mini player, the bars). */
    bottomInset: Dp,
    modifier: Modifier = Modifier,
    milkdropSettings: @Composable ColumnScope.() -> Unit = {},
) {
    val spectrumEnabled by viewModel.spectrumAnalyzerEnabled.collectAsStateWithLifecycle()
    // Read where they are drawn, so a new spectrum does not recompose the page.
    val bins = viewModel.spectrumBins.collectAsStateWithLifecycle()
    val waterfall by viewModel.spectrumWaterfall.collectAsStateWithLifecycle()
    val spectrogram3d by viewModel.spectrogram3d.collectAsStateWithLifecycle()
    val waveCandy by viewModel.waveCandy.collectAsStateWithLifecycle()
    val waterfallDraft = remember(waterfall) { mutableStateOf(waterfall) }
    val spectrogramDraft = remember(spectrogram3d) { mutableStateOf(spectrogram3d) }
    val spectrogramBins: () -> FloatArray = remember(viewModel) { { viewModel.spectrogramBins.value } }

    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
            }
            Text(visualizerTitle(part), style = MaterialTheme.typography.titleMedium)
        }
        // Pinned: outside the scroll, so it stays on screen as the settings move under it.
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            when (part) {
                VisualizerPart.WATERFALL -> SpectrumWaterfallPinnedPreview(
                    draftState = waterfallDraft,
                    liveBins = if (spectrumEnabled) ({ bins.value }) else null,
                    onChange = viewModel::setSpectrumWaterfall,
                )
                VisualizerPart.SPECTROGRAM_3D -> Spectrogram3DPinnedPreview(
                    settings = spectrogram3d,
                    draftState = spectrogramDraft,
                    liveBins = if (spectrumEnabled) spectrogramBins else null,
                    liveFeed = if (spectrumEnabled) viewModel.spectrogramFeed else null,
                    glow = spectrogramGlow,
                    onChange = viewModel::setSpectrogram3d,
                )
                // Drawn from the analyzer, so it previews while that runs.
                VisualizerPart.WAVE_CANDY -> if (spectrumEnabled) WaveCandyPreview(waveCandy)
                VisualizerPart.MILKDROP -> Text(
                    stringResource(R.string.visualizer_milkdrop_no_preview),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                VisualizerPart.SHARED -> Unit
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp + bottomInset),
        ) {
            if (part == VisualizerPart.MILKDROP) milkdropSettings()
            VisualizerSettings(
                viewModel = viewModel,
                part = part,
                onOpenPresetBrowser = onOpenPresetBrowser,
                waterfallDraft = waterfallDraft,
                spectrogramDraft = spectrogramDraft,
            )
        }
    }
}
