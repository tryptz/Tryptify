package tf.monochrome.android.ui.eq

import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.navigation.popBackStackSafe
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.UploadFile
import tf.monochrome.android.ui.components.Slider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import tf.monochrome.android.domain.model.EqPreset
import tf.monochrome.android.ui.components.bounceClick
import tf.monochrome.android.ui.navigation.Screen
import tf.monochrome.android.ui.player.SpectrumOverlay
import tf.monochrome.android.ui.navigation.LocalBottomChromeInset
import androidx.compose.ui.res.stringResource
import tf.monochrome.android.R
import androidx.compose.ui.res.pluralStringResource

@Composable
fun ParametricEqScreen(
    navController: NavController,
    viewModel: ParametricEqViewModel = hiltViewModel()
) {
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val currentBands by viewModel.currentBands.collectAsStateWithLifecycle()
    val currentPreamp by viewModel.currentPreamp.collectAsStateWithLifecycle()
    val activePreset by viewModel.activePreset.collectAsStateWithLifecycle()
    val allPresets by viewModel.allPresets.collectAsStateWithLifecycle()
    val spectrumEnabled by viewModel.spectrumAnalyzerEnabled.collectAsStateWithLifecycle()
    val spectrumBins by viewModel.spectrumAnalyzer.spectrumBins.collectAsStateWithLifecycle()

    if (spectrumEnabled) {
        // Only while the screen is started: not in the background, not with the phone off.
        androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
            viewModel.spectrumAnalyzer.acquire()
            onStopOrDispose { viewModel.spectrumAnalyzer.release() }
        }
    }

    // Surface preset save/load/persist errors that the ViewModel reports but
    // no screen was collecting (silent failures / silent corrupted-load).
    val eqError by viewModel.error.collectAsStateWithLifecycle()
    val eqErrorContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(eqError) {
        eqError?.let {
            android.widget.Toast.makeText(eqErrorContext, it.resolve(eqErrorContext), android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    var showSaveDialog by remember { mutableStateOf(false) }
    var showImportSheet by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }
    var saveDescription by remember { mutableStateOf("") }
    var presetToDelete by remember { mutableStateOf<EqPreset?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp + LocalBottomChromeInset.current)
        ) {
            // Title
            item {
              tf.monochrome.android.devedit.DevEditable("peq_title_section", Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { navController.popBackStackSafe() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_back),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.eq_parametric_eq_caps),
                            style = MaterialTheme.typography.titleLarge,
                            letterSpacing = 2.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            stringResource(R.string.eq_free_form_tone_shaping_on_top_of_autoeq),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = enabled, onCheckedChange = { viewModel.setEnabled(it) })
                }
              }
            }

            // Mini preview graph with live spectrum behind the EQ curve
            item {
              tf.monochrome.android.devedit.DevEditable("peq_preview_graph", Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    // Feed the spectrum INTO the graph — it draws it over its own
                    // (opaque) background and under the EQ curve. A separate
                    // overlay behind the graph was hidden by that background on
                    // every theme except the transparent 'Clear' one.
                    FrequencyResponseGraph(
                        originalCurve = emptyList(),
                        targetCurve = emptyList(),
                        eqBands = currentBands,
                        preamp = currentPreamp,
                        centerOnZero = true,
                        showLegend = false,
                        maxAbsDragGain = EqLimits.PARAMETRIC_MAX_BAND_DB,
                        // Read by the graph's spectrum layer as it draws, so a
                        // new analyser frame recomposes nothing here.
                        spectrumBins = if (spectrumEnabled) ({ spectrumBins }) else null,
                        spectrumColor = MaterialTheme.colorScheme.primary,
                        onBandDragged = { bandId, freq, gain ->
                            viewModel.updateBandByDrag(bandId, freq, gain)
                        },
                    )
                }
              }
            }

            // Preamp — same placement as the AutoEQ page: under the graph.
            item {
              tf.monochrome.android.devedit.DevEditable("peq_preamp_slider", Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.eq_preamp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            stringResource(R.string.eq_db_value, currentPreamp.toInt()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = if (currentPreamp.isNaN()) 0f else currentPreamp.coerceIn(-24f, 24f),
                        onValueChange = { viewModel.setPreamp(it) },
                        valueRange = -24f..24f,
                        steps = 47,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
              }
            }

            // Bands — edited inline with the same rows as the AutoEQ screen
            // (type selector, freq/gain/Q sliders), replacing the separate
            // Edit page hop.
            item {
                Text(
                    stringResource(R.string.eq_bands_caps),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 2.dp)
                )
            }
            items(currentBands, key = { it.id }) { band ->
                EqBandSlider(
                    band = band,
                    onBandChanged = { viewModel.updateBand(it) },
                    onDelete = { viewModel.removeBand(band.id) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            // Add band + profile actions. A COLUMN of rows — these were once
            // stacked in a Box, which drew Save and Import on top of each
            // other as one garbled row.
            item {
              tf.monochrome.android.devedit.DevEditable("peq_actions", Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .materialSurface(shape = RoundedCornerShape(12.dp))
                            .bounceClick(onClick = { viewModel.addBand() })
                            .padding(vertical = 12.dp, horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            stringResource(R.string.eq_add_band),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .materialSurface(shape = RoundedCornerShape(12.dp))
                            .bounceClick(onClick = {
                                saveName = ""
                                saveDescription = ""
                                showSaveDialog = true
                            })
                            .padding(vertical = 12.dp, horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.Save,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            stringResource(R.string.eq_save_current_as_profile),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .materialSurface(shape = RoundedCornerShape(12.dp))
                            .bounceClick(onClick = { showImportSheet = true })
                            .padding(vertical = 12.dp, horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.UploadFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            stringResource(R.string.eq_import_profile_apo_txt_csv),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
              }
            }

            // Saved profiles
            if (allPresets.isNotEmpty()) {
                item {
                  tf.monochrome.android.devedit.DevEditable("peq_saved_profiles_header", Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.eq_saved_profiles_caps),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp)
                    )
                  }
                }

                items(items = allPresets, key = { it.id }) { preset ->
                    val isActive = activePreset?.id == preset.id
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .materialSurface(shape = RoundedCornerShape(10.dp))
                            .bounceClick(onClick = { viewModel.loadPreset(preset.id) })
                    ) {
                        EqProfileMiniGraph(
                            bands = preset.bands,
                            preamp = preset.preamp,
                            gainRange = EqLimits.PARAMETRIC_MAX_BAND_DB,
                            modifier = Modifier.fillMaxWidth().padding(2.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isActive) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = stringResource(R.string.settings_active),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    preset.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                                    color = when {
                                        preset.isCorrupted -> MaterialTheme.colorScheme.error
                                        isActive -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    if (preset.isCorrupted) stringResource(R.string.eq_corrupted)
                                    else pluralStringResource(R.plurals.settings_band_count, preset.bands.size, preset.bands.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (preset.isCorrupted) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { presetToDelete = preset },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.eq_delete_profile),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showImportSheet) {
        ImportEqProfileSheet(
            maxBandGainDb = EqLimits.PARAMETRIC_MAX_BAND_DB,
            onDismiss = { showImportSheet = false },
            onImport = { left, right, name ->
                (left ?: right)?.let { viewModel.importApoProfile(it, name, apply = true) }
            },
        )
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text(stringResource(R.string.eq_save_profile)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = saveName,
                        onValueChange = { saveName = it },
                        label = { Text(stringResource(R.string.eq_profile_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = saveDescription,
                        onValueChange = { saveDescription = it },
                        label = { Text(stringResource(R.string.eq_description_optional)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (saveName.isNotBlank()) {
                        viewModel.saveAsPreset(saveName.trim(), saveDescription.trim())
                        showSaveDialog = false
                    }
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    presetToDelete?.let { preset ->
        AlertDialog(
            onDismissRequest = { presetToDelete = null },
            title = { Text(stringResource(R.string.settings_delete_profile)) },
            text = { Text(stringResource(R.string.settings_delete_named, preset.name)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePreset(preset.id)
                    presetToDelete = null
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { presetToDelete = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

