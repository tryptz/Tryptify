package tf.tryptify.desktop.pages

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import tf.monochrome.android.domain.model.LyricsFxPreset
import tf.monochrome.android.ui.player.AlbumColors
import tf.monochrome.android.domain.model.LinkArea
import tf.monochrome.android.domain.model.LyricLine
import tf.monochrome.android.domain.model.Lyrics
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.ui.player.GodRayGeometry
import tf.monochrome.android.ui.player.LyricsHeroBox
import tf.monochrome.android.ui.player.PlayerBlurredArtBackground
import tf.tryptify.desktop.player.LyricSceneBox
import tf.tryptify.desktop.player.rememberCover
import tf.tryptify.desktop.player.rememberLyrics
import tf.tryptify.desktop.shell.ShellSlider
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import tf.tryptify.desktop.strings.str
import java.util.Locale
import kotlin.math.roundToInt

/** One control of the phone's lyric page: a slider, a switch, or one of several. */
internal sealed class LyricsControl(
    val key: String,
    val label: String,
    val description: String?,
    /** Whether the phone shows it with these settings: it hides what tunes something that is switched off. */
    val shownFor: (LyricsFxSettings) -> Boolean,
)

internal class LyricsKnob(
    key: String,
    label: String,
    description: String?,
    val range: ClosedFloatingPointRange<Float>,
    val get: (LyricsFxSettings) -> Float,
    val set: (LyricsFxSettings, Float) -> LyricsFxSettings,
    /** How the value reads beside the name, as the phone writes it. */
    val show: (LyricsFxSettings, StringTable) -> String,
    /** Whole numbers only. */
    val whole: Boolean = false,
    shownFor: (LyricsFxSettings) -> Boolean = { true },
) : LyricsControl(key, label, description, shownFor)

internal class LyricsSwitch(
    key: String,
    label: String,
    description: String?,
    val get: (LyricsFxSettings) -> Boolean,
    val set: (LyricsFxSettings, Boolean) -> LyricsFxSettings,
    shownFor: (LyricsFxSettings) -> Boolean = { true },
) : LyricsControl(key, label, description, shownFor)

internal class LyricsChoice(
    key: String,
    label: String,
    description: String?,
    val options: List<String>,
    val get: (LyricsFxSettings) -> Int,
    val set: (LyricsFxSettings, Int) -> LyricsFxSettings,
    shownFor: (LyricsFxSettings) -> Boolean = { true },
) : LyricsControl(key, label, description, shownFor)

/**
 * The phone's lyric settings, as its Studio lays them out (the Lyrics tab of
 * `LyricsFxStudioScreen.kt`, and `LyricsGodRaysControls.kt`): the same
 * sections, names, ranges, readings and order, on the same stored settings,
 * and hidden when the phone hides them.
 *
 * Left out, because a PC has nothing for them: the two "tilt reactivity"
 * sliders (no gravity sensor), the motion blur (`cpp/motion` is not built
 * for Windows; the phone greys it where it cannot run), the visualizer under
 * the lyrics (the 3D spectrogram is under them here), the lyric font (none
 * can be imported yet), the Bluetooth sync note and the CRT effect. The
 * light's direction has its two sliders and not yet the dome to drag, and a
 * curve is set with the slider and the arrow keys, without the phone's
 * tenth-of-a-degree buttons. `LyricsSettingsTest` reads the phone's pages
 * and holds this list to them.
 */
internal object LyricsKnobs {
    const val TAB = "mode_lyrics"
    const val THEMES = "visualizer_presets"
    const val RESET = "fx_reset_to_defaults"
    const val MATCH = "fx_match_player_glass"
    const val MATCH_NOTE = "fx_match_player_glass_desc"
    const val SAMPLES = "fx_god_ray_samples_value"
    const val SECTION_GLASS = "fx_liquid_glass"

    /** The preview's own words while no song with words plays: the phone's. */
    val SAMPLE_LINES = listOf("fx_preview_lyric_1", "fx_preview_lyric_2", "fx_preview_lyric_3", "fx_preview_lyric_4")

