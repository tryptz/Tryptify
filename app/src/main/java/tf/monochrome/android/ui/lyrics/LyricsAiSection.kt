// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.ui.lyrics

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlin.math.roundToInt
import tf.monochrome.android.R
import tf.monochrome.android.audio.transcribe.LyricsTranscriber
import tf.monochrome.android.audio.transcribe.TranscribeError
import tf.monochrome.android.audio.transcribe.WhisperModel
import tf.monochrome.android.audio.transcribe.WhisperModelStore
import tf.monochrome.android.audio.transcribe.WhisperRules
import tf.monochrome.android.ui.glyph.GlyphButton
import tf.monochrome.android.ui.mixer.GlassChoiceChip
import tf.monochrome.android.ui.settings.StudioSection

/*
 * Lyrics by AI, in the lyrics editor: Whisper on the phone writes the song's
 * lyrics with every word timed, or times the lines already there. The
 * section is part of the page, as every other setting of the editor is (a
 * StudioSection, rows and chips, never a pane); what it is doing is pinned
 * up top (AiStatus), where it is seen whichever line is in view.
 * See docs/ui-invariants.md, "Lyrics by AI".
 */

/**
 * Under the transport, while the AI works: what it is doing, how far, a way
 * to stop it and a word that leaving the page stops it too; once it is done,
 * what came of it, for a few seconds.
 */
@Composable
internal fun AiStatus(viewModel: LyricsEditorViewModel) {
    val state by viewModel.ai.collectAsStateWithLifecycle()
    val note by viewModel.aiNote.collectAsStateWithLifecycle()
    val accent = MaterialTheme.colorScheme.primary
    when (val s = state) {
        LyricsEditorViewModel.AiState.Idle -> {
            val n = note ?: return
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    aiNoteText(n),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (n.isTrouble) MaterialTheme.colorScheme.error else accent,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::clearAiNote) { Text(stringResource(android.R.string.ok)) }
            }
            LaunchedEffect(n) {
                kotlinx.coroutines.delay(NOTE_MS)
                viewModel.clearAiNote()
            }
        }
        else -> {
            val (label, progress) = when (s) {
                is LyricsEditorViewModel.AiState.Downloading ->
                    stringResource(R.string.lyrics_ai_downloading, stringResource(modelLabel(s.model))) to s.progress
                is LyricsEditorViewModel.AiState.Working -> stringResource(
                    when (s.stage) {
                        LyricsTranscriber.Stage.FETCHING -> R.string.lyrics_ai_stage_fetching
                        LyricsTranscriber.Stage.HEARING -> R.string.lyrics_ai_stage_hearing
                        LyricsTranscriber.Stage.LISTENING -> R.string.lyrics_ai_stage_listening
                    },
                ) to s.progress
                else -> return
            }
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (progress >= 0f) "$label  ${(progress * 100).roundToInt()}%" else label,
                        style = MaterialTheme.typography.labelLarge,
                        color = accent,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = viewModel::cancelAi) { Text(stringResource(android.R.string.cancel)) }
                }
                if (progress >= 0f) {
                    LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, color = accent, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(color = accent, modifier = Modifier.fillMaxWidth())
                }
                if (s is LyricsEditorViewModel.AiState.Working) {
                    Text(
                        stringResource(R.string.lyrics_ai_keep_open),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

/**
 * The section: the two ways (write, sync), the models (download, delete,
 * or the listener's own file), the song's language, and the buttons.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LyricsAiSection(viewModel: LyricsEditorViewModel, hasText: Boolean) {
    val context = LocalContext.current
    val accent = MaterialTheme.colorScheme.primary
    val state by viewModel.ai.collectAsStateWithLifecycle()
    val installed by viewModel.installedModels.collectAsStateWithLifecycle()
    val hasCustom by viewModel.hasCustomModel.collectAsStateWithLifecycle()
    val chosen by viewModel.aiModel.collectAsStateWithLifecycle()
    val language by viewModel.aiLanguage.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refreshModels() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }
    val busy = state != LyricsEditorViewModel.AiState.Idle
    val ready = chosen?.let { it in installed } ?: hasCustom

    StudioSection(stringResource(R.string.lyrics_ai_section))
    Text(
        stringResource(R.string.lyrics_ai_intro),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(4.dp))
    Text(
        stringResource(R.string.lyrics_ai_privacy),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(Modifier.height(10.dp))
    Text(stringResource(R.string.lyrics_ai_model), style = MaterialTheme.typography.labelLarge)
    WhisperModel.entries.forEach { m ->
        val downloading = (state as? LyricsEditorViewModel.AiState.Downloading)?.takeIf { it.model == m }
        ModelRow(
            title = "${stringResource(modelLabel(m))} · ${Formatter.formatShortFileSize(context, m.bytes)}",
            hint = stringResource(modelHint(m)),
            warning = if (viewModel.modelFits(m)) null else stringResource(R.string.lyrics_ai_model_memory),
            selected = chosen == m,
            accent = accent,
            progress = downloading?.progress,
            onPick = { viewModel.pickModel(m) },
        ) {
            when {
                m in installed -> TextButton(onClick = { viewModel.deleteModel(m) }, enabled = !busy) {
                    Text(stringResource(R.string.lyrics_ai_model_delete))
                }
                downloading != null -> TextButton(onClick = viewModel::cancelAi) { Text(stringResource(android.R.string.cancel)) }
                else -> TextButton(onClick = { viewModel.pickModel(m); viewModel.downloadModel(m) }, enabled = !busy) {
                    Text(stringResource(R.string.lyrics_ai_model_download))
                }
            }
        }
    }
    ModelRow(
        title = stringResource(R.string.lyrics_ai_model_custom),
        hint = stringResource(if (hasCustom) R.string.lyrics_ai_model_custom_ready else R.string.lyrics_ai_model_custom_hint),
        warning = null,
        selected = chosen == null,
        accent = accent,
        progress = null,
        onPick = { if (hasCustom) viewModel.pickModel(null) },
    ) {
        if (hasCustom) {
            TextButton(onClick = { viewModel.deleteModel(null) }, enabled = !busy) { Text(stringResource(R.string.lyrics_ai_model_delete)) }
        }
        TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) { Text(stringResource(R.string.lyrics_ai_model_choose)) }
    }
    Text(
        stringResource(R.string.lyrics_ai_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )

    Spacer(Modifier.height(10.dp))
    Text(stringResource(R.string.lyrics_ai_language), style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(6.dp))
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        WhisperRules.LANGUAGES.forEach { code ->
            val name = if (code == "auto") {
                stringResource(R.string.lyrics_ai_language_auto)
            } else {
                Locale.forLanguageTag(code).getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
            }
            GlassChoiceChip(name, selected = language == code, accent = accent, onClick = { viewModel.aiLanguage.value = code })
        }
    }

    Spacer(Modifier.height(12.dp))
    // One above the other: side by side, "Mit KI synchronisieren" and
    // "Synchroniser avec l'IA" do not fit half a phone's width.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlyphButton(
            text = stringResource(R.string.lyrics_ai_write),
            onClick = { viewModel.writeWithAi(chosen, language) },
            enabled = ready && !busy,
            primary = true,
            modifier = Modifier.fillMaxWidth(),
        )
        GlyphButton(
            text = stringResource(R.string.lyrics_ai_sync),
            onClick = { viewModel.syncWithAi(chosen, language) },
            enabled = ready && !busy && hasText,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (!ready) {
        Text(
            stringResource(R.string.lyrics_ai_need_model),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** A model to pick: a plain row, the picked one tinted with the accent as the selected line is. */
@Composable
private fun ModelRow(
    title: String,
    hint: String,
    warning: String?,
    selected: Boolean,
    accent: Color,
    progress: Float?,
    onPick: () -> Unit,
    actions: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onPick)
            .semantics { this.selected = selected }
            .padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = if (selected) accent else MaterialTheme.colorScheme.onSurface)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (warning != null) Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (progress != null) {
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, color = accent, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        Spacer(Modifier.width(4.dp))
        actions()
    }
}

