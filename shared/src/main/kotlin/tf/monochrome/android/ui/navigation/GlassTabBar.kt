package tf.monochrome.android.ui.navigation

import tf.monochrome.android.ui.components.materialSurface
import tf.monochrome.android.ui.player.glassFrost
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import tf.monochrome.android.performance.LocalPerformanceProfile
import tf.monochrome.android.ui.player.BackdropArtFit
import tf.monochrome.android.ui.player.LocalPlayerBackdrop
import tf.monochrome.android.ui.player.LocalPlayerGlass
import tf.monochrome.android.ui.player.PlayerBackdrop
import tf.monochrome.android.ui.player.playerFrostTint
import tf.monochrome.android.ui.player.playerGlass
import tf.monochrome.android.ui.player.LIVE_LENS_CHROME_BLUR_SHARE
import tf.monochrome.android.ui.player.GlassBarShadow
import tf.monochrome.android.ui.player.LIVE_LENS_GLASS
import tf.monochrome.android.ui.player.liveGlassLens
import tf.monochrome.android.ui.player.liveLensCompiles
import tf.monochrome.android.ui.player.rememberLiquidGlassAvailable
import tf.monochrome.android.ui.theme.PressSpring
import tf.monochrome.android.ui.theme.glassTint
import tf.monochrome.android.ui.theme.reduceMotion

/** Height of the tab pill and the round Search button beside it. */
internal val TabBarHeight = 64.dp

private val TabGlyph = 26.dp
// Where the glyph sits in the slot when it has a title under it. The punch and
// the overlay both read this, so a hole can never drift off the glyph that
// lights up over it.
private val TabGlyphTop = 9.dp
private val TabLabelGap = 3.dp

/**
 * The smallest a tab title may shrink to fit its slot. In the app's own
 * Inter the longest translation on offer, French "Bibliothèque", fits well
 * above it; in a wide font of the listener's (Orbitron's letters are about
 * a fifth wider) it and "Rechercher" in the round Search button reach
 * 8.5 sp and were cut mid-word there. Smaller than this a Latin label
 * stops reading at arm's length.
 */
internal const val MIN_TAB_LABEL_SP = 7f

// Room for the lit glyph's bloom; see PlayerActionDock's DockBloomPadding for
// why a blur needs margin around the glyph it smears.
private val TabBloomPadding = 12.dp
private val TabBloomBox = TabGlyph + TabBloomPadding * 2

/**
 * A row of tabs carved out of one sheet of glass — the player dock's material,
 * with a title under each glyph.
 *
 * Built exactly like the mini player, because it sits beside it and is the same
 * material: the frost of the app behind it, then a solid slab of the bar's tint
 * relit by the glass shader, with every glyph punched out of the slab so the
 * frosted backdrop shows through and the shader bevels each cut edge. The
 * selected tab's glyph lights up over its hole in [accent], with the dock's
 * bloom, and the slab swells under whichever tab is pressed.
 *
 * Titles are drawn as plain text rather than punched. The glyphs are chunky on
 * purpose — the bevel needs about 3dp of stroke to read as an edge — and an
 * 11sp title's strokes are thinner than the bevel itself, so etched titles
 * would come out as a smear.
 *
 * Used three ways: the four-tab pill, the round Search button (one tab), and
 * the minimised pill the bar folds down to on scroll ([showLabels] false, one
 * tab: the glyph alone, centred).
 *
 * Without the shader — below API 33, glass off, or a device that cannot compile
 * it — the app shows FlatTabChrome instead, Material 3's navigation bar. This
 * bar then only ever runs without it in a preview (the Studio's UI panels tab
 * with the panels' glass off), where it is a Material 3 surface with ordinary
 * icons, like the mini player's.
 *
 * What a tab is belongs to each build: the phone's are its `AppTab`s, with
 * their drawables and string resources (`AppTabBar.kt`), the Windows
 * window's are its sections. So the bar is told how to draw a tab's [glyph]
 * and what its [label] says. [slotModifier] is for a window's own needs on
 * each tab's slot (a test's name, the keyboard's focus ring); the phone
 * passes none.
 */
