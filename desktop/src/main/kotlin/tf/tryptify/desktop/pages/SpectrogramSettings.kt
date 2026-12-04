package tf.tryptify.desktop.pages

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tf.monochrome.android.audio.eq.SpectrogramRules
import tf.monochrome.android.domain.model.Spectrogram3DSettings
import tf.monochrome.android.ui.player.Spectrogram3DOverlay
import tf.monochrome.android.ui.settings.fillDemoSpectrum
import tf.tryptify.desktop.player.rememberCover
import tf.tryptify.desktop.shell.ShellSlider
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import tf.tryptify.desktop.strings.str
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/** One slider of the 3D spectrogram's: where a value stands on its track, and the value at a place on it. */
internal class SpectrogramKnob(
    /** Its name in tests, and the property it sets. */
    val key: String,
    val label: String,
    val description: String,
    /** 0..1 along the track. */
    val position: (Spectrogram3DSettings) -> Float,
    val at: (Spectrogram3DSettings, Float) -> Spectrogram3DSettings,
    val show: (Spectrogram3DSettings, StringTable) -> String,
    /** How many places the track has, for one that steps (the FFT sizes, the qualities); 0 for a smooth one. */
    val places: Int = 0,
)

/**
 * The 3D spectrogram's settings, as the phone lays them out
 * (`Spectrogram3DSettingsSection.kt`): the same names, ranges, scales and
 * order, on the same stored settings.
 *
 * Left out, because a PC has nothing for them: the preview's switch (the
 * preview is the top of this page) and "Behind the player" (the song's
 * page is that, always). The phone's line of introduction is left out too:
 * it says to pick the view with the button on the cover, and there is none
 * here.
 */
internal object SpectrogramKnobs {
    const val TAB = "settings_spectrogram_3d"
    const val LIVE = "waterfall_live"
    const val DEMO = "waterfall_demo"
    const val RESET = "settings_reset_to_default"
    private val QUALITIES = listOf(
        "spectrogram3d_quality_low", "spectrogram3d_quality_medium", "spectrogram3d_quality_high", "spectrogram3d_quality_ultra",
    )

    private fun percent(v: Float) = "${(v * 100).roundToInt()}%"
    private fun millis(v: Float) = "${v.roundToInt()} ms"
    private fun hertz(v: Float) = if (v >= 1000f) String.format(Locale.US, "%.1f kHz", v / 1000f) else "${v.roundToInt()} Hz"

    /** A value that runs evenly from [range]'s start to its end. */
    private fun linear(
        key: String,
        label: String,
        description: String,
        range: ClosedFloatingPointRange<Float>,
        get: (Spectrogram3DSettings) -> Float,
        set: (Spectrogram3DSettings, Float) -> Spectrogram3DSettings,
        show: (Float) -> String,
    ): SpectrogramKnob {
        val span = range.endInclusive - range.start
        return SpectrogramKnob(
            key, label, description,
            position = { ((get(it) - range.start) / span).coerceIn(0f, 1f) },
            at = { s, p -> set(s, range.start + p.coerceIn(0f, 1f) * span) },
            show = { s, _ -> show(get(s)) },
        )
    }

    /** A pitch: an octave is the same distance anywhere on the track. */
    private fun pitch(
        key: String,
        label: String,
        description: String,
        range: ClosedFloatingPointRange<Float>,
        get: (Spectrogram3DSettings) -> Float,
        set: (Spectrogram3DSettings, Float) -> Spectrogram3DSettings,
    ): SpectrogramKnob {
        val low = ln(range.start)
        val span = ln(range.endInclusive) - low
        return SpectrogramKnob(
            key, label, description,
            position = { ((ln(get(it)) - low) / span).coerceIn(0f, 1f) },
            at = { s, p -> set(s, exp(low + p.coerceIn(0f, 1f) * span)) },
            show = { s, _ -> hertz(get(s)) },
        )
    }

    private val sizes = Spectrogram3DSettings.FFT_SIZES

