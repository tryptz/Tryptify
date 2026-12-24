package tf.monochrome.android.ui.discover

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import tf.monochrome.android.R
import tf.monochrome.android.ui.components.RangeSlider
import tf.monochrome.android.domain.usecase.yearsOfRecords
import kotlin.math.roundToInt

/**
 * The years a genre is played from, as two pills: "From 1972", "To 1997", any
 * two years there are records from. An end that has been moved is lit.
 *
 * A tap on a pill opens one slider for both ends, for getting near, with a step
 * of a year on either side of it for the end that was tapped, for getting there:
 * a century on a phone's width is three dp a year. A step is picked at once, a
 * drag when the finger lifts. Whoever looks up music for the years waits a
 * moment, since another step often follows.
 *
 * [bounds] is what the genre has records from, and where the ends stand until
 * they are moved. [years] is what was picked, or null for all of it. The years
 * are handed on as they are picked, also when they leave nothing of this genre
 * out: they go with the listener to the next one.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun EraPills(
    bounds: IntRange,
    years: IntRange?,
    onYears: (IntRange?) -> Unit,
    modifier: Modifier = Modifier,
    /** The slider is there from the start: where opening this was already the ask for it. */
    alwaysOpen: Boolean = false,
) {
    val all = remember(bounds.last) { yearsOfRecords(bounds.last) }
    var open by rememberSaveable { mutableStateOf(alwaysOpen) }
    var last by rememberSaveable { mutableStateOf(false) } // Which end the steps move: the first, or the last.
    var ends by remember(bounds, years) { mutableStateOf(years ?: bounds) }
    fun pick(next: IntRange) {
        ends = next
        onYears(next.takeUnless { it == bounds })
    }

    fun tapped(end: Boolean) {
        open = alwaysOpen || !open || last != end
        last = end
    }
    Column(modifier.fillMaxWidth()) {
        // Room for the way back on a line of its own: beside two pills it has none on a small phone.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            for (end in listOf(false, true)) {
                val moved = if (end) ends.last != bounds.last else ends.first != bounds.first
                val steered = open && last == end
                FilterChip(
                    selected = moved,
                    onClick = { tapped(end) },
                    label = {
                        Text(
                            stringResource(if (end) R.string.era_to else R.string.era_from, if (end) ends.last else ends.first),
                            maxLines = 1,
                            // Said aloud as the steps move it.
                            modifier = if (steered) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                        )
                    },
                    border = if (steered) {
                        FilterChipDefaults.filterChipBorder(
                            enabled = true, selected = moved, borderWidth = 1.5.dp, selectedBorderWidth = 1.5.dp,
                            borderColor = MaterialTheme.colorScheme.primary, selectedBorderColor = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        FilterChipDefaults.filterChipBorder(enabled = true, selected = moved)
                    },
                )
            }
            if (years != null) {
                TextButton(onClick = { onYears(null) }) { Text(stringResource(R.string.era_all), maxLines = 1) }
            }
        }
        AnimatedVisibility(visible = open) {
            val steered = stringResource(if (last) R.string.era_to else R.string.era_from, if (last) ends.last else ends.first)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { pick(ends.stepped(last, -1, all)) }, modifier = Modifier.semantics { stateDescription = steered }) {
                    Icon(Icons.Default.Remove, stringResource(R.string.era_earlier), tint = MaterialTheme.colorScheme.onSurface)
                }
                val label = stringResource(R.string.era_choose)
                RangeSlider(
                    value = ends.first.toFloat()..ends.last.toFloat(),
                    onValueChange = {
                        val next = it.start.roundToInt()..it.endInclusive.roundToInt()
                        if (next.first != ends.first) last = false else if (next.last != ends.last) last = true
                        ends = next
                    },
                    onValueChangeFinished = { pick(ends) },
                    valueRange = all.first.toFloat()..all.last.toFloat(),
                    modifier = Modifier.weight(1f).semantics { contentDescription = label },
                )
                IconButton(onClick = { pick(ends.stepped(last, 1, all)) }, modifier = Modifier.semantics { stateDescription = steered }) {
                    Icon(Icons.Default.Add, stringResource(R.string.era_later), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** These years with the [last] end, or the first, moved [by] a year, inside [all] and not past the other end. */
internal fun IntRange.stepped(last: Boolean, by: Int, all: IntRange): IntRange =
    if (last) first..(this.last + by).coerceIn(first, all.last)
    else (first + by).coerceIn(all.first, this.last)..this.last
