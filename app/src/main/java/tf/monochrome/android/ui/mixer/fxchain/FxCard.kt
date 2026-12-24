package tf.monochrome.android.ui.mixer.fxchain

import tf.monochrome.android.ui.theme.quiet
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import tf.monochrome.android.ui.components.adjustableSemantics
import kotlin.math.roundToInt
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tf.monochrome.android.audio.dsp.SnapinType
import tf.monochrome.android.audio.dsp.model.FxTapFrame
import tf.monochrome.android.audio.dsp.model.PluginInstance
import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.mixer.FLKnobControl
import tf.monochrome.android.ui.mixer.ParamDef
import tf.monochrome.android.ui.mixer.getParamDefs
import tf.monochrome.android.ui.theme.MonoDimens
import androidx.compose.ui.res.stringResource
import tf.monochrome.android.R

/**
 * One Serum-style stackable effect module in the FX chain.
 *
 * The base surface is `materialSurface` over `MaterialTheme` colours so it tracks
 * the OS/app theme; the category [accent] appears only as the left stripe, the
 * tinted title, and the active bypass glow.
 */
@Composable
fun FxCard(
    position: Int,
    plugin: PluginInstance,
    accent: Color,
    expanded: Boolean,
    dragging: Boolean,
    live: FxTapFrame?,
    dragHandle: Modifier,
    onToggleExpand: () -> Unit,
    onBypass: () -> Unit,
    onRemove: () -> Unit,
    onDryWet: (Float) -> Unit,
    onParam: (paramIndex: Int, value: Float) -> Unit,
    onOversample: (Int) -> Unit,
    onPreset: (FxPreset) -> Unit,
    modifier: Modifier = Modifier,
    /** Each knob's music link key, where knobs can follow the music; null for none. */
    linkKeyFor: (paramIndex: Int) -> String? = { null },
) {
    val bypassed = plugin.bypassed
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "fxCardChevron"
    )
    val titleColor = if (bypassed) MaterialTheme.colorScheme.onSurfaceVariant else accent

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MonoDimens.shapeMd)
            .materialSurface(
                shape = MonoDimens.shapeMd,
                tintAlpha = if (dragging) 0.28f else if (expanded) 0.20f else 0.12f,
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Category accent stripe (left edge)
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(topStart = MonoDimens.radiusMd, bottomStart = MonoDimens.radiusMd))
                    .background(accent.copy(alpha = if (bypassed) 0.3f else 1f))
            )

            // Drag handle
            Box(modifier = dragHandle.padding(horizontal = 4.dp)) {
                Icon(
                    Icons.Default.DragHandle,
                    contentDescription = stringResource(R.string.mixer_reorder),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            // Position number chip
            Text(
                text = "$position",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant.quiet(0.6f),
                modifier = Modifier.width(16.dp)
            )

            // Title (tap toggles expand)
            Text(
                text = plugin.displayName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onToggleExpand)
                    .padding(vertical = 8.dp)
            )

            // Bypass power button
            IconButton(onClick = onBypass, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.PowerSettingsNew,
                    contentDescription = if (bypassed) stringResource(R.string.mixer_enable) else stringResource(R.string.mixer_bypass),
                    tint = if (bypassed) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                           else accent,
                    modifier = Modifier.size(16.dp)
                )
            }

            // Expand chevron
            IconButton(onClick = onToggleExpand, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.ExpandMore,
                    contentDescription = if (expanded) stringResource(R.string.mixer_collapse) else stringResource(R.string.mixer_expand),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(chevronRotation)
                )
            }

            // Remove
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(R.string.api_remove),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        AnimatedVisibility(visible = expanded && !dragging) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MonoDimens.spacingSm, vertical = MonoDimens.spacingSm),
                verticalArrangement = Arrangement.spacedBy(MonoDimens.spacingSm)
            ) {
                FxVisual(plugin = plugin, accent = accent, slotIndex = position - 1, live = live, onParam = onParam)

                FxPresetRow(plugin = plugin, accent = accent, onApply = onPreset)

                val defs = getParamDefs(plugin.type)
                if (plugin.type == SnapinType.EQ_10BAND) {
                    Eq10BandKnobs(defs, plugin, accent, onParam, linkKeyFor)
                } else {
                    KnobGrid(defs, plugin, accent, onParam, linkKeyFor)
                }

                DryWetRow(plugin.dryWet, accent, onDryWet)

                OversampleRow(plugin.oversampling, accent, onOversample)
            }
        }
    }
}

/**
 * Per-plugin oversampling selector: Off / 2x / 4x. Runs the snapin at a
 * multiple of the stream rate between anti-alias resamplers — worth its CPU on
 * nonlinear effects (distortions, bitcrush, ring mod), where it removes
 * aliasing; changing it resets the effect's internal state.
 *
 * The engine never runs an effect above 192 kHz inside: at 96 kHz 4x runs as
 * 2x, and a stream at 176.4 kHz or more already has the headroom oversampling
 * buys, so there it runs as off. The note says so, since the chip shows what
 * was asked for, which is what a saved mix keeps.
 */
@Composable
private fun OversampleRow(
    current: Int,
    accent: Color,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "OS",
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        listOf(1, 2, 4).forEach { factor ->
            val selected = current == factor
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (selected) accent.copy(alpha = 0.22f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f)
                    )
                    .clickable { onSelect(factor) }
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = if (factor == 1) stringResource(R.string.state_off) else "${factor}x",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) accent
                            else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (current > 1) {
            Text(
                text = stringResource(R.string.mixer_up_to_192),
                fontSize = 8.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.quiet(0.7f),
                maxLines = 1,
            )
        }
    }
}

