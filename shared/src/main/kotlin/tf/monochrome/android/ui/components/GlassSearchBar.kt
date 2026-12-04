package tf.monochrome.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.monochrome.android.ui.navigation.LocalMiniPlayerGlass

/**
 * The app's search bar: a floating pane of glass over whatever is behind it.
 *
 * There were six different ones before this — a Material `TextField` with its
 * container knocked out on Home, another with a pill of glass under it in
 * Discover, plain outlined fields in the library and the headphone picker, and
 * the globe's own hand-built bar, which was the only one that actually looked
 * like the rest of the app. They disagreed on height, on shape, on whether
 * there was a clear button, and on whether the page behind them showed through
 * at all.
 *
 * This is the globe's, made shared. It frosts the app's own backdrop layer
 * rather than a per-screen one, which is what let the glass panels out of the
 * two map screens that happened to have a haze source.
 *
 * [content] hangs under the field inside the same pane — suggestion pills,
 * recent searches, filter chips — so a bar with results under it is one sheet
 * of glass rather than a bar with a second thing floating below it.
 */
@Composable
fun GlassSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    /**
     * What to frost. Null means the caller has no backdrop of its own, and the
     * bar takes the plain translucent glass — deliberately *not* the app-wide
     * source, which most bars are drawn inside and so cannot sample.
     */
    hazeState: HazeState? = null,
    /**
     * The material. The mini player's settings by default, not the player's:
     * this bar floats over an ordinary screen, usually with that very bar on it,
     * and the two should be cut from the same glass. Reading LocalPlayerGlass
     * here gave the untouched defaults on every screen the nav host did not
     * explicitly wrap, so nothing anyone tuned in the Studio ever reached them.
     */
    glass: PlayerGlassSettings = LocalMiniPlayerGlass.current,
    /** Focus and open the keyboard on first composition. For bars that appear on demand. */
    autoFocus: Boolean = false,
    /**
     * Whether the field takes input. Off for a bar that is only there to show
     * the material — the Studio's UI panels preview — where a tap would open
     * the keyboard over the very preview it was meant to be looked at in.
     */
    enabled: Boolean = true,
    onSubmit: () -> Unit = {},
    /**
     * What the trailing button does when the field is already empty. A bar that
     * can be dismissed closes; one that is a permanent part of its screen has
     * nothing to do and hides the button instead.
     */
    onClose: (() -> Unit)? = null,
    /**
     * More for the text field itself, after the bar's own: a second focus
     * requester for a screen that sends the caret here from a key, a test's
     * name for it. The bar's layout is not the caller's to change.
     */
    fieldModifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }

    LaunchedEffect(autoFocus) {
        if (autoFocus) runCatching { focus.requestFocus() }
    }

    GlassPanel(
        hazeState = hazeState,
        glass = glass,
        modifier = modifier,
        // Anchored at the top of its screen, so the system bar it should hold
        // clear of is the status bar, which its caller already handles.
        avoidNavigationBar = false,
    ) {
        // The pane's margin above and below the field is *inside* the field.
        //
        // As padding round the row, it left the field one line of text tall
        // (24 dp on a phone, 18 on a PC) in a bar twice that: a tap on the
        // glass a few pixels above or below the words landed on the pane and
        // did nothing. The row is the same height as before and so is the
        // pane; only what a finger can hit has grown.
        val hasButton = query.isNotEmpty() || onClose != null
        Column(modifier = Modifier.padding(start = BAR_MARGIN)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(ICON_SIZE),
                )
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    enabled = enabled,
                    singleLine = true,
                    // What is typed is text, not a title: Regular, whatever the row titles are.
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Normal,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            onSubmit()
                            keyboard?.hide()
                        },
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focus)
                        .then(fieldModifier),
                    // BasicTextField rather than a Material one because those
                    // bring a container, an indicator and their own vertical
                    // padding, all of which have to be knocked back out to sit
                    // on glass — and the knocking out was where the six bars
                    // drifted apart from each other.
                    decorationBox = { inner ->
                        Box(
                            modifier = Modifier
                                // As tall as the row was: its button's
                                // height, or the magnifier's where the words
                                // are shorter than it. No strip of dead glass
                                // is left above and below.
                                .heightIn(min = (if (hasButton) BUTTON_SIZE else ICON_SIZE) + BAR_MARGIN * 2)
                                .padding(vertical = BAR_MARGIN),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    text = placeholder,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Normal),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            // The words keep the whole width, as they had it.
                            Box(Modifier.fillMaxWidth(), propagateMinConstraints = true) { inner() }
                        }
                    },
                )
                if (hasButton) {
                    // What a finger hits is the whole end of the bar, margin
                    // and all (44 by 56 dp); the circle that answers is the
                    // 32 dp it always was, where it always was. As an icon
                    // button of 32 it was smaller than a fingertip.
                    val presses = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(width = BUTTON_SIZE + BAR_MARGIN, height = BUTTON_SIZE + BAR_MARGIN * 2)
                            .clickable(interactionSource = presses, indication = null, role = Role.Button) {
                                if (query.isEmpty()) onClose?.invoke() else onQueryChange("")
                            },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Box(
                            modifier = Modifier.size(BUTTON_SIZE).clip(CircleShape).indication(presses, ripple()),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = if (query.isEmpty()) closeSearchLabel() else clearSearchLabel(),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.width(BAR_MARGIN))
                }
            }
            // Under the row, where it always was: the row now holds the
            // margin that used to be the pane's, so what hangs under it is
            // drawn that much higher and leaves the same margin at the foot.
            Column(Modifier.offset(y = -BAR_MARGIN).padding(end = BAR_MARGIN)) { content() }
        }
    }
}

/** The pane's margin round the field. */
private val BAR_MARGIN = 12.dp

/** The clear and close button. */
private val BUTTON_SIZE = 32.dp

/** The magnifier before the field. */
private val ICON_SIZE = 20.dp
