package tf.tryptify.desktop.pages

import tf.tryptify.desktop.shell.DesktopSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tf.monochrome.android.domain.model.PlayerGlassPreset
import tf.monochrome.android.domain.model.LinkArea
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.monochrome.android.domain.model.Spectrogram3DSettings
import tf.tryptify.desktop.visualizer.MilkDropSettings
import tf.tryptify.desktop.shell.ActionSurface
import tf.tryptify.desktop.shell.GlassPane
import tf.tryptify.desktop.shell.ScrollPage
import tf.tryptify.desktop.shell.ShellLayout
import tf.tryptify.desktop.shell.ShellSlider
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.focusRing
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.str
import kotlin.math.roundToInt

/**
 * One slider of the phone's Player Visuals Studio: its name and what it
 * says under it (the phone's own strings), its range (the phone's own), and
 * the field of [PlayerGlassSettings] it moves.
 */
internal class GlassKnob(
    val key: String,
    val label: String,
    val description: (LinkArea) -> String,
    val range: ClosedFloatingPointRange<Float>,
    val get: (PlayerGlassSettings) -> Float,
    val set: (PlayerGlassSettings, Float) -> PlayerGlassSettings,
    /** How the value reads beside the name. */
    val show: Show = Show.Percent,
    /** Whole numbers only: the bevel's sample rings. */
    val whole: Boolean = false,
) {
    enum class Show { Percent, Number, Dp, Degrees, Samples }

    constructor(
        key: String,
        label: String,
        description: String,
        range: ClosedFloatingPointRange<Float>,
        get: (PlayerGlassSettings) -> Float,
        set: (PlayerGlassSettings, Float) -> PlayerGlassSettings,
        show: Show = Show.Percent,
        whole: Boolean = false,
    ) : this(key, label, { description }, range, get, set, show, whole)
}

/**
 * The phone's glass settings, as its Studio lays them out
 * (`PlayerGlassTab` in `LyricsFxStudioScreen.kt`): the same sections, names,
 * ranges and order. Three of the phone's are left out because a PC has
 * nothing for them yet: the tilt (no gravity sensor), and the mini player's
 * progress line and the glass scrubber (the phone's own seek bars).
 */
internal object GlassKnobs {
    const val SECTION_BODY = "fx_glass_body"
    const val SECTION_SHAPE = "fx_shape_bevel"
    const val SECTION_LIGHT = "fx_light_reflections"
    const val SECTION_SHADOW = "fx_drop_shadow"
    const val SECTION_QUALITY = "fx_quality"

