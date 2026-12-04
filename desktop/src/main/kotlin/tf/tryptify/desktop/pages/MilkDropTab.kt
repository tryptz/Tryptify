package tf.tryptify.desktop.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import tf.monochrome.android.visualizer.PresetRotationMode
import tf.tryptify.desktop.shell.ActionSurface
import tf.tryptify.desktop.shell.ShellSlider
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.str
import tf.tryptify.desktop.visualizer.FlaggedPresetStore
import tf.tryptify.desktop.visualizer.MilkDropEngine
import tf.tryptify.desktop.visualizer.MilkDropSettings
import kotlin.math.roundToInt

/** One of MilkDrop's sliders: a whole number over the phone's range, named by the phone's line with the number in it. */
internal class MilkDropKnob(
    /** Its name in tests. */
    val key: String,
    /** The phone's line, with the number in it ("Mesh X: %1$d"). */
    val label: String,
    val range: IntRange,
    val get: (MilkDropSettings) -> Int,
    val set: (MilkDropSettings, Int) -> MilkDropSettings,
    val note: String? = null,
    val shown: (MilkDropSettings) -> Boolean = { true },
)

/**
 * MilkDrop's settings, as the phone lays them out (`VisualizerSettings` in
 * `SettingsScreen.kt`, the MilkDrop part): the same lines, ranges and order,
 * under the phone's own stored names.
 *
 * Left out ([LEFT_OUT]), each for a reason:
 * - "Use projectM Visualizer": the song's page has the choice, as two chips.
 * - "Texture Size": the phone stores it and hands it to nothing.
 * - "Disable vsync" and the target rate's line about it: the picture is drawn
 *   off screen here, to no display's beat, so the rate is always the one set.
 * - "Show FPS", "Fullscreen", "Touch Waveform": not here yet.
 * - The line about Bluetooth sync: there is no such page here.
 * - The ambient block above them on the phone (opacity, black point, blend,
 *   hiding the cover): the phone player's own layers.
 */
internal object MilkDropKnobs {
    const val TAB = K.MILKDROP
    const val NO_PREVIEW = "visualizer_milkdrop_no_preview"
    const val GRAPHICS = "settings_visualizer_graphics"
    const val STATUS = "settings_engine_status"
    const val ROTATION = "settings_preset_rotation"
    const val RESET = "settings_reset_to_default"
    const val OFF = "state_off"
    const val FLAGGED = "settings_flagged_presets"
    const val DEFAULT_PRESET = "settings_default_preset"
    const val DEFAULT_AUTO = "settings_auto_select_bundled_preset"

    /** Plurals: how many presets are left out, and how many of those this PC flagged itself. */
    const val FLAGGED_SUMMARY = "settings_flagged_presets_summary"
    const val FLAGGED_HERE = "settings_flagged_presets_device"
    val pluralKeys: List<String> = listOf(FLAGGED_SUMMARY, FLAGGED_HERE)

    val graphics: List<MilkDropKnob> = listOf(
        MilkDropKnob("mesh_x", "settings_mesh_x", MilkDropSettings.MESH, { it.meshX }, { s, v -> s.copy(meshX = v) }),
        MilkDropKnob("mesh_y", "settings_mesh_y", MilkDropSettings.MESH, { it.meshY }, { s, v -> s.copy(meshY = v) }),
        MilkDropKnob(
            "target_fps", "settings_target_fps", MilkDropSettings.FPS, { it.targetFps }, { s, v -> s.copy(targetFps = v) },
            note = "settings_target_fps_free",
        ),
    )

    /** The three ways a preset changes by itself, in the phone's order, each with its name and what it does. */
    val modes: List<Triple<PresetRotationMode, String, String>> = listOf(
        Triple(PresetRotationMode.Off, OFF, "settings_rotation_off_desc"),
        Triple(PresetRotationMode.Timer, "settings_rotation_timer", "settings_rotation_timer_desc"),
        Triple(PresetRotationMode.Track, "settings_rotation_track", "settings_rotation_track_desc"),
    )

    val rotation: List<MilkDropKnob> = listOf(
        MilkDropKnob(
            "rotation_seconds", "settings_every_seconds", MilkDropSettings.SECONDS, { it.rotationSeconds }, { s, v -> s.copy(rotationSeconds = v) },
            // Only the timer has an interval to set.
            shown = { it.rotation == PresetRotationMode.Timer },
        ),
        MilkDropKnob(
            "sensitivity", "settings_sensitivity_value", MilkDropSettings.PERCENT, { it.sensitivity }, { s, v -> s.copy(sensitivity = v) },
            note = "settings_controls_intensity_high_epilepsy_warning",
        ),
        MilkDropKnob("brightness", "settings_brightness_value", MilkDropSettings.PERCENT, { it.brightness }, { s, v -> s.copy(brightness = v) }),
    )

    val knobs: List<MilkDropKnob> = graphics + rotation

    /** The phone's lines of that page that are not on this one. The class's note says why, one by one. */
    val LEFT_OUT: Set<String> = setOf(
        "settings_audio_visualizer",
        "settings_use_projectm_visualizer", "settings_use_the_native_opengl_renderer_when_the_bridge",
        "settings_texture_size",
        "settings_target_fps_vsync",
        "settings_bluetooth_sync_set_there",
        "settings_disable_vsync", "settings_let_the_visualizer_exceed_display_refresh_capped",
        "settings_show_fps", "settings_display_visualizer_framerate_counter",
        "settings_fullscreen", "settings_fill_screen_in_now_playing_visualizer_view",
        "settings_touch_waveform", "settings_draw_audio_waveforms_between_touch_points_on_the",
        // The phone's status line is its engine's badge and the pack's version; here it is what the engine says.
        "settings_engine_status_summary",
    )

