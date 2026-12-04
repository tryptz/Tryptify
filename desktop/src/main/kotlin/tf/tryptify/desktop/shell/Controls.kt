package tf.tryptify.desktop.shell

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import tf.monochrome.android.ui.components.LocalGlassOverlayHost
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * A ring round whatever has the focus, while the keyboard is steering it
 * ([ShellInput.keyboardFocus]) and at no other time. Put it before the
 * modifier that takes the focus: `Modifier.focusRing(shape).clickable { }`,
 * or as the `modifier` of a Material button.
 */
fun Modifier.focusRing(shape: Shape = RoundedCornerShape(12.dp)): Modifier = composed {
    val input = LocalShellInput.current
    val color = MaterialTheme.colorScheme.primary
    var focused by remember { mutableStateOf(false) }
    onFocusChanged { focused = it.isFocused }
        .drawWithContent {
            drawContent()
            if (focused && input?.keyboardFocus == true) {
                drawOutline(shape.createOutline(size, layoutDirection, this), color, style = Stroke(2.dp.toPx()))
            }
        }
}

/**
 * The mouse wheel over a control that has a value: a notch up is +1, a notch
 * down -1. The volume slider takes it, as in every desktop player.
 */
fun Modifier.onWheel(onSteps: (Int) -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type != PointerEventType.Scroll) continue
            val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
            if (dy == 0f) continue
            onSteps(if (dy < 0f) 1 else -1)
            event.changes.forEach { it.consume() }
        }
    }
}

/** What a control is called, and its shortcut, a moment after the mouse rests on it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tip(text: String, command: Command? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val chord = command?.let { Shortcuts.chordsFor(it).firstOrNull()?.label() }
    TooltipArea(
        tooltip = {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 4.dp,
            ) {
                Text(
                    text = if (chord != null) "$text  ($chord)" else text,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
        },
        modifier = modifier,
        delayMillis = 600,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 18.dp)),
    ) { content() }
}

/** One line of a row's menu. */
class MenuEntry(val label: String, val enabled: Boolean = true, val onClick: () -> Unit)