@Composable
internal fun <T> GlassTabBar(
    tabs: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    glyph: @Composable (T) -> Painter,
    label: @Composable (T) -> String,
    accent: Color,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    showLabels: Boolean = true,
    slotModifier: (T) -> Modifier = { Modifier },
) {
    val shape = RoundedCornerShape(TabBarHeight / 2)
    val painters = tabs.map { glyph(it) }
    val glyphTop = if (showLabels) TabGlyphTop else (TabBarHeight - TabGlyph) / 2

    // One interaction source per tab, so the slab knows which one is held. The
    // dome is placed on the pressed tab, not animated to it — see the dock.
    val sources = remember(tabs.size) { List(tabs.size) { MutableInteractionSource() } }
    val pressed = sources.map { it.collectIsPressedAsState() }
    val pressedIndex = pressed.indexOfFirst { it.value }
    val bulgeSlot = remember { mutableIntStateOf(0) }
    LaunchedEffect(pressedIndex) { if (pressedIndex >= 0) bulgeSlot.intValue = pressedIndex }
    val bulgeAmt by animateFloatAsState(
        targetValue = if (pressedIndex >= 0) 1f else 0f,
        animationSpec = PressSpring,
        label = "tabBulge",
    )

    val glass = LocalPlayerGlass.current
    val tint = glassTint(glass.tintColor)
    val shaderGlass = rememberLiquidGlassAvailable()

    // The same live lens as the mini player's, with the same blur share, frost
    // and tint, so the two read as one material side by side. Decided out here
    // because the shadow needs it too: it only draws over an opaque backdrop
    // pane (the lens or the haze blur), which covers its footprint.
    val profile = LocalPerformanceProfile.current
    val liveLens = shaderGlass && LIVE_LENS_GLASS && liveLensCompiles &&
        hazeState != null && profile.allowHazeBlur
    val backdropPane = shaderGlass &&
        (liveLens || (hazeState != null && profile.allowHazeBlur && glass.hazeBlurDp > 0f))

    // Unclipped, so the shadow can spill past the pill's edge; the bar itself
    // is clipped inside.
    Box(modifier = modifier.height(TabBarHeight)) {
    if (backdropPane) {
        GlassBarShadow(glass = glass, tint = tint, shape = shape)
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .then(if (shaderGlass) Modifier else Modifier.materialSurface(shape = shape)),
    ) {
        if (shaderGlass) {
            if (liveLens && hazeState != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val frostBg = MaterialTheme.colorScheme.background
                Box(
                    Modifier
                        .matchParentSize()
                        .liveGlassLens(
                            hazeState = hazeState,
                            corner = Dp.Infinity,
                            frost = playerFrostTint(glass, isDark = frostBg.luminance() <= 0.5f),
                            glass = glass,
                            blurShare = LIVE_LENS_CHROME_BLUR_SHARE,
                        ),
                )
            } else if (hazeState != null && profile.allowHazeBlur && glass.hazeBlurDp > 0f) {
                val frostBg = MaterialTheme.colorScheme.background
                Box(
                    Modifier
                        .matchParentSize()
                        .glassFrost(state = hazeState, glass = glass, ground = frostBg),
                )
            }

            // No cover to lens: the bar is chrome, not a window onto artwork,
            // so the backdrop is the flat tint the shader reconstructs exactly.
            val backdrop = remember(tint) {
                PlayerBackdrop(dominant = tint, secondary = tint, fit = BackdropArtFit.PANE)
            }
            CompositionLocalProvider(LocalPlayerBackdrop provides backdrop) {
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .playerGlass(
                            tint = tint,
                            bulgeCenter = Offset((bulgeSlot.intValue + 0.5f) / tabs.size, 0.5f),
                            bulgeAmount = { bulgeAmt },
                            // Sized to the tab, not to the bar. The shader's
                            // default is a sixth of the bar's width, which on
                            // the four-tab pill is two thirds of one tab — and
                            // on the round Search button, a one-tab bar, was a
                            // sixth of a small circle: a dimple next to the
                            // dome every other tab swells. Two thirds of a slot
                            // reproduces the pill exactly and gives Search the
                            // same press. Every bar is at least as wide as it
                            // is tall, so the fraction of the longest side is a
                            // fraction of the width.
                            bulgeRadiusFraction = TAB_DOME_OF_SLOT / tabs.size,
                            lensCorner = Dp.Infinity,
                            liveUnder = liveLens,
                        )
                        // One offscreen layer, so the punch clears only the
                        // glyphs and never the app behind the bar.
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
                ) {
                    val corner = size.height / 2f
                    // Solid, never faint: the shader builds its bevel from this
                    // fill's alpha, and the body opacity is what makes it see-through.
                    drawRoundRect(color = tint, cornerRadius = CornerRadius(corner, corner))
                    punchTabGlyphs(painters, glyphTop)
                }
            }
        }

        // The labels read on this glass: light on dark glass, dark on light.
        tf.monochrome.android.ui.components.GlassInkScope(glass) {
        Row(modifier = Modifier.matchParentSize()) {
            tabs.forEachIndexed { i, tab ->
                TabSlot(
                    label = label(tab),
                    painter = painters[i],
                    selected = tab == selected,
                    accent = accent,
                    showLabel = showLabels,
                    glyphTop = glyphTop,
                    // Over a punched hole the glyph is only drawn when lit; on
                    // the fallback pane every glyph is an ordinary icon.
                    carved = shaderGlass,
                    interactionSource = sources[i],
                    onClick = { onSelect(tab) },
                    modifier = Modifier.weight(1f).then(slotModifier(tab)),
                )
            }
        }
        }
    }
    }
}

