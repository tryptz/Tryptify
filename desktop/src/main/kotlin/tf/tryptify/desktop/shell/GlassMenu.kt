package tf.tryptify.desktop.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import tf.monochrome.android.ui.components.GlassOverlay

/**
 * A row's menu, in the window's own glass: the phone's overlay with its
 * corner at [at] (a point of the window), where the mouse was let go or the
 * finger lifted.
 *
 * It was Material's drop-down, a popup of flat surface colour in a window
 * of glass. The overlay draws in the window, so the menu is the frame's
 * material and bends the page as the frame does.
 *
 * The keyboard goes into it: the first row that can be chosen takes the
 * focus, the arrows stay inside the menu, Enter chooses and Escape closes
 * (the shell asks the overlay first). A row is 44 dp, a finger's size.
 * [onDismiss] runs once however it closes, before the chosen row's action.
 */
@Composable
internal fun GlassMenu(items: List<MenuEntry>, at: IntOffset, onDismiss: () -> Unit) {
    GlassOverlay(onDismiss = onDismiss, anchor = at) {
        val first = remember { FocusRequester() }
        val firstEnabled = items.indexOfFirst { it.enabled }
        Column(
            Modifier
                .testTag("glass-menu")
                .padding(6.dp)
                .focusGroup()
                // The arrows walk the menu's rows and stop at its ends: the
                // rows behind it are not the menu's to reach.
                .focusProperties { onExit = { cancelFocusChange() } },
        ) {
            items.forEachIndexed { index, item ->
                val shape = RoundedCornerShape(10.dp)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .then(if (index == firstEnabled) Modifier.focusRequester(first) else Modifier)
                        .focusRing(shape)
                        .clip(shape)
                        .clickable(enabled = item.enabled, role = Role.Button) {
                            onDismiss()
                            item.onClick()
                        }
                        .padding(horizontal = 12.dp)
                        .testTag("glass-menu-item-$index"),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        item.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (item.enabled) 1f else 0.38f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        LaunchedEffect(Unit) {
            if (firstEnabled >= 0) runCatching { first.requestFocus() }
        }
    }
}