    /** The phone's sliders named here as left out, by their titles. */
    val LEFT_OUT_SLIDERS = listOf("fx_motion_blur", "fx_tilt_reactivity")
    val LEFT_OUT_SWITCHES = listOf("fx_visualizer_under_lyrics", "fx_custom_lyrics_font")

    private fun String.us(vararg args: Any?): String = String.format(Locale.US, this, *args)
    private fun percent(v: Float) = "${(v * 100).toInt()}%"
    private fun rounded(v: Float) = "${(v * 100).roundToInt()}%"
    private fun offBelow(limit: Float, v: Float) = if (v < limit) " (off)" else ""
    private fun degrees(v: Float) = "%.1f°".us(v) + offBelow(0.05f, v)

    private val always: (LyricsFxSettings) -> Boolean = { true }
    private val rays: (LyricsFxSettings) -> Boolean = { it.godRays }

    private fun knob(
        key: String,
        label: String,
        description: String?,
        range: ClosedFloatingPointRange<Float>,
        get: (LyricsFxSettings) -> Float,
        set: (LyricsFxSettings, Float) -> LyricsFxSettings,
        whole: Boolean = false,
        shownFor: (LyricsFxSettings) -> Boolean = always,
        show: (Float) -> String,
    ) = LyricsKnob(key, label, description, range, get, set, { s, _ -> show(get(s)) }, whole, shownFor)