/** The press dome's radius as a fraction of one tab's width. */
private const val TAB_DOME_OF_SLOT = 2f / 3f

/** Erase each glyph from the slab, centred in its equal-width slot. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.punchTabGlyphs(
    painters: List<Painter>,
    glyphTop: Dp,
) {
    val glyphPx = TabGlyph.toPx()
    val top = glyphTop.toPx()
    // Anti-aliased DstOut and whole-pixel placement: the same hygiene as the
    // dock and the mini player, or the holes come out stair-stepped and soft.
    val punch = Paint().apply {
        blendMode = BlendMode.DstOut
        isAntiAlias = true
    }
    val canvas = drawContext.canvas
    canvas.saveLayer(Rect(0f, 0f, size.width, size.height), punch)
    painters.forEachIndexed { i, painter ->
        val cx = size.width * (i + 0.5f) / painters.size
        translate(kotlin.math.round(cx - glyphPx / 2f), kotlin.math.round(top)) {
            with(painter) { draw(Size(glyphPx, glyphPx)) }
        }
    }
    canvas.restore()
}

@Composable
private fun TabSlot(
    label: String,
    painter: Painter,
    selected: Boolean,
    accent: Color,
    showLabel: Boolean,
    glyphTop: Dp,
    carved: Boolean,
    interactionSource: MutableInteractionSource,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val isPressed by interactionSource.collectIsPressedAsState()
    val still = reduceMotion()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && !still) 0.92f else 1f,
        animationSpec = PressSpring,
        label = "tabScale",
    )
    val lit by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (still) spring(stiffness = Spring.StiffnessHigh) else spring(stiffness = Spring.StiffnessLow),
        label = "tabLit",
    )
    val idle = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)

    Column(
        modifier = modifier
            .fillMaxHeight()
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClickLabel = label,
                onClick = onClick,
            )
            .graphicsLayer { scaleX = scale; scaleY = scale },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Spacer(Modifier.height(glyphTop))
        Box(modifier = Modifier.size(TabGlyph), contentAlignment = Alignment.Center) {
            if (carved) {
                if (lit > 0.004f) {
                    Icon(
                        painter = painter,
                        contentDescription = null,
                        modifier = Modifier
                            .requiredSize(TabBloomBox)
                            .blur(radius = 9.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                            .graphicsLayer { alpha = lit }
                            .padding(TabBloomPadding),
                        tint = accent.copy(alpha = 0.6f),
                    )
                    Icon(
                        painter = painter,
                        contentDescription = null,
                        modifier = Modifier.size(TabGlyph).graphicsLayer { alpha = lit },
                        tint = accent,
                    )
                }
            } else {
                Icon(
                    painter = painter,
                    contentDescription = null,
                    modifier = Modifier.size(TabGlyph),
                    tint = androidx.compose.ui.graphics.lerp(idle, accent, lit),
                )
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(TabLabelGap))
            // The pill is a fixed 64dp, so the title follows the system font
            // scale only so far — past that it would push itself out of the
            // bottom of the glass. Apple caps tab labels for the same reason.
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f)),
            ) {
                // Shrunk to fit rather than clipped: a translation is often
                // longer than the English ("Bibliothèque", "Ana Sayfa"), and a
                // clipped label is cut mid-word. Compose's own auto-size picks
                // the largest step from 11sp down that fits on the one line,
                // inside layout — no oversize first pass ever reaches the screen.
                androidx.compose.foundation.text.BasicText(
                    text = label,
                    // From LocalTextStyle, as Material's Text does, so the
                    // label keeps the app's typeface (custom fonts included).
                    style = androidx.compose.material3.LocalTextStyle.current.merge(
                        androidx.compose.ui.text.TextStyle(
                            color = androidx.compose.ui.graphics.lerp(idle, accent, lit),
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                        minFontSize = MIN_TAB_LABEL_SP.sp,
                        maxFontSize = 11.sp,
                        stepSize = 0.5.sp,
                    ),
                )
            }
        }
    }
}
