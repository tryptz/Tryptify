package tf.monochrome.android.ui.settings

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import tf.monochrome.android.R
import tf.monochrome.android.domain.model.Spectrogram3DSettings
import tf.monochrome.android.domain.model.SpectrogramColors
import tf.monochrome.android.ui.components.ColorPickerDialog
import tf.monochrome.android.ui.mixer.GlassChoiceChip

/**
 * Settings › 3D spectrogram › Colours: what colours the water by its
 * loudness. A chip a palette, each with a swatch of its gradient; Album is the
 * look as shipped, in the playing album's colours ([glow] its second). With
 * Custom picked, its colours follow, quiet to loud: a tap changes one, a hold
 * removes it (two at least), + adds one (five at most), and the gradient they
 * make is drawn under them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Spectrogram3DColorsPicker(
    settings: Spectrogram3DSettings,
    glow: Color?,
    onChange: (Spectrogram3DSettings) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val picked = SpectrogramColors.of(settings.colors)
    Text(
        stringResource(R.string.spectrogram3d_colors),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(top = 8.dp),
    )
    Text(
        stringResource(R.string.spectrogram3d_colors_desc),
        style = MaterialTheme.typography.bodySmall,
        color = scheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 6.dp),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        // The Custom palette as it is drawn, worked out when its colours change.
        val customDrawn = remember(settings.customColors) {
            drawnColors(SpectrogramColors.ramp(Spectrogram3DSettings.customColorsClamped(settings.customColors).toIntArray()))
        }
        SpectrogramColors.entries.forEach { palette ->
            // A palette's swatch is the nine colours the view draws it with,
            // not the colours it is named by: six, seven or eight of those do
            // not fall on the shader's nine places, and a swatch through them
            // showed colours the water never takes.
            val swatch = when (palette) {
                SpectrogramColors.ALBUM -> listOf(scheme.primary.copy(alpha = 1f).darker(), scheme.primary, glow ?: scheme.tertiary)
                SpectrogramColors.CUSTOM -> customDrawn
                else -> remember(palette) { drawnColors(palette.drawn) }
            }
            GlassChoiceChip(
                label = stringResource(palette.label()),
                selected = picked == palette,
                accent = scheme.primary,
                onClick = { onChange(settings.copy(colors = palette.key).clamped()) },
                leadingContent = { GradientSwatch(swatch, Modifier.size(width = 18.dp, height = 12.dp)) },
            )
        }
    }
    if (picked == SpectrogramColors.CUSTOM) {
        CustomGradientEditor(settings, onChange)
    }
}

/** The Custom palette's colours, quiet to loud, and the gradient they make. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CustomGradientEditor(settings: Spectrogram3DSettings, onChange: (Spectrogram3DSettings) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = Spectrogram3DSettings.customColorsClamped(settings.customColors)
    var editing by remember { mutableStateOf<Int?>(null) }
    fun save(next: List<Int>) = onChange(settings.copy(customColors = next).clamped())

    Text(
        stringResource(R.string.spectrogram3d_custom_desc),
        style = MaterialTheme.typography.bodySmall,
        color = scheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        colors.forEachIndexed { i, rgb ->
            val label = stringResource(R.string.spectrogram3d_colour_n, i + 1)
            // 44 dp to the finger, a 32 dp circle to the eye.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        onClick = { editing = i },
                        onLongClick = if (colors.size > Spectrogram3DSettings.MIN_CUSTOM_COLORS) {
                            { save(colors.filterIndexed { j, _ -> j != i }) }
                        } else null,
                        onLongClickLabel = stringResource(R.string.action_remove),
                    )
                    .semantics { contentDescription = label },
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(rgbColor(rgb))
                        .border(1.dp, scheme.outline, CircleShape),
                )
            }
        }
        if (colors.size < Spectrogram3DSettings.MAX_CUSTOM_COLORS) {
            val add = stringResource(R.string.spectrogram3d_add_colour)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .combinedClickable(onClick = { save(colors + colors.last()) })
                    .semantics { contentDescription = add },
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(32.dp).border(1.dp, scheme.primary, CircleShape),
                ) {
                    Text("+", style = MaterialTheme.typography.titleMedium, color = scheme.primary)
                }
            }
        }
    }
    // As the view draws it: the shader's nine colours of these.
    GradientSwatch(
        remember(colors) { drawnColors(SpectrogramColors.ramp(colors.toIntArray())) },
        Modifier.fillMaxWidth().height(14.dp).padding(top = 2.dp),
    )

    editing?.let { i ->
        if (i < colors.size) {
            ColorPickerDialog(
                initial = rgbColor(colors[i]),
                title = stringResource(R.string.spectrogram3d_colour_n, i + 1),
                onDismiss = { editing = null },
                onConfirm = { color ->
                    editing = null
                    save(colors.mapIndexed { j, c -> if (j == i) color.toArgb() and 0xFFFFFF else c })
                },
            )
        } else {
            editing = null
        }
    }
}

/** [colors] side by side as one gradient, in a small rounded bar. */
@Composable
private fun GradientSwatch(colors: List<Color>, modifier: Modifier) {
    val shape = RoundedCornerShape(4.dp)
    val brush = if (colors.size >= 2) Brush.horizontalGradient(colors) else Brush.horizontalGradient(listOf(colors.firstOrNull() ?: Color.Black, colors.firstOrNull() ?: Color.Black))
    Box(
        modifier
            .clip(shape)
            .background(brush)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    )
}

private fun rgbColor(rgb: Int) = Color(0xFF000000.toInt() or (rgb and 0xFFFFFF))

/** The shader's nine colours ([SpectrogramColors.ramp], red, green, blue each) as colours for a swatch. */
internal fun drawnColors(ramp: FloatArray): List<Color> =
    List(ramp.size / 3) { Color(ramp[it * 3], ramp[it * 3 + 1], ramp[it * 3 + 2]) }

/** The album's floor colour in its troughs, for the Album chip's swatch. */
private fun Color.darker() = Color(red * 0.3f, green * 0.3f, blue * 0.3f, alpha)

private fun SpectrogramColors.label(): Int = when (this) {
    SpectrogramColors.ALBUM -> R.string.spectrogram3d_palette_album
    SpectrogramColors.HEAT -> R.string.spectrogram3d_palette_heat
    SpectrogramColors.FIRE -> R.string.spectrogram3d_palette_fire
    SpectrogramColors.ICE -> R.string.spectrogram3d_palette_ice
    SpectrogramColors.NEON -> R.string.spectrogram3d_palette_neon
    SpectrogramColors.RAINBOW -> R.string.spectrogram3d_palette_rainbow
    SpectrogramColors.MONO -> R.string.spectrogram3d_palette_mono
    SpectrogramColors.CUSTOM -> R.string.spectrogram3d_palette_custom
}
