package tf.tryptify.desktop.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException

/**
 * A slider for a window: a thin line with a knob that shows when a hand is
 * on it, as in every desktop player. Material's own is the phone's, a thick
 * bar with a tall handle, and looks it in a player bar.
 *
 * | | does |
 * |---|---|
 * | press anywhere on it (mouse or finger) | the value goes there, and follows the drag |
 * | Left, Down / Right, Up with the focus | a [keyStep] down or up |
 * | Home, End with the focus | to either end |
 *
 * [onValueChange] is called as the hand moves. [onRelease] once when it lets
 * go, with false when the touch was taken away instead (Windows cancelled
 * it): a seek bar commits on true and forgets the drag on false. A key or a
 * screen reader's "set value" is a change and a release in one.
 *
 * It lays out 32 dp high for a finger, whatever the line's own 4 dp.
 */
@Composable
fun ShellSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keyStep: Float = 0.05f,
    onRelease: (commit: Boolean) -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val input = LocalShellInput.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    var dragging by remember { mutableStateOf(false) }
    val change by rememberUpdatedState(onValueChange)
    val release by rememberUpdatedState(onRelease)
    val current by rememberUpdatedState(value.coerceIn(0f, 1f))
    val step by rememberUpdatedState(keyStep)
    val knob = enabled && (hovered || dragging || (focused && input?.keyboardFocus == true))

    Canvas(
        modifier
            .height(SLIDER_HEIGHT_DP.dp)
            .focusRing(RoundedCornerShape(8.dp))
            .hoverable(interaction, enabled)
            .focusable(enabled, interaction)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(current, 0f..1f)
                if (!enabled) disabled()
                setProgress { target ->
                    if (!enabled) return@setProgress false
                    change(target.coerceIn(0f, 1f))
                    release(true)
                    true
                }
            }
            .onKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
                // With a modifier it is one of the window's shortcuts.
                if (event.isCtrlPressed || event.isShiftPressed || event.isAltPressed) return@onKeyEvent false
                val target = when (event.key) {
                    Key.DirectionRight, Key.DirectionUp -> current + step
                    Key.DirectionLeft, Key.DirectionDown -> current - step
                    Key.MoveHome -> 0f
                    Key.MoveEnd -> 1f
                    else -> return@onKeyEvent false
                }
                change(target.coerceIn(0f, 1f))
                release(true)
                true
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val inset = SLIDER_INSET_DP.dp.toPx()
                fun at(x: Float): Float {
                    val span = size.width - 2 * inset
                    return if (span <= 0f) 0f else ((x - inset) / span).coerceIn(0f, 1f)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // The right and middle buttons are not a grab.
                    if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    dragging = true
                    var commit = true
                    try {
                        change(at(down.position.x))
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val mine = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!mine.pressed) {
                                // A lift that arrives already taken is no
                                // lift: Compose reports a cancelled touch as
                                // every pointer up, consumed.
                                commit = !mine.isConsumed
                                mine.consume()
                                break
                            }
                            if (mine.positionChanged()) {
                                change(at(mine.position.x))
                                mine.consume()
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        commit = false
                        throw cancelled
                    } finally {
                        dragging = false
                        release(commit)
                    }
                }
            },
    ) {
        val inset = SLIDER_INSET_DP.dp.toPx()
        val thickness = (if (knob) 5.dp else 4.dp).toPx()
        val span = (size.width - 2 * inset).coerceAtLeast(0f)
        val top = (size.height - thickness) / 2f
        val round = CornerRadius(thickness / 2f)
        val rest = scheme.onSurface.copy(alpha = if (enabled) 0.20f else 0.10f)
        drawRoundRect(rest, Offset(inset, top), Size(span, thickness), round)
        if (enabled && current > 0f) {
            drawRoundRect(scheme.primary, Offset(inset, top), Size(span * current, thickness), round)
        }
        if (knob) {
            val centre = Offset(inset + span * current, size.height / 2f)
            drawCircle(scheme.primary, radius = (if (dragging) 7.dp else 6.dp).toPx(), center = centre)
        }
    }
}

/** High enough for a finger; the line itself is 4 dp. */
internal const val SLIDER_HEIGHT_DP = 32

/** The line stops short of each edge so the knob is never cut off there. */
internal const val SLIDER_INSET_DP = 8
