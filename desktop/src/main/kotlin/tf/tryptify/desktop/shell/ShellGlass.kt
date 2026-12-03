package tf.tryptify.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.monochrome.android.performance.LocalPerformanceProfile
import tf.monochrome.android.ui.components.FLOATING_FALLBACK_MIN_ALPHA
import tf.monochrome.android.ui.components.GlassInkScope
import tf.monochrome.android.ui.components.GlassMaterial
import tf.monochrome.android.ui.components.PressableGlass
import tf.monochrome.android.ui.components.glassBase
import tf.monochrome.android.ui.components.shaderGlassFor
import tf.monochrome.android.ui.navigation.LocalAppHaze
import tf.monochrome.android.ui.navigation.LocalMiniPlayerGlass
import tf.monochrome.android.ui.player.GlassBarShadow
import tf.monochrome.android.ui.player.rememberLiquidGlassAvailable
import tf.monochrome.android.ui.theme.glassTint

// The window's frame, in the phone's glass.
//
// Nothing here is a second glass. A pane is the phone's own recipe
// (`GlassMaterial`: the live lens or the frost, and the slab the shader
// bevels), from the phone's own settings (`PlayerGlassSettings`, the Studio's
// "UI panels" material for the frame and "Player" for what is playing), drawn
// by the phone's own files (`shared/`). What is the PC's is where the panes
// are: docs/windows-port.md, "Glass".

/** The gap round a pane: between it and the window's edge, and between two panes. */
internal val ChromeGap = 12.dp

/** The corner of the frame's large panes: the sidebar, the bars, the side panel. */
internal val ChromeCorner = 22.dp

/**
 * How far the frame's glass reaches over the page at its top and bottom. A
 * page scrolls under it, so its first and last rows stop clear of it
 * ([ScrollPage]). The phone's pages do the same under its bars
 * (`LocalBottomChromeInset`).
 */
val LocalPageInsets = compositionLocalOf { PaddingValues(0.dp) }

/**
 * A pane of the app's glass, of any size: the sidebar, a bar, a card.
 *
 * `GlassPanel` is this for a sheet, with a sheet's width and margins built
 * in; this is the same three layers without them. The page it bends is the
 * app's ([LocalAppHaze]), which this pane must be drawn beside and never
 * inside (docs/ui-invariants.md, "Glass"). Inside the page there is no
 * backdrop to take ([LocalAppHaze] is null there) and a pane is the slab
 * alone.
 */
@Composable
fun GlassPane(
    modifier: Modifier = Modifier,
    corner: Dp = ChromeCorner,
    glass: PlayerGlassSettings = LocalMiniPlayerGlass.current,
    /** The player sheet's frost instead of the live lens: for a pane over the page that holds text of its own. */
    frosted: Boolean = false,
    shadow: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val haze = LocalAppHaze.current
    val shape = remember(corner) { RoundedCornerShape(corner) }
    // The shadow is the phone's, under the same condition as its bars': only
    // where the pane is opaque glass, which then covers all of it but the
    // spill round the edge.
    val casts = shadow && haze != null && LocalPerformanceProfile.current.allowHazeBlur &&
        shaderGlassFor(glass) && rememberLiquidGlassAvailable(glass)
    Box(modifier, propagateMinConstraints = true) {
        if (casts) GlassBarShadow(glass = glass, tint = glassTint(glass.tintColor), shape = shape)
        // With the glass removed the pane is all but solid: it floats over a
        // page of text, which would read through its own (the phone's rule
        // for a floating pane).
        Box(Modifier.clip(shape).glassBase(glass, shape, FLOATING_FALLBACK_MIN_ALPHA), propagateMinConstraints = true) {
            GlassMaterial(hazeState = haze, glass = glass, corner = corner, frosted = frosted)
            GlassInkScope(glass) { Box(content = content) }
        }
    }
}

/**
 * A round button of glass with an icon in it: Back, Forward, play. The
 * phone's `PressableGlass`, which swells under the press, with what a mouse
 * and a keyboard add: it lightens under the pointer, says what it is and its
 * shortcut, and is ringed while the keyboard has it.
 */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    command: Command? = null,
    enabled: Boolean = true,
    tag: String? = null,
    sizeDp: Int = 40,
    iconDp: Int = 22,
    shape: Shape = CircleShape,
    /** The icon's colour while enabled; the glass's own ink when null. */
    tint: Color? = null,
) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Tip(label, command, modifier) {
        PressableGlass(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            hazeState = LocalAppHaze.current,
            onClickLabel = label,
            modifier = Modifier
                .size(sizeDp.dp)
                .focusRing(shape)
                .hoverable(hover, enabled)
                .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        ) {
            if (hovered && enabled) {
                Box(Modifier.fillMaxSize().background(LocalContentColor.current.copy(alpha = 0.10f)))
            }
            val ink = when {
                !enabled -> LocalContentColor.current.copy(alpha = 0.38f)
                tint != null -> tint
                else -> LocalContentColor.current
            }
            Icon(icon, contentDescription = label, tint = ink, modifier = Modifier.size(iconDp.dp).align(Alignment.Center))
        }
    }
}

/**
 * The page's ground: the theme's page colour, with two soft pools of the
 * theme's own colours in it.
 *
 * The phone's page is one flat colour, and its glass has covers and lists
 * under it wherever it is. A wide window has long stretches of bare page
 * under its sidebar and bars, and glass over one flat colour is a grey
 * pane: there is nothing for it to bend. This gives it something, from the
 * theme, quiet enough to read as the page. It is the PC's own until a
 * theme's picture and the covers are here.
 */
@Composable
fun ShellGround(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.drawBehind {
            drawRect(scheme.background)
            val reach = size.maxDimension * 0.75f
            drawRect(
                Brush.radialGradient(
                    0f to scheme.primary.copy(alpha = 0.16f),
                    1f to Color.Transparent,
                    center = Offset(size.width * 0.08f, 0f),
                    radius = reach,
                ),
            )
            drawRect(
                Brush.radialGradient(
                    0f to scheme.tertiary.copy(alpha = 0.13f),
                    1f to Color.Transparent,
                    center = Offset(size.width, size.height),
                    radius = reach,
                ),
            )
        },
    )
}

/** Provides what every pane in [content] reads: the settings of the frame's glass. */
@Composable
internal fun FrameGlass(glass: PlayerGlassSettings, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalMiniPlayerGlass provides glass,
        tf.monochrome.android.ui.player.LocalPlayerGlass provides glass,
        content = content,
    )
}