/** Generic 4-column knob grid used by every effect except the 10-band EQ. */
@Composable
private fun KnobGrid(
    defs: List<ParamDef>,
    plugin: PluginInstance,
    accent: Color,
    onParam: (Int, Float) -> Unit,
    linkKeyFor: (Int) -> String? = { null },
) {
    val columns = 4
    val rows = (defs.size + columns - 1) / columns
    for (row in 0 until rows) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (col in 0 until columns) {
                val paramIndex = row * columns + col
                if (paramIndex < defs.size) {
                    val def = defs[paramIndex]
                    FLKnobControl(
                        label = def.name,
                        value = plugin.parameters[paramIndex] ?: def.default,
                        min = def.min,
                        max = def.max,
                        unit = def.unit,
                        color = accent,
                        onValueChange = { onParam(paramIndex, it) },
                        modifier = Modifier.weight(1f),
                        steps = def.steps,
                        default = def.default,
                        linkKey = linkKeyFor(paramIndex),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * 10-band EQ layout: preamp on its own row, then one row per band grouping its
 * 5 params (Freq, Gain, Q, Type, On) under a "Band n" header.
 */
@Composable
private fun Eq10BandKnobs(
    defs: List<ParamDef>,
    plugin: PluginInstance,
    accent: Color,
    onParam: (Int, Float) -> Unit,
    linkKeyFor: (Int) -> String? = { null },
) {
    // Param 0 = preamp; then 5 params per band.
    if (defs.isNotEmpty()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val def = defs[0]
            FLKnobControl(
                label = def.name,
                value = plugin.parameters[0] ?: def.default,
                min = def.min, max = def.max, unit = def.unit,
                color = accent,
                onValueChange = { onParam(0, it) },
                modifier = Modifier.weight(1f),
                steps = def.steps,
                default = def.default,
                linkKey = linkKeyFor(0),
            )
            Spacer(modifier = Modifier.weight(3f))
        }
    }

    val bandCount = (defs.size - 1) / 5
    for (band in 0 until bandCount) {
        val base = 1 + band * 5
        Text(
            text = stringResource(R.string.mixer_band_n, band + 1),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (offset in 0 until 5) {
                val paramIndex = base + offset
                val def = defs[paramIndex]
                FLKnobControl(
                    label = def.name.substringAfter(' '),  // drop the "Bn " prefix
                    value = plugin.parameters[paramIndex] ?: def.default,
                    min = def.min, max = def.max, unit = def.unit,
                    color = accent,
                    onValueChange = { onParam(paramIndex, it) },
                    modifier = Modifier.weight(1f),
                    steps = def.steps,
                    default = def.default,
                    linkKey = linkKeyFor(paramIndex),
                )
            }
        }
    }
}

@Composable
private fun DryWetRow(
    dryWet: Float,
    accent: Color,
    onDryWet: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "MIX",
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        MixSlider(dryWet, accent, onDryWet, Modifier.weight(1f))
        Text(
            text = "${(dryWet * 100).roundToInt()}%",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = accent,
            modifier = Modifier.width(36.dp)
        )
    }
}

/**
 * Dry/wet as a lit bar: tap anywhere to jump there, drag to sweep, double-tap
 * for fully wet. The fill runs from a faint "dry" to the full accent.
 */
@Composable
private fun MixSlider(
    value: Float,
    accent: Color,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latest by rememberUpdatedState(onChange)
    val haptic = LocalHapticFeedback.current
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val thumb = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(
        modifier = modifier
            .height(28.dp)
            .adjustableSemantics(
                label = stringResource(R.string.mixer_mix),
                value = value,
                range = 0f..1f,
                stateText = LocalContext.current.let { ctx -> { v: Float -> ctx.getString(R.string.mixer_percent, (v * 100).roundToInt()) } },
                onValueChange = { latest(it.coerceIn(0f, 1f)) },
            )
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { latest((it.x / size.width).coerceIn(0f, 1f)) },
                    onDoubleTap = {
                        latest(1f)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                )
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    latest((change.position.x / size.width).coerceIn(0f, 1f))
                }
            }
    ) {
        val h = 8.dp.toPx()
        val top = (size.height - h) / 2f
        val r = CornerRadius(h / 2f)
        drawRoundRect(track, Offset(0f, top), Size(size.width, h), r)
        val x = value.coerceIn(0f, 1f) * size.width
        if (x > 0f) {
            drawRoundRect(
                Brush.horizontalGradient(listOf(accent.copy(alpha = 0.35f), accent), endX = size.width.coerceAtLeast(1f)),
                Offset(0f, top), Size(x, h), r
            )
            drawRoundRect(accent.copy(alpha = 0.18f), Offset(0f, top - 3.dp.toPx()), Size(x, h + 6.dp.toPx()),
                CornerRadius(h))
        }
        // Thumb: a pill with a lit centre line.
        val tw = 14.dp.toPx()
        val th = 22.dp.toPx()
        val tx = (x - tw / 2f).coerceIn(0f, size.width - tw)
        val ty = (size.height - th) / 2f
        drawRoundRect(Color.Black.copy(alpha = 0.3f), Offset(tx, ty + 1.5.dp.toPx()), Size(tw, th), CornerRadius(tw / 2f))
        drawRoundRect(thumb, Offset(tx, ty), Size(tw, th), CornerRadius(tw / 2f))
        drawRoundRect(accent, Offset(tx, ty), Size(tw, th), CornerRadius(tw / 2f), style = Stroke(1.5.dp.toPx()))
        drawLine(accent, Offset(tx + tw / 2f, ty + 6.dp.toPx()), Offset(tx + tw / 2f, ty + th - 6.dp.toPx()),
            strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}
