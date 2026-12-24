package tf.monochrome.android.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier

/**
 * A slider driven by a value, with a thumb and a track of its own.
 *
 * Material 3 1.4 had this as an overload of `Slider`; 1.5 removed it and left
 * only the one driven by a [SliderState]. This is that overload's body as 1.4
 * wrote it: the state is kept across recompositions (new only when [steps] or
 * [valueRange] change), [value] is written into it on every recomposition,
 * and a drag goes to [onValueChange] without moving the state itself, so the
 * caller's value stays the one shown. The seek bars and the Studio's sliders
 * behave as they did.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ValueSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    steps: Int = 0,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    thumb: @Composable (SliderState) -> Unit,
    track: @Composable (SliderState) -> Unit,
) {
    val state = remember(steps, valueRange) { SliderState(value, steps, valueRange) }
    state.value = value
    Slider(
        state = state,
        onValueChange = latest(onValueChange),
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = latest(onValueChangeFinished),
        colors = colors,
        interactionSource = interactionSource,
        thumb = thumb,
        track = track,
    )
}

/**
 * Material 3's slider driven by a value, with the same parameters, which
 * always calls the [onValueChange] and [onValueChangeFinished] of its latest
 * composition. Use it, never `androidx.compose.material3.Slider`
 * (`SlidersUseLatestCallbacksTest` holds every file to it).
 *
 * Material 3 1.5 keeps the callbacks a slider was first composed with for
 * a tap on its track: the tap that jumps the thumb called a lambda holding
 * the settings as they were when the page opened. A slider that saves
 * `settings.copy(x = it)` then saved every other slider back to that, and
 * on the 3D spectrogram's page the picture started over with them (the
 * owner, 2026-12-08: "when editing fft size the whole thing reset", "it
 * does it with other slider too"). A drag was right, a tap was not.
 */
@Composable
fun Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(),
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    androidx.compose.material3.Slider(
        value = value,
        onValueChange = latest(onValueChange),
        modifier = modifier,
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        onValueChangeFinished = latest(onValueChangeFinished),
        colors = colors,
        interactionSource = interactionSource,
    )
}

/** The same for Material 3's slider with two ends: use this one, never its `RangeSlider`. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(),
) {
    val change by rememberUpdatedState(onValueChange)
    androidx.compose.material3.RangeSlider(
        value = value,
        onValueChange = remember { { v: ClosedFloatingPointRange<Float> -> change(v) } },
        modifier = modifier,
        enabled = enabled,
        valueRange = valueRange,
        onValueChangeFinished = latest(onValueChangeFinished),
        colors = colors,
    )
}

/** One lambda for the composable's life that calls [f] as the latest composition gave it. */
@Composable
private fun latest(f: (Float) -> Unit): (Float) -> Unit {
    val current by rememberUpdatedState(f)
    return remember { { v: Float -> current(v) } }
}

/** As above; null stays null, so the slider knows there is nothing to call. */
@Composable
private fun latest(f: (() -> Unit)?): (() -> Unit)? {
    val current by rememberUpdatedState(f)
    val call = remember { { current?.invoke(); Unit } }
    return if (f == null) null else call
}