    val sections: List<Pair<String, List<LyricsControl>>> = listOf(
        "fx_typography" to listOf(
            knob("fontSizeSp", "fx_font_size", null, 14f..64f, { it.fontSizeSp }, { s, v -> s.copy(fontSizeSp = v) }) { "%.0f sp".us(it) },
            knob("letterSpacingSp", "fx_letter_spacing", null, -1f..1f, { it.letterSpacingSp }, { s, v -> s.copy(letterSpacingSp = v) }) { "%.2f sp".us(it) },
            knob(
                "edgeMarginDp", "fx_edge_margin", "fx_side_spacing_between_the_lyrics_and_the_screen", 0f..48f,
                { it.edgeMarginDp }, { s, v -> s.copy(edgeMarginDp = v) },
            ) { "%.0f dp".us(it) },
            knob(
                "maxWrapLines", "fx_lines_per_block", "fx_how_many_rows_a_long_line_may_wrap_to_before_it", 1f..3f,
                { it.maxWrapLines.toFloat() }, { s, v -> s.copy(maxWrapLines = v.roundToInt()) }, whole = true,
            ) { "${it.roundToInt()}" + if (it.roundToInt() == 1) " (no wrap)" else "" },
            LyricsChoice(
                "lineAlign", "fx_line_align", null, listOf("fx_line_align_center", "fx_line_align_start"),
                { if (it.lineAlign == LyricsFxSettings.ALIGN_START) 1 else 0 },
                { s, i -> s.copy(lineAlign = if (i == 1) LyricsFxSettings.ALIGN_START else LyricsFxSettings.ALIGN_CENTER) },
            ),
            knob("softFocus", "fx_soft_focus", "fx_soft_focus_summary", 0f..1f, { it.softFocus }, { s, v -> s.copy(softFocus = v) }) {
                percent(it) + offBelow(0.01f, it)
            },
        ),
        "fx_3d_letter_wave" to listOf(
            knob("rotationDegrees", "fx_tilt", null, 0f..25f, { it.rotationDegrees }, { s, v -> s.copy(rotationDegrees = v) }) {
                "%.0f°".us(it) + offBelow(0.5f, it)
            },
            knob("waveSpeed", "fx_wave_speed", null, 0.25f..3f, { it.waveSpeed }, { s, v -> s.copy(waveSpeed = v) }) { "%.2fx".us(it) },
            knob(
                "wavePhaseStep", "fx_wave_tightness", "fx_low_one_smooth_ribbon_high_choppy_per_letter", 0.05f..0.9f,
                { it.wavePhaseStep }, { s, v -> s.copy(wavePhaseStep = v) },
            ) { "%.2f rad/letter".us(it) },
            knob("waveTravelDp", "fx_wave_travel", null, 0f..8f, { it.waveTravelDp }, { s, v -> s.copy(waveTravelDp = v) }) { "%.1f dp".us(it) },
            knob("shadowDepth", "fx_shadow_depth", "fx_lyric_shadow_desc", 0f..1f, { it.shadowDepth }, { s, v -> s.copy(shadowDepth = v) }, show = ::percent),
            // Two angles, as the phone's: moving the first pins the sides where they are drawn.
            knob(
                "curvatureDeg", "fx_curvature", "fx_curvature_desc", 0f..75f,
                { it.curvatureDeg }, { s, v -> s.copy(curvatureDeg = v, curvatureSideDeg = s.effectiveCurvatureSideDeg) }, show = ::degrees,
            ),
            knob(
                "curvatureSideDeg", "fx_curvature_sides", "fx_curvature_sides_desc", 0f..75f,
                { it.effectiveCurvatureSideDeg }, { s, v -> s.copy(curvatureSideDeg = v) }, show = ::degrees,
            ),
            LyricsChoice(
                "curvatureTarget", "fx_curve_target", null, listOf("fx_curve_all", "fx_curve_line", "fx_curve_word"),
                { it.curvatureTarget }, { s, i -> s.copy(curvatureTarget = i) },
            ),
        ),
        "fx_beat_engine" to listOf(
            knob("bassReact", "fx_bass_reaction", "fx_master_intensity_for_pump_and_glow", 0f..1f, { it.bassReact }, { s, v -> s.copy(bassReact = v) }) {
                percent(it) + offBelow(0.01f, it)
            },
            knob("pumpAmount", "fx_pump_amount", null, 0f..0.25f, { it.pumpAmount }, { s, v -> s.copy(pumpAmount = v) }) { "+" + percent(it) },
            knob("attackMs", "fx_attack", "fx_how_fast_the_pulse_snaps_onto_a_kick", 4f..60f, { it.attackMs }, { s, v -> s.copy(attackMs = v) }) { "%.0f ms".us(it) },
            knob("releaseMs", "fx_release", "fx_how_long_the_pulse_holds_through_a_kick", 40f..500f, { it.releaseMs }, { s, v -> s.copy(releaseMs = v) }) {
                "%.0f ms".us(it)
            },
            knob("bounce", "fx_bounce", "fx_spring_overshoot_0_tracks_stiffly_100_rings_like", 0f..1f, { it.bounce }, { s, v -> s.copy(bounce = v) }, show = ::percent),
        ),
        "fx_glow" to listOf(
            knob("glowRadiusDp", "settings_glow_radius", null, 0f..160f, { it.glowRadiusDp }, { s, v -> s.copy(glowRadiusDp = v) }) { "+%.0f dp".us(it) },
            knob("glowBrightness", "settings_glow_brightness", null, 0f..0.6f, { it.glowBrightness }, { s, v -> s.copy(glowBrightness = v) }, show = ::percent),
        ),
        SECTION_GLASS to listOf(
            LyricsSwitch(
                "liquidGlass", "fx_liquid_glass_toggle", "fx_refractive_glass_relight_of_the_lyric_surface",
                { it.liquidGlass }, { s, on -> s.copy(liquidGlass = on) },
            ),
            knob(
                "glassBodyOpacity", "fx_glass_opacity", "fx_lower_lets_more_of_the_backdrop_read_through_the", 0.2f..1f,
                { it.glassBodyOpacity }, { s, v -> s.copy(glassBodyOpacity = v) }, show = ::percent,
            ),
            knob(
                "glassRefraction", "fx_refraction", "fx_how_hard_the_beveled_edges_lens_the_backdrop", 0f..0.4f,
                { it.glassRefraction }, { s, v -> s.copy(glassRefraction = v) },
            ) { "%.2f".us(it) },
            knob(
                "glassRimBrightness", "fx_edge_highlight", "fx_brightness_of_the_specular_glass_rim", 0f..2f,
                { it.glassRimBrightness }, { s, v -> s.copy(glassRimBrightness = v) }, show = ::percent,
            ),
            knob(
                "glassDispersion", "fx_chromatic_aberration", "fx_colour_fringing_where_the_edges_refract", 0f..2f,
                { it.glassDispersion }, { s, v -> s.copy(glassDispersion = v) }, show = ::percent,
            ),
            knob(
                "glassSampleRings", "fx_bevel_samples", "fx_shader_taps_per_pixel_higher_smoother_glass", 1f..3f,
                { it.glassSampleRings.toFloat() }, { s, v -> s.copy(glassSampleRings = v.roundToInt()) }, whole = true,
            ) { "${1 + 4 * it.roundToInt()} taps/px" },
        ),
        "fx_shape_bevel" to listOf(
            knob(
                "glassRoundness", "fx_roundness", "fx_rolls_the_glass_edge_from_a_sharp_bevel_to_a", 0.5f..2f,
                { it.glassRoundness }, { s, v -> s.copy(glassRoundness = v) },
            ) { "%.2f".us(it) },
            knob("glassDepth", "fx_depth_profondeur", "fx_lyric_depth_desc", 0.5f..2f, { it.glassDepth }, { s, v -> s.copy(glassDepth = v) }) { "%.2f".us(it) },
            knob(
                "glassFrost", "fx_frosted_blur", "fx_frosts_the_glass_from_clear_to_misted", 0f..1f,
                { it.glassFrost }, { s, v -> s.copy(glassFrost = v) }, show = ::percent,
            ),
        ),
        "fx_light_reflections" to listOf(
            knob(
                "glassLightAngleDeg", "fx_light_angle", "fx_direction_the_key_light_comes_from_and_where_the", 0f..360f,
                { it.glassLightAngleDeg }, { s, v -> s.copy(glassLightAngleDeg = v) },
            ) { "${it.toInt()}°" },
            knob(
                "glassEdgeWidth", "fx_edge_width", "fx_reflective_rim_thin_crisp_edge_to_a_broad_glassy", 0f..1f,
                { it.glassEdgeWidth }, { s, v -> s.copy(glassEdgeWidth = v) }, show = ::percent,
            ),
            knob(
                "glassReflection", "fx_reflection", "fx_how_much_of_the_room_environment_reflection", 0f..2f,
                { it.glassReflection }, { s, v -> s.copy(glassReflection = v) }, show = ::percent,
            ),
            knob(
                "glassGloss", "fx_gloss", "fx_highlight_polish_soft_frosted_wide_glint_to_a", 0f..1f,
                { it.glassGloss }, { s, v -> s.copy(glassGloss = v) }, show = ::percent,
            ),
            knob(
                "glassSurfaceMotion", "fx_surface_motion", "fx_swell_edge_ripple_and_glint_on_the_glass_surface", 0f..1f,
                { it.glassSurfaceMotion }, { s, v -> s.copy(glassSurfaceMotion = v) }, show = ::percent,
            ),
        ),
        "fx_god_rays" to listOf(
            LyricsSwitch("godRays", "fx_god_rays", "fx_god_rays_desc", { it.godRays }, { s, on -> s.copy(godRays = on) }),
            // Everything below tunes rays that are not drawn while they are off.
            LyricsSwitch(
                "godRayFade", "fx_god_ray_transition", "fx_god_ray_transition_on_desc",
                { it.godRayFade }, { s, on -> s.copy(godRayFade = on) }, rays,
            ),
            knob(
                "godRayFadeMs", "fx_god_ray_transition_time", "fx_god_ray_transition_desc", 0f..1000f,
                { it.godRayFadeMs }, { s, v -> s.copy(godRayFadeMs = v) }, shownFor = { it.godRays && it.godRayFade },
            ) { "%.0f ms".us(it) },
            LyricsChoice(
                "godRayHold", "fx_god_ray_word_end", "fx_god_ray_word_end_desc", listOf("fx_god_ray_word_end_fade", "fx_god_ray_word_end_keep"),
                { if (it.godRayHold) 1 else 0 }, { s, i -> s.copy(godRayHold = i == 1) }, rays,
            ),
            LyricsChoice(
                "godRaySource", "fx_god_ray_source", "fx_god_ray_source_desc", listOf("fx_god_ray_source_letters", "fx_god_ray_source_backlight"),
                { it.godRaySource }, { s, i -> s.copy(godRaySource = i) }, rays,
            ),
            LyricsChoice(
                "godRaysOnTop", "fx_god_ray_layer", null, listOf("fx_god_ray_under", "fx_god_ray_on_top"),
                { if (it.godRaysOnTop) 1 else 0 }, { s, i -> s.copy(godRaysOnTop = i == 1) }, rays,
            ),
            LyricsSwitch(
                "godRaysAllLyrics", "fx_god_ray_all_lyrics", "fx_god_ray_all_lyrics_desc",
                { it.godRaysAllLyrics }, { s, on -> s.copy(godRaysAllLyrics = on) }, rays,
            ),
            // Every lyric shining leaves no single word to follow.
            LyricsSwitch(
                "godRaysFollowWord", "fx_god_ray_follow_word", "fx_god_ray_follow_word_desc",
                { it.godRaysFollowWord }, { s, on -> s.copy(godRaysFollowWord = on) }, { it.godRays && !it.godRaysAllLyrics },
            ),
            knob(
                "glassRayCatch", "fx_god_ray_glass_catch", "fx_god_ray_glass_catch_desc", 0f..1f,
                { it.glassRayCatch }, { s, v -> s.copy(glassRayCatch = v) }, shownFor = rays, show = ::rounded,
            ),
            knob(
                "godRayAzimuthDeg", "fx_god_ray_azimuth", "fx_god_ray_azimuth_desc", 0f..360f,
                { it.godRayAzimuthDeg }, { s, v -> s.copy(godRayAzimuthDeg = v) }, shownFor = rays,
            ) { "${it.roundToInt()}°" },
            knob(
                "godRayElevationDeg", "fx_god_ray_elevation", "fx_god_ray_elevation_desc", 0f..90f,
                { it.godRayElevationDeg }, { s, v -> s.copy(godRayElevationDeg = v) }, shownFor = rays,
            ) { "${it.roundToInt()}°" },
            knob(
                "godRayExposure", "fx_god_ray_exposure", "fx_god_ray_exposure_desc", 0f..1.5f,
                { it.godRayExposure }, { s, v -> s.copy(godRayExposure = v) }, shownFor = rays, show = ::rounded,
            ),
            knob(
                "godRayDensity", "fx_god_ray_length", "fx_god_ray_length_desc", 0.2f..1f,
                { it.godRayDensity }, { s, v -> s.copy(godRayDensity = v) }, shownFor = rays, show = ::rounded,
            ),
            knob(
                "godRayDecay", "fx_god_ray_decay", "fx_god_ray_decay_desc", 0.85f..1f,
                { it.godRayDecay }, { s, v -> s.copy(godRayDecay = v) }, shownFor = rays,
            ) { "%.3f".us(it) },
            knob(
                "godRaySunSize", "fx_god_ray_sun_size", null, 0.03f..0.3f,
                { it.godRaySunSize }, { s, v -> s.copy(godRaySunSize = v) },
                shownFor = { it.godRays && it.godRaySource == LyricsFxSettings.GOD_RAYS_BACKLIGHT }, show = ::rounded,
            ),
            knob(
                "godRayShimmer", "fx_god_ray_dust", "fx_god_ray_dust_desc", 0f..1f,
                { it.godRayShimmer }, { s, v -> s.copy(godRayShimmer = v) }, shownFor = rays, show = ::rounded,
            ),
            knob(
                "godRayBeat", "fx_god_ray_beat", "fx_god_ray_beat_desc", 0f..1f,
                { it.godRayBeat }, { s, v -> s.copy(godRayBeat = v) }, shownFor = rays, show = ::rounded,
            ),
            knob(
                "godRaySpinDps", "fx_god_ray_orbit", "fx_god_ray_orbit_desc", -45f..45f,
                { it.godRaySpinDps }, { s, v -> s.copy(godRaySpinDps = v) }, shownFor = rays,
            ) { "%+.0f°/s".us(it) },
            knob(
                "godRaySway", "fx_god_ray_sway", "fx_god_ray_sway_desc", 0f..1f,
                { it.godRaySway }, { s, v -> s.copy(godRaySway = v) }, shownFor = rays, show = ::rounded,
            ),
            LyricsKnob(
                "godRayQuality", "fx_quality", "fx_god_ray_quality_desc", 1f..4f,
                { it.godRayQuality.toFloat() }, { s, v -> s.copy(godRayQuality = v.roundToInt()) },
                { s, strings -> strings.format(SAMPLES, GodRayGeometry.samplesFor(s.godRayQuality)) },
                whole = true, shownFor = rays,
            ),
        ),
        "fx_anti_aliasing" to listOf(
            LyricsSwitch(
                "fxaa", "fx_anti_aliasing_fxaa", "fx_smooths_jagged_edges_on_the_3d_letters_and_glass",
                { it.fxaa }, { s, on -> s.copy(fxaa = on) },
            ),
            knob(
                "fxaaStrength", "fx_aa_strength", "fx_how_hard_edges_are_smoothed_higher_softens_more", 0f..1f,
                { it.fxaaStrength }, { s, v -> s.copy(fxaaStrength = v) }, shownFor = { it.fxaa }, show = ::percent,
            ),
        ),
    )