    val sections: List<Pair<String, List<GlassKnob>>> = listOf(
        SECTION_BODY to listOf(
            GlassKnob(
                "bodyOpacity", "fx_glass_opacity", "fx_lower_makes_the_buttons_more_see_through_0_body",
                0f..1f, { it.bodyOpacity }, { g, v -> g.copy(bodyOpacity = v) },
            ),
            GlassKnob(
                "frost", "fx_frosted_blur", "fx_frosts_the_glass_from_clear_to_misted",
                0f..1f, { it.frost }, { g, v -> g.copy(frost = v) },
            ),
            GlassKnob(
                "hazeBlurDp", "fx_backdrop_blur",
                { if (it == LinkArea.PLAYER) "fx_backdrop_blur_player" else "fx_backdrop_blur_panels" },
                0f..80f, { it.hazeBlurDp }, { g, v -> g.copy(hazeBlurDp = v) }, GlassKnob.Show.Dp,
            ),
            GlassKnob(
                "hazeTint", "fx_backdrop_tint", "fx_strength_of_the_frost_layer_s_darkening",
                0f..2f, { it.hazeTint }, { g, v -> g.copy(hazeTint = v) },
            ),
            GlassKnob(
                "surfaceMotion", "fx_surface_motion", "fx_swell_edge_ripple_and_glint_on_the_glass_surface",
                0f..1f, { it.surfaceMotion }, { g, v -> g.copy(surfaceMotion = v) },
            ),
        ),
        SECTION_SHAPE to listOf(
            GlassKnob(
                "roundness", "fx_roundness", "fx_rolls_the_glass_edge_from_a_sharp_bevel_to_a",
                0.5f..2f, { it.roundness }, { g, v -> g.copy(roundness = v) }, GlassKnob.Show.Number,
            ),
            GlassKnob(
                "depth", "fx_depth_profondeur", "fx_how_thick_and_deep_the_relief_reads_higher_pops",
                0.5f..2f, { it.depth }, { g, v -> g.copy(depth = v) }, GlassKnob.Show.Number,
            ),
            GlassKnob(
                "refraction", "fx_refraction", "fx_how_hard_the_beveled_edges_lens_the_backdrop",
                0f..0.4f, { it.refraction }, { g, v -> g.copy(refraction = v) }, GlassKnob.Show.Number,
            ),
            GlassKnob(
                "dispersion", "fx_chromatic_aberration", "fx_colour_fringing_at_the_refracting_edges",
                0f..2f, { it.dispersion }, { g, v -> g.copy(dispersion = v) },
            ),
        ),
        SECTION_LIGHT to listOf(
            GlassKnob(
                "lightAngleDeg", "fx_light_angle", "fx_direction_the_key_light_comes_from_and_where_the",
                0f..360f, { it.lightAngleDeg }, { g, v -> g.copy(lightAngleDeg = v) }, GlassKnob.Show.Degrees,
            ),
            GlassKnob(
                "rimBrightness", "fx_edge_highlight", "fx_brightness_of_the_specular_glass_rim",
                0f..2f, { it.rimBrightness }, { g, v -> g.copy(rimBrightness = v) },
            ),
            GlassKnob(
                "edgeWidth", "fx_edge_width", "fx_reflective_rim_thin_crisp_edge_to_a_broad_glassy",
                0f..1f, { it.edgeWidth }, { g, v -> g.copy(edgeWidth = v) },
            ),
            GlassKnob(
                "reflection", "fx_reflection", "fx_how_much_of_the_room_environment_reflection",
                0f..2f, { it.reflection }, { g, v -> g.copy(reflection = v) },
            ),
            GlassKnob(
                "gloss", "fx_gloss", "fx_highlight_polish_soft_frosted_wide_glint_to_a",
                0f..1f, { it.gloss }, { g, v -> g.copy(gloss = v) },
            ),
        ),
        SECTION_SHADOW to listOf(
            GlassKnob(
                "shadowDepth", "fx_shadow_depth", "fx_drop_shadow_under_the_glass_buttons_and_dock",
                0f..1f, { it.shadowDepth }, { g, v -> g.copy(shadowDepth = v) },
            ),
            GlassKnob(
                "shadowSoftness", "fx_shadow_softness", "fx_blur_spread_of_the_drop_shadow",
                0f..1f, { it.shadowSoftness }, { g, v -> g.copy(shadowSoftness = v) },
            ),
            GlassKnob(
                "shadowTint", "fx_shadow_tint", "fx_colour_of_the_drop_shadow_neutral_black_to",
                0f..1f, { it.shadowTint }, { g, v -> g.copy(shadowTint = v) },
            ),
        ),
        SECTION_QUALITY to listOf(
            GlassKnob(
                "sampleRings", "fx_per_pixel_samples", "fx_bevel_quality_vs_gpu_cost",
                1f..3f, { it.sampleRings.toFloat() }, { g, v -> g.copy(sampleRings = v.roundToInt()) },
                GlassKnob.Show.Samples, whole = true,
            ),
        ),
    )

    const val TITLE = "settings_player_visuals_studio"
    const val TAB_PLAYER = "fx_player"
    const val TAB_PANELS = "fx_ui_panels"
    const val THEMES = "fx_themes"
    const val SWITCH = "fx_liquid_glass_toggle"
    const val REMOVE = "settings_remove_liquid_glass"
    const val REMOVE_NOTE = "settings_flat_opaque_surfaces_instead_of_blurred"
    const val RESET = "fx_reset_to_defaults"
    const val SAMPLES = "fx_samples_value"

    /** Every string this page asks the table for: `DesktopStringsTest` holds them to all eight languages. */
    val stringKeys: List<String> =
        sections.flatMap { (title, knobs) ->
            listOf(title) + knobs.flatMap { listOf(it.label, it.description(LinkArea.PLAYER), it.description(LinkArea.PANELS)) }
        } + listOf(TITLE, TAB_PLAYER, TAB_PANELS, THEMES, SWITCH, REMOVE, REMOVE_NOTE, RESET, SAMPLES) + ShelfWords.GLASS.all + TintWords.all
}