    val knobs: List<SpectrogramKnob> = listOf(
        // By the ratio (speedPosition), so the fast end has room.
        SpectrogramKnob(
            "secondsAcross", "spectrogram3d_speed", "spectrogram3d_speed_desc",
            position = { Spectrogram3DSettings.speedPosition(it.secondsAcross) },
            at = { s, p -> s.copy(secondsAcross = Spectrogram3DSettings.speedAt(p)) },
            show = { s, _ -> Spectrogram3DSettings.speedLabel(s.secondsAcross) },
        ),
        SpectrogramKnob(
            "fftSize", "settings_fft_size", "spectrogram3d_fft_desc",
            position = { sizes.indexOf(it.fftSize).coerceAtLeast(0) / (sizes.size - 1f) },
            at = { s, p -> s.copy(fftSize = sizes[(p * (sizes.size - 1)).roundToInt().coerceIn(0, sizes.size - 1)]) },
            show = { s, _ -> s.fftSize.toString() },
            places = sizes.size,
        ),
        linear(
            "overlapPct", "waterfall_overlap", "spectrogram3d_overlap_desc",
            Spectrogram3DSettings.MIN_OVERLAP_PCT..Spectrogram3DSettings.MAX_OVERLAP_PCT,
            { it.overlapPct }, { s, v -> s.copy(overlapPct = v) }, { "${it.roundToInt()}%" },
        ),
        linear(
            "rangeDb", "spectrogram3d_range", "spectrogram3d_range_desc",
            Spectrogram3DSettings.MIN_RANGE_DB..Spectrogram3DSettings.MAX_RANGE_DB,
            { it.rangeDb }, { s, v -> s.copy(rangeDb = v) }, { "${it.roundToInt()} dB" },
        ),
        linear(
            "attackMs", "spectrogram3d_attack", "spectrogram3d_attack_desc", 0f..Spectrogram3DSettings.MAX_ATTACK_MS,
            { it.attackMs }, { s, v -> s.copy(attackMs = v) }, ::millis,
        ),
        linear(
            "releaseMs", "spectrogram3d_release", "spectrogram3d_release_desc", 0f..Spectrogram3DSettings.MAX_RELEASE_MS,
            { it.releaseMs }, { s, v -> s.copy(releaseMs = v) }, ::millis,
        ),
        linear(
            "angleDeg", "spectrogram3d_angle", "spectrogram3d_angle_desc",
            Spectrogram3DSettings.MIN_ANGLE_DEG..Spectrogram3DSettings.MAX_ANGLE_DEG,
            { it.angleDeg }, { s, v -> s.copy(angleDeg = v) }, { "${it.roundToInt()}°" },
        ),
        linear(
            "bendDeg", "spectrogram3d_bend", "spectrogram3d_bend_desc",
            Spectrogram3DSettings.MIN_BEND_DEG..Spectrogram3DSettings.MAX_BEND_DEG,
            { it.bendDeg }, { s, v -> s.copy(bendDeg = v) }, { "${it.roundToInt()}°" },
        ),
        linear(
            "peakHeight", "spectrogram3d_peak", "spectrogram3d_peak_desc",
            Spectrogram3DSettings.MIN_PEAK..Spectrogram3DSettings.MAX_PEAK,
            { it.peakHeight }, { s, v -> s.copy(peakHeight = v) }, ::percent,
        ),
        linear("gloss", "spectrogram3d_gloss", "spectrogram3d_gloss_desc", 0f..1f, { it.gloss }, { s, v -> s.copy(gloss = v) }, ::percent),
        linear(
            "subsurface", "spectrogram3d_subsurface", "spectrogram3d_subsurface_desc", 0f..1f,
            { it.subsurface }, { s, v -> s.copy(subsurface = v) }, ::percent,
        ),
        linear("ripples", "spectrogram3d_ripples", "spectrogram3d_ripples_desc", 0f..1f, { it.ripples }, { s, v -> s.copy(ripples = v) }, ::percent),
        linear("shadows", "spectrogram3d_shadows", "spectrogram3d_shadows_desc", 0f..1f, { it.shadows }, { s, v -> s.copy(shadows = v) }, ::percent),
        linear(
            "lyricLight", "spectrogram3d_lyric_light", "spectrogram3d_lyric_light_desc", 0f..1f,
            { it.lyricLight }, { s, v -> s.copy(lyricLight = v) }, ::percent,
        ),
        linear(
            "smoothness", "spectrogram3d_smoothness", "spectrogram3d_smoothness_desc", 0f..1f,
            { it.smoothness }, { s, v -> s.copy(smoothness = v) }, ::percent,
        ),
        linear("haze", "spectrogram3d_haze", "spectrogram3d_haze_desc", 0f..1f, { it.haze }, { s, v -> s.copy(haze = v) }, ::percent),
        linear(
            "motionBlur", "fx_motion_blur", "spectrogram3d_motion_blur_desc", 0f..1f,
            { it.motionBlur }, { s, v -> s.copy(motionBlur = v) }, ::percent,
        ),
        pitch(
            "minHz", "spectrogram3d_low", "spectrogram3d_low_desc", Spectrogram3DSettings.MIN_HZ..Spectrogram3DSettings.MAX_LOW_HZ,
            { it.minHz }, { s, v -> s.copy(minHz = v) },
        ),
        pitch(
            "maxHz", "spectrogram3d_high", "spectrogram3d_high_desc", Spectrogram3DSettings.MIN_HIGH_HZ..Spectrogram3DSettings.MAX_HZ,
            { it.maxHz }, { s, v -> s.copy(maxHz = v) },
        ),
        SpectrogramKnob(
            "quality", "spectrogram3d_quality", "spectrogram3d_quality_desc",
            position = { (it.quality - Spectrogram3DSettings.MIN_QUALITY) / (Spectrogram3DSettings.MAX_QUALITY - Spectrogram3DSettings.MIN_QUALITY).toFloat() },
            at = { s, p ->
                val steps = Spectrogram3DSettings.MAX_QUALITY - Spectrogram3DSettings.MIN_QUALITY
                s.copy(quality = Spectrogram3DSettings.MIN_QUALITY + (p * steps).roundToInt().coerceIn(0, steps))
            },
            show = { s, strings -> strings[QUALITIES[(s.quality - Spectrogram3DSettings.MIN_QUALITY).coerceIn(0, QUALITIES.size - 1)]] },
            places = Spectrogram3DSettings.MAX_QUALITY - Spectrogram3DSettings.MIN_QUALITY + 1,
        ),
    )