private fun modelLabel(m: WhisperModel) = when (m) {
    WhisperModel.TINY -> R.string.lyrics_ai_model_tiny
    WhisperModel.BASE -> R.string.lyrics_ai_model_base
    WhisperModel.SMALL -> R.string.lyrics_ai_model_small
    WhisperModel.LARGE_TURBO -> R.string.lyrics_ai_model_large
}

private fun modelHint(m: WhisperModel) = when (m) {
    WhisperModel.TINY -> R.string.lyrics_ai_model_tiny_hint
    WhisperModel.BASE -> R.string.lyrics_ai_model_base_hint
    WhisperModel.SMALL -> R.string.lyrics_ai_model_small_hint
    WhisperModel.LARGE_TURBO -> R.string.lyrics_ai_model_large_hint
}

/** A note that something went wrong, or was not done: shown in the error colour. */
private val AiNote.isTrouble: Boolean
    get() = this is AiNote.ModelFailed || this is AiNote.Failed || this == AiNote.HeardNothing ||
        this == AiNote.SyncedNothing || this is AiNote.Doubtful || this == AiNote.SongChanged

@Composable
private fun aiNoteText(note: AiNote): String = when (note) {
    AiNote.ModelReady -> stringResource(R.string.lyrics_ai_model_ready)
    is AiNote.ModelFailed -> stringResource(
        when (note.reason) {
            WhisperModelStore.Reason.NETWORK -> R.string.lyrics_ai_error_download
            WhisperModelStore.Reason.CHECKSUM -> R.string.lyrics_ai_error_checksum
            WhisperModelStore.Reason.SPACE -> R.string.lyrics_ai_error_space
            WhisperModelStore.Reason.NOT_A_MODEL -> R.string.lyrics_ai_error_not_model
        },
    )
    is AiNote.Heard -> pluralStringResource(R.plurals.lyrics_ai_heard, note.lines, note.lines)
    AiNote.HeardNothing -> stringResource(R.string.lyrics_ai_heard_nothing)
    is AiNote.Synced -> pluralStringResource(R.plurals.lyrics_ai_synced, note.lines, note.lines, note.percent)
    is AiNote.Doubtful -> stringResource(R.string.lyrics_ai_sync_doubtful, note.percent)
    AiNote.SyncedNothing -> stringResource(R.string.lyrics_ai_sync_nothing)
    AiNote.SongChanged -> stringResource(R.string.lyrics_ai_song_changed)
    is AiNote.Failed -> stringResource(
        when (note.reason) {
            TranscribeError.Reason.NOT_FOUND -> R.string.lyrics_ai_error_not_found
            TranscribeError.Reason.NOT_READABLE -> R.string.lyrics_ai_error_not_readable
            TranscribeError.Reason.NETWORK -> R.string.lyrics_ai_error_fetch
            TranscribeError.Reason.SPACE -> R.string.lyrics_ai_error_space
            TranscribeError.Reason.NO_SOUND -> R.string.lyrics_ai_error_no_sound
            TranscribeError.Reason.TOO_LONG -> R.string.lyrics_ai_error_too_long
            TranscribeError.Reason.BAD_MODEL -> R.string.lyrics_ai_error_not_model
            TranscribeError.Reason.NO_ENGINE -> R.string.lyrics_ai_error_engine
            TranscribeError.Reason.FAILED -> R.string.lyrics_ai_error_failed
        },
    )
}

private const val NOTE_MS = 8_000L