/**
 * The phone's Player Visuals Studio, for its two glass materials: the
 * frame's ("UI panels") and the player's. The same themes, the same sliders
 * over the same ranges, on the same stored settings; and there is no
 * preview, because the window round this page is the glass being changed.
 * The lyrics' tab ([LyricsSettings]) and the 3D spectrogram's
 * ([SpectrogramSettings]) do have one each: those views are on another page.
 * MilkDrop's ([MilkDropTab]) has none, as on the phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VisualsPage(state: ShellState, layout: ShellLayout) {
    var tab by state::visualsTab
    val player = tab == 1
    val area = if (player) LinkArea.PLAYER else LinkArea.PANELS
    val glass = state.glassOf(area)
    ScrollPage(layout) {
        // Which part of the look.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 8.dp),
        ) {
            Choice(str(GlassKnobs.TAB_PANELS), tab == 0, "visuals-tab-panels") { tab = 0 }
            Choice(str(GlassKnobs.TAB_PLAYER), tab == 1, "visuals-tab-player") {
                tab = 1
                // The player's glass is on the panel beside the page: show it,
                // where it is beside the page. On a narrower window the panel
                // covers the page, sliders and all.
                if (layout.sidePanelFits) state.panelOpen = true
            }
            Choice(str(LyricsKnobs.TAB), tab == 3, "visuals-tab-lyrics") { tab = 3 }
            Choice(str(SpectrogramKnobs.TAB), tab == 2, "visuals-tab-spectrogram") { tab = 2 }
            Choice(str(MilkDropKnobs.TAB), tab == 4, "visuals-tab-milkdrop") { tab = 4 }
        }
        if (tab == 4) {
            Spacer(Modifier.height(16.dp))
            MilkDropTab(state)
            Spacer(Modifier.height(24.dp))
            Choice(str(MilkDropKnobs.RESET), false, "milkdrop-reset") { state.changeMilkdrop(MilkDropSettings()) }
            return@ScrollPage
        }
        if (tab == 3) {
            Spacer(Modifier.height(16.dp))
            LyricsSettings(state)
            Spacer(Modifier.height(24.dp))
            // Back to the look as shipped. What is the listener's own (quality, sync) stays, as on the phone.
            Choice(str(LyricsKnobs.RESET), false, "lyrics-reset") {
                state.changeLyricsFx(LyricsFxSettings.DEFAULT.withPersonalFrom(state.lyricsFx))
            }
            return@ScrollPage
        }
        if (tab == 2) {
            Spacer(Modifier.height(16.dp))
            SpectrogramSettings(state)
            Spacer(Modifier.height(24.dp))
            // Back to the look as shipped. Quality is the listener's own and stays, as on the phone.
            Choice(str(SpectrogramKnobs.RESET), false, "spectro-reset") {
                state.changeSpectrogram(Spectrogram3DSettings.DEFAULT.withPersonalFrom(state.spectrogram))
            }
            return@ScrollPage
        }
        Spacer(Modifier.height(16.dp))
        SwitchRow(
            title = str(GlassKnobs.REMOVE),
            note = str(GlassKnobs.REMOVE_NOTE),
            checked = state.removeGlass,
            tag = "visuals-remove",
            onChange = { state.chooseRemoveGlass(it) },
        )
        SwitchRow(
            title = str(GlassKnobs.SWITCH),
            note = null,
            checked = glass.enabled,
            enabled = !state.removeGlass,
            tag = "visuals-enabled",
            onChange = { state.changeGlass(area, glass.copy(enabled = it)) },
        )

        ThemeShelf(
            words = ShelfWords.GLASS,
            tag = "visuals",
            builtIn = PlayerGlassSettings.PRESETS.map { it.first },
            saved = state.glassThemes.map { it.name },
            selected = { name, saved -> themeNamed(state, name, saved)?.let { glass.matchesPreset(it) } == true },
            // A theme is the material alone: the listener's own tint and quality stay.
            onApply = { name, saved ->
                themeNamed(state, name, saved)?.let { state.changeGlass(area, it.withPersonalFrom(glass).copy(enabled = glass.enabled)) }
            },
            onSave = { state.saveGlassTheme(area, it) },
            onImport = state::importGlassTheme,
            codeOf = { name -> state.glassThemes.firstOrNull { it.name == name }?.let(PlayerGlassPreset::encode) },
            onDelete = state::deleteGlassTheme,
        )
        // The glass's own colour: the listener's, whatever the theme.
        TintPicker(glass.tintColor, MaterialTheme.colorScheme.primary) { state.changeGlass(area, state.glassOf(area).copy(tintColor = it)) }

        for ((title, knobs) in GlassKnobs.sections) {
            VisualsSection(str(title))
            for (knob in knobs) {
                KnobRow(
                    knob,
                    area,
                    glass,
                    // The window follows the hand; the file is written when it lets go.
                    onChange = { value -> state.changeGlass(area, knob.set(state.glassOf(area), value), keep = false) },
                    onLetGo = { state.keepGlass(area) },
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        // The look a new install of this build starts with.
        Choice(str(GlassKnobs.RESET), false, "visuals-reset") { state.changeGlass(area, DesktopSettings.firstGlass(area)) }
    }
}

@Composable
internal fun VisualsSection(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 28.dp, bottom = 10.dp),
    )
}

/** A chip of the frame's glass that is one of several: a tab, a theme. */
@Composable
internal fun Choice(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    GlassPane(corner = 18.dp, shadow = false) {
        val scheme = MaterialTheme.colorScheme
        ActionSurface(
            onActivate = onClick,
            shape = shape,
            role = Role.RadioButton,
            modifier = Modifier
                .height(36.dp)
                .background(if (selected) scheme.primary.copy(alpha = 0.22f) else Color.Transparent, shape)
                .semantics { this.selected = selected }
                .testTag(tag),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) scheme.primary else scheme.onSurface,
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
internal fun SwitchRow(
    title: String,
    note: String?,
    checked: Boolean,
    tag: String,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = scheme.onBackground)
            if (note != null) {
                Text(note, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(16.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            // Off, Material's own track is the page's colour on a dark theme: a switch nobody can see.
            colors = SwitchDefaults.colors(
                uncheckedTrackColor = scheme.onSurface.copy(alpha = 0.12f),
                uncheckedBorderColor = scheme.onSurface.copy(alpha = 0.45f),
                uncheckedThumbColor = scheme.onSurface.copy(alpha = 0.7f),
            ),
            modifier = Modifier.focusRing(RoundedCornerShape(16.dp)).testTag(tag),
        )
    }
}

@Composable
private fun KnobRow(
    knob: GlassKnob,
    area: LinkArea,
    glass: PlayerGlassSettings,
    onChange: (Float) -> Unit,
    onLetGo: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val strings = LocalStrings.current
    val value = knob.get(glass).coerceIn(knob.range)
    val span = knob.range.endInclusive - knob.range.start
    fun toValue(fraction: Float): Float {
        val raw = knob.range.start + fraction.coerceIn(0f, 1f) * span
        return if (knob.whole) raw.roundToInt().toFloat() else raw
    }
    val shown = when (knob.show) {
        GlassKnob.Show.Percent -> "${(value * 100).toInt()}%"
        GlassKnob.Show.Number -> "%.2f".format(value)
        GlassKnob.Show.Dp -> "%.0f dp".format(value)
        GlassKnob.Show.Degrees -> "${value.toInt()}°"
        GlassKnob.Show.Samples -> value.roundToInt().let { rings ->
            strings.format(GlassKnobs.SAMPLES, rings, when (rings) { 1 -> 5; 2 -> 9; else -> 13 })
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                str(knob.label),
                style = MaterialTheme.typography.bodyLarge,
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(shown, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant, modifier = Modifier.testTag("knob-value-${knob.key}"))
        }
        ShellSlider(
            value = if (span > 0f) (value - knob.range.start) / span else 0f,
            onValueChange = { onChange(toValue(it)) },
            // Kept whether the hand let go or Windows took the touch away: the glass already shows it.
            onRelease = { onLetGo() },
            keyStep = if (knob.whole) 1f / span else 0.02f,
            modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).testTag("knob-${knob.key}"),
        )
        Text(str(knob.description(area)), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
}

private fun themeNamed(state: ShellState, name: String, saved: Boolean): PlayerGlassSettings? =
    if (saved) state.glassThemes.firstOrNull { it.name == name }?.settings else PlayerGlassSettings.PRESETS.firstOrNull { it.first == name }?.second