    /** Every string this tab asks the table for: `DesktopStringsTest` holds them to all eight languages. */
    val stringKeys: List<String> = knobs.flatMap { listOf(it.label, it.description) } + QUALITIES + listOf(TAB, LIVE, DEMO, RESET)
}

/**
 * The 3D spectrogram's tab of the visual settings: the view itself at the
 * top, of what is playing or of a demo signal where nothing is, and under
 * it the phone's sliders.
 */
@Composable
internal fun ColumnScope.SpectrogramSettings(state: ShellState) {
    val scheme = MaterialTheme.colorScheme
    val strings = LocalStrings.current
    val shown = state.spectrogram
    val player = state.files
    val live = player != null && player.playing
    Spacer(Modifier.height(4.dp))

    val cover = rememberCover(player?.let { it.queue.getOrNull(it.index)?.file })
    val glow by animateColorAsState(cover?.colors?.dominant ?: scheme.tertiary, tween(600))
    val demo = remember { FloatArray(SpectrogramRules.OUTPUT_BINS) }
    Box(
        Modifier.fillMaxWidth().widthIn(max = 720.dp).height(260.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black).testTag("spectrogram-preview"),
    ) {
        Spectrogram3DOverlay(
            bins = {
                fillDemoSpectrum(demo, System.nanoTime() / 1e9)
                demo
            },
            settings = shown,
            color = scheme.primary,
            glow = glow,
            isPlaying = true,
            modifier = Modifier.fillMaxSize(),
            // The demo and the live sound are levels apart: a change between them starts the landscape afresh.
            resetKey = live,
            feed = if (live) player?.feed else null,
        )
        Text(
            str(if (live) SpectrogramKnobs.LIVE else SpectrogramKnobs.DEMO),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.7f),
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp).testTag("spectrogram-preview-source"),
        )
    }
    Spacer(Modifier.height(8.dp))

    for (knob in SpectrogramKnobs.knobs) {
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
                    knob.show(shown, strings),
                    style = MaterialTheme.typography.labelLarge,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("spectro-value-${knob.key}"),
                )
            }
            ShellSlider(
                value = knob.position(shown),
                // The picture follows the hand; the file is written when it lets go.
                onValueChange = { state.changeSpectrogram(knob.at(state.spectrogram, it), keep = false) },
                onRelease = { state.keepSpectrogram() },
                keyStep = if (knob.places > 1) 1f / (knob.places - 1) else 0.02f,
                modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).testTag("spectro-${knob.key}"),
            )
            Text(str(knob.description), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}