    val controls: List<LyricsControl> = sections.flatMap { it.second }

    /** Every string this tab asks the table for: `DesktopStringsTest` holds them to all eight languages. */
    val stringKeys: List<String> =
        sections.map { it.first } +
            controls.flatMap { c -> listOfNotNull(c.label, c.description) + ((c as? LyricsChoice)?.options ?: emptyList()) } +
            SAMPLE_LINES + listOf(TAB, THEMES, RESET, MATCH, MATCH_NOTE, SAMPLES) + ShelfWords.LYRICS.all
}

/**
 * The Lyrics tab of the visual settings: the lyric view itself at the top,
 * on the words of what is playing or on the phone's sample lines where
 * there are none, then the phone's themes and its controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.LyricsSettings(state: ShellState) {
    val fx = state.lyricsFx
    Spacer(Modifier.height(4.dp))
    LyricsPreview(state)

    ThemeShelf(
        words = ShelfWords.LYRICS,
        tag = "lyrics",
        builtIn = LyricsFxSettings.PRESETS.map { it.first },
        saved = state.lyricsThemes.map { it.name },
        selected = { name, saved -> lyricThemeNamed(state, name, saved)?.let { fx.matchesPreset(it) } == true },
        // A theme is the look alone: what is the listener's own (quality, sync, font) stays.
        onApply = { name, saved -> lyricThemeNamed(state, name, saved)?.let { state.changeLyricsFx(it.withPersonalFrom(state.lyricsFx)) } },
        onSave = state::saveLyricsTheme,
        onImport = state::importLyricsTheme,
        codeOf = { name -> state.lyricsThemes.firstOrNull { it.name == name }?.let(LyricsFxPreset::encode) },
        onDelete = state::deleteLyricsTheme,
    )

    for ((title, controls) in LyricsKnobs.sections) {
        VisualsSection(str(title))
        for (control in controls) {
            if (!control.shownFor(fx)) continue
            when (control) {
                is LyricsKnob -> LyricsKnobRow(control, state)
                is LyricsSwitch -> SwitchRow(
                    title = str(control.label),
                    note = control.description?.let { str(it) },
                    checked = control.get(fx),
                    tag = "lyric-switch-${control.key}",
                    onChange = { state.changeLyricsFx(control.set(state.lyricsFx, it)) },
                )
                is LyricsChoice -> LyricsChoiceRow(control, state)
            }
        }
        if (title == LyricsKnobs.SECTION_GLASS) {
            Spacer(Modifier.height(8.dp))
            Choice(str(LyricsKnobs.MATCH), false, "lyrics-match-glass") {
                state.changeLyricsFx(state.lyricsFx.withGlassOpticsFrom(state.glassOf(LinkArea.PLAYER)))
            }
            Spacer(Modifier.height(6.dp))
            Text(str(LyricsKnobs.MATCH_NOTE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LyricsKnobRow(knob: LyricsKnob, state: ShellState) {
    val scheme = MaterialTheme.colorScheme
    val strings = LocalStrings.current
    val fx = state.lyricsFx
    val span = knob.range.endInclusive - knob.range.start
    val value = knob.get(fx).coerceIn(knob.range)
    fun toValue(fraction: Float): Float {
        val raw = knob.range.start + fraction.coerceIn(0f, 1f) * span
        return if (knob.whole) raw.roundToInt().toFloat() else raw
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
            Text(
                knob.show(fx, strings),
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.testTag("lyric-value-${knob.key}"),
            )
        }
        ShellSlider(
            value = if (span > 0f) (value - knob.range.start) / span else 0f,
            // The words follow the hand; the file is written when it lets go.
            onValueChange = { state.changeLyricsFx(knob.set(state.lyricsFx, toValue(it)), keep = false) },
            onRelease = { state.keepLyricsFx() },
            keyStep = if (knob.whole) 1f / span else 0.02f,
            modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).testTag("lyric-knob-${knob.key}"),
        )
        knob.description?.let { Text(str(it), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricsChoiceRow(choice: LyricsChoice, state: ShellState) {
    val scheme = MaterialTheme.colorScheme
    val chosen = choice.get(state.lyricsFx)
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(str(choice.label), style = MaterialTheme.typography.bodyLarge, color = scheme.onBackground)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            choice.options.forEachIndexed { i, option ->
                Choice(str(option), i == chosen, "lyric-choice-${choice.key}-$i") {
                    state.changeLyricsFx(choice.set(state.lyricsFx, i))
                }
            }
        }
        choice.description?.let {
            Spacer(Modifier.height(6.dp))
            Text(str(it), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

/** How long each of the preview's own lines is sung, and the pause before the first. */
private const val SAMPLE_LINE_MS = 2200L
private const val SAMPLE_LEAD_MS = 400L