/**
 * A row, a card, anything the listener acts on, with every way in:
 *
 * | | does |
 * |---|---|
 * | mouse click | [onSelect] if the row can be selected, else [onActivate] |
 * | mouse double click | [onActivate] |
 * | mouse right click | the [menu], at the pointer, when the button is let go |
 * | finger or pen tap | [onActivate] |
 * | finger or pen held, then lifted | the [menu], at the finger; the row is ringed once the hold has taken |
 * | Enter, or Space while the keyboard has the focus | [onActivate] |
 * | the Menu key, Shift+F10 | the [menu], on the row |
 *
 * A tap plays and a click selects because that is what each hand expects:
 * a mouse has a second click to spare and a right button for the menu, a
 * finger has neither. A mouse button held still clicks when it is let go;
 * only a finger's hold is a long press. A touch Windows takes back (a palm,
 * a system gesture) does nothing at all. All of it is `ActionSurfaceTest`.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ActionSurface(
    onActivate: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    enabled: Boolean = true,
    onSelect: (() -> Unit)? = null,
    menu: (() -> List<MenuEntry>)? = null,
    role: Role = Role.Button,
    content: @Composable BoxScope.() -> Unit,
) {
    val activate by rememberUpdatedState(onActivate)
    val select by rememberUpdatedState(onSelect)
    val entries by rememberUpdatedState(menu)
    val interaction = remember { MutableInteractionSource() }
    var lastType by remember { mutableStateOf<PointerType?>(null) }
    // The time of the press that led to the last click and of the newest
    // press, both by the pointer's own clock. Not the wall clock's: a window
    // that takes half a second to draw a frame (a big one with no GPU, a
    // busy machine) would turn every double click into two clicks.
    var lastClickAt by remember { mutableStateOf(NEVER) }
    var pressedAt by remember { mutableStateOf(0L) }
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    // Where the row is in the window, for a menu drawn by the window's overlay.
    var placed by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val overlays = LocalGlassOverlayHost.current
    val backToRow = remember { FocusRequester() }
    // A finger has been held long enough: lifting it opens the menu.
    var armed by remember { mutableStateOf(false) }
    val ring = MaterialTheme.colorScheme.primary

    Box(
        modifier
            .onSizeChanged { size = it }
            .onGloballyPositioned { placed = it }
            .focusRequester(backToRow)
            .focusRing(shape)
            .drawWithContent {
                drawContent()
                if (armed) {
                    drawOutline(shape.createOutline(this.size, layoutDirection, this), ring.copy(alpha = 0.7f), style = Stroke(2.dp.toPx()))
                }
            }
            .clip(shape)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val wantsMenu = event.key == Key.Menu || (event.key == Key.F10 && event.isShiftPressed)
                if (wantsMenu && entries != null && enabled) {
                    menuAt = Offset(size.width / 2f, size.height / 2f)
                    true
                } else {
                    // What follows is the keyboard's doing, not the last pointer's.
                    if (event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.Spacebar) {
                        lastType = null
                    }
                    false
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                // Before the click handler inside sees anything (the first
                // pass), so a hold can keep the lift from it.
                awaitPointerEventScope {
                    while (true) {
                        val press = awaitPointerEvent(PointerEventPass.Initial)
                        if (press.type != PointerEventType.Press) continue
                        val down = press.changes.firstOrNull { it.changedToDownIgnoreConsumed() } ?: continue
                        lastType = down.type
                        pressedAt = down.uptimeMillis
                        if (entries == null) continue
                        if (down.type == PointerType.Mouse) {
                            if (press.button != PointerButton.Secondary) continue
                            // The menu comes when the right button is let go, as on Windows.
                            down.consume()
                            var at = down.position
                            var taken = false
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val over = !event.buttons.isSecondaryPressed
                                if (over) taken = event.changes.all { it.isConsumed }
                                event.changes.forEach {
                                    at = it.position
                                    it.consume()
                                }
                                if (over) break
                            }
                            val inside = at.x >= 0f && at.y >= 0f && at.x <= this.size.width && at.y <= this.size.height
                            if (!taken && inside) menuAt = at
                            continue
                        }
                        // A finger or a pen: held still for the long-press
                        // time, alone. Moving is a scroll, a second finger a
                        // pinch, and neither is a hold.
                        val start = down.position
                        val slop = viewConfiguration.touchSlop
                        val gaveUp = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val mine = event.changes.firstOrNull { it.id == down.id }
                                if (mine == null || !mine.pressed || event.changes.size > 1) break
                                if ((mine.position - start).getDistance() > slop) break
                            }
                            true
                        }
                        if (gaveUp != null) continue
                        // Held. The row shows it, and the menu comes when the
                        // finger lifts, as Windows' own press-and-hold does.
                        // Everything up to the lift is taken, so the lift is
                        // not also a tap.
                        armed = true
                        var taken = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val over = event.changes.none { it.pressed }
                                // Lifted for it by Windows (a palm, a system gesture): no menu.
                                if (over) taken = event.changes.all { it.isConsumed }
                                event.changes.forEach { it.consume() }
                                if (over) break
                            }
                        } finally {
                            armed = false
                        }
                        if (!taken) menuAt = start
                    }
                }
            }
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                enabled = enabled,
                role = role,
            ) {
                val onSelectNow = select
                if (lastType == PointerType.Mouse && onSelectNow != null) {
                    val now = pressedAt
                    if (lastClickAt != NEVER && now - lastClickAt <= DOUBLE_CLICK_MILLIS) {
                        lastClickAt = NEVER
                        activate()
                    } else {
                        lastClickAt = now
                        onSelectNow()
                    }
                } else {
                    activate()
                }
            },
    ) {
        content()
        val at = menuAt
        if (at != null) {
            val items = remember(at) { entries?.invoke().orEmpty() }
            val row = placed
            if (overlays != null && row != null && row.isAttached) {
                // In the window's own glass, at the pointer. The keyboard goes
                // into the menu with it and comes back to the row after.
                val point = row.localToRoot(at)
                GlassMenu(items, IntOffset(point.x.roundToInt(), point.y.roundToInt())) {
                    menuAt = null
                    runCatching { backToRow.requestFocus() }
                }
            } else Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.size(0.dp)) {
                // No overlay in this window (a row drawn on its own): Material's.
                DropdownMenu(expanded = true, onDismissRequest = { menuAt = null }) {
                    for (item in items) {
                        DropdownMenuItem(
                            text = { Text(item.label) },
                            enabled = item.enabled,
                            onClick = {
                                menuAt = null
                                item.onClick()
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Windows' default double-click time; the system's own is not read yet. */
private const val DOUBLE_CLICK_MILLIS = 500L
private const val NEVER = Long.MIN_VALUE