    /** Every string this tab asks the table for: `DesktopStringsTest` holds them to all eight languages. */
    val stringKeys: List<String> =
        knobs.flatMap { listOfNotNull(it.label, it.note) } + modes.flatMap { listOf(it.second, it.third) } +
            listOf(TAB, NO_PREVIEW, GRAPHICS, STATUS, ROTATION, RESET, OFF, FLAGGED, DEFAULT_PRESET, DEFAULT_AUTO, K.MILKDROP_PREPARING, K.MILKDROP_UNAVAILABLE)
}

/**
 * MilkDrop's tab of the visual settings. No preview, as on the phone and for
 * the phone's reason: it draws in one place at a time, and that place is the
 * song's page.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.MilkDropTab(state: ShellState) {
    val scheme = MaterialTheme.colorScheme
    val shown = state.milkdropSettings
    val strings = LocalStrings.current
    Spacer(Modifier.height(4.dp))
    Text(
        str(MilkDropKnobs.NO_PREVIEW),
        style = MaterialTheme.typography.bodyMedium,
        color = scheme.onSurfaceVariant,
        modifier = Modifier.widthIn(max = 720.dp).testTag("milkdrop-no-preview"),
    )

    // Which preset MilkDrop opens on: the library, in the panel beside the page, with "none in particular" at its top.
    if (state.milkdrop != null) {
        Spacer(Modifier.height(12.dp))
        ActionSurface(
            onActivate = { state.openDefaultPreset() },
            shape = RoundedCornerShape(12.dp),
            role = Role.Button,
            modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).testTag("milkdrop-default-preset"),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(str(MilkDropKnobs.DEFAULT_PRESET), style = MaterialTheme.typography.bodyLarge, color = scheme.onBackground)
                Text(
                    state.defaultPreset?.second ?: str(MilkDropKnobs.DEFAULT_AUTO),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.testTag("milkdrop-default-preset-name"),
                )
            }
        }
    }

    // Presets that crashed this PC are never loaded. They can be forgiven here, say after a new graphics
    // driver; the row is there only while there are any, as on the phone.
    (state.milkdrop?.flagged as? FlaggedPresetStore)?.let { flagged ->
        val count = flagged.count
        if (count > 0) {
            Spacer(Modifier.height(12.dp))
            ActionSurface(
                onActivate = { flagged.forgive() },
                shape = RoundedCornerShape(12.dp),
                role = Role.Button,
                modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).testTag("milkdrop-flagged"),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(str(MilkDropKnobs.FLAGGED), style = MaterialTheme.typography.bodyLarge, color = scheme.onBackground)
                    Text(
                        strings.plural(MilkDropKnobs.FLAGGED_SUMMARY, count) + " " + strings.plural(MilkDropKnobs.FLAGGED_HERE, count),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.testTag("milkdrop-flagged-count"),
                    )
                }
            }
        }
    }

    VisualsSection(str(MilkDropKnobs.GRAPHICS))
    for (knob in MilkDropKnobs.graphics) Knob(state, knob, shown)
    state.milkdrop?.let { engine ->
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            Text(str(MilkDropKnobs.STATUS), style = MaterialTheme.typography.bodyLarge, color = scheme.onBackground)
            Text(
                when (val status = engine.status) {
                    MilkDropEngine.Status.Off -> str(MilkDropKnobs.OFF)
                    MilkDropEngine.Status.Preparing -> str(K.MILKDROP_PREPARING)
                    is MilkDropEngine.Status.Running -> status.drawnBy
                    is MilkDropEngine.Status.Unavailable -> str(K.MILKDROP_UNAVAILABLE, status.why)
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.testTag("milkdrop-status"),
            )
        }
    }

    VisualsSection(str(MilkDropKnobs.ROTATION))
    Text(
        str(MilkDropKnobs.modes.first { it.first == shown.rotation }.third),
        style = MaterialTheme.typography.bodyMedium,
        color = scheme.onSurfaceVariant,
        modifier = Modifier.testTag("milkdrop-rotation-note"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
    ) {
        for ((mode, name, _) in MilkDropKnobs.modes) {
            Choice(str(name), shown.rotation == mode, "milkdrop-rotation-${mode.key}") {
                state.changeMilkdrop(state.milkdropSettings.copy(rotation = mode))
            }
        }
    }
    for (knob in MilkDropKnobs.rotation) if (knob.shown(shown)) Knob(state, knob, shown)
}

@Composable
private fun Knob(state: ShellState, knob: MilkDropKnob, shown: MilkDropSettings) {
    val scheme = MaterialTheme.colorScheme
    val value = knob.get(shown).coerceIn(knob.range)
    val span = (knob.range.last - knob.range.first).toFloat()
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(
            str(knob.label, value),
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onBackground,
            maxLines = 1,
            modifier = Modifier.testTag("milkdrop-label-${knob.key}"),
        )
        ShellSlider(
            value = (value - knob.range.first) / span,
            // MilkDrop follows the hand; the file is written when it lets go.
            onValueChange = { at ->
                val whole = knob.range.first + (at.coerceIn(0f, 1f) * span).roundToInt()
                state.changeMilkdrop(knob.set(state.milkdropSettings, whole), keep = false)
            },
            onRelease = { state.keepMilkdrop() },
            keyStep = 1f / span,
            modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).testTag("milkdrop-${knob.key}"),
        )
        if (knob.note != null) {
            Text(str(knob.note), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}