/**
 * The lyric view, as the song's page shows it, small: on the words of the
 * song that is playing when it has some, else on the phone's four sample
 * lines, sung round and round.
 */
@Composable
private fun LyricsPreview(state: ShellState) {
    val scheme = MaterialTheme.colorScheme
    val strings = LocalStrings.current
    val player = state.files
    val track = player?.queue?.getOrNull(player.index)
    val cover = rememberCover(track?.file)
    val words = rememberLyrics(track?.file)
    val live = player != null && words.has
    val sample = remember(strings) {
        Lyrics(
            lines = LyricsKnobs.SAMPLE_LINES.mapIndexed { i, key -> LyricLine(timeMs = SAMPLE_LEAD_MS + i * SAMPLE_LINE_MS, text = strings[key]) },
            isSynced = true,
        )
    }
    val place = remember(live, player) { MutableStateFlow(0L) }
    LaunchedEffect(live, player) {
        val loop = SAMPLE_LEAD_MS + LyricsKnobs.SAMPLE_LINES.size * SAMPLE_LINE_MS
        var start = -1L
        while (true) {
            withFrameNanos { now ->
                if (start < 0) start = now
                place.value = if (live && player != null) player.placeNow() else ((now - start) / 1_000_000L) % loop
            }
        }
    }
    val colours = cover?.colors ?: AlbumColors(dominant = lerp(scheme.tertiary, Color.Black, 0.35f), vibrant = scheme.primary)
    val dominant by animateColorAsState(colours.dominant, tween(600))
    val vibrant by animateColorAsState(colours.vibrant, tween(600))
    val shown = AlbumColors(dominant, vibrant)
    Box(
        Modifier.fillMaxWidth().widthIn(max = 720.dp).height(320.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black).testTag("lyrics-preview"),
    ) {
        // The ground the words stand on in the player: the cover blurred, under its scrim.
        PlayerBlurredArtBackground(coverUrl = track?.file?.path?.takeIf { cover != null }, albumColors = shown, blendMillis = 600)
        LyricSceneBox(fx = state.lyricsFx, colours = shown, lit = true, bass = player, debugName = "preview") { _ ->
            LyricsHeroBox(
                lyrics = if (live) words.lyrics else sample,
                isLoading = false,
                albumColors = shown,
                positionMs = place,
                onSeekTo = { millis -> if (live && player != null && player.durationMillis > 0) player.seekTo(millis.toFloat() / player.durationMillis) },
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            )
        }
    }
}

private fun lyricThemeNamed(state: ShellState, name: String, saved: Boolean): LyricsFxSettings? =
    if (saved) state.lyricsThemes.firstOrNull { it.name == name }?.settings else LyricsFxSettings.PRESETS.firstOrNull { it.first == name }?.second
