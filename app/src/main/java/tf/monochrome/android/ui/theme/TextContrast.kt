package tf.monochrome.android.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

// Text that can be read, whatever colours it is handed. The light and custom
// schemes were always built through a contrast floor; the fifteen hand-written
// dark ones were not, and neither were colours faded by hand in a screen. Both
// go through here, so a scheme is checked once where it is made and no screen
// has to know.

/** WCAG AA for text, and for large text and the glyphs that stand for a word. */
internal const val TEXT_CONTRAST = 4.5
internal const val LARGE_CONTRAST = 3.0

/**
 * [color] moved toward black or white only as far as it must be to read on
 * [grounds], the first before the rest. Two mid-tone grounds can lie on either
 * side of what any one colour reads on; then the earlier one is kept, since it
 * is where the colour is mostly used.
 */
internal fun readableOn(color: Color, grounds: List<Color>, minimum: Double = TEXT_CONTRAST): Color {
    var out = color
    grounds.forEachIndexed { i, ground ->
        if (contrastRatio(out, ground) >= minimum) return@forEachIndexed
        val moved = readable(out, ground, minimum)
        if (grounds.take(i).all { contrastRatio(moved, it) >= minimum }) out = moved
    }
    return out
}

/**
 * The scheme with every text colour readable on every surface the app puts it
 * on. A colour that already is stays exactly as it was, so a theme keeps its
 * look and only its unreadable pairs move.
 *
 * Words get 4.5:1 on the page and all its layers. An accent gets that on the
 * page, sheets and menus, and 3:1 on the strongest containers, where it marks
 * something rather than says it.
 */
internal fun ColorScheme.withReadableText(): ColorScheme {
    // Some themes' surfaces let the page through: what is read against is what is seen.
    fun seen(c: Color) = if (c.alpha < 1f) c.compositeOver(background) else c
    val layers = listOf(background, surface, surfaceVariant, surfaceContainerLow, surfaceContainer, surfaceContainerHigh).map(::seen)
    val raised = listOf(surfaceContainerHighest, primaryContainer, secondaryContainer).map(::seen)

    // Its own surface first, then the other layers, then the containers.
    fun words(c: Color, own: Color) = readableOn(c, listOf(seen(own)) + layers + raised)
    fun accent(c: Color): Color {
        val onLayers = readableOn(c, listOf(seen(surface)) + layers)
        val onAll = readableOn(onLayers, raised, LARGE_CONTRAST)
        return if (layers.all { contrastRatio(onAll, it) >= minOf(TEXT_CONTRAST, contrastRatio(onLayers, it)) }) onAll else onLayers
    }
    val primary = accent(primary)
    val secondary = accent(secondary)
    val tertiary = accent(tertiary)
    val error = accent(error)
    return copy(
        primary = primary,
        onPrimary = readableOn(onPrimary, listOf(primary)),
        onPrimaryContainer = readableOn(onPrimaryContainer, listOf(seen(primaryContainer))),
        secondary = secondary,
        onSecondary = readableOn(onSecondary, listOf(secondary)),
        onSecondaryContainer = readableOn(onSecondaryContainer, listOf(seen(secondaryContainer))),
        tertiary = tertiary,
        onTertiary = readableOn(onTertiary, listOf(tertiary)),
        onTertiaryContainer = readableOn(onTertiaryContainer, listOf(seen(tertiaryContainer))),
        error = error,
        onError = readableOn(onError, listOf(error)),
        onErrorContainer = readableOn(onErrorContainer, listOf(seen(errorContainer))),
        onBackground = words(onBackground, background),
        onSurface = words(onSurface, surface),
        onSurfaceVariant = words(onSurfaceVariant, surfaceVariant),
        inverseOnSurface = readableOn(inverseOnSurface, listOf(seen(inverseSurface))),
        inversePrimary = readableOn(inversePrimary, listOf(seen(inverseSurface))),
    )
}

/**
 * The one colour text is on when that is not the theme's page: a pane of
 * glass provides its own ([tf.monochrome.android.ui.components.GlassInkScope]).
 */
internal val LocalTextGround = compositionLocalOf<Color?> { null }

/** The least opacity from [asked] up at which [ink] still reads on every one of [grounds]. */
internal fun quietAlpha(ink: Color, grounds: List<Color>, asked: Float, minimum: Double = TEXT_CONTRAST): Float {
    fun reads(a: Float) = grounds.all { contrastRatio(ink.copy(alpha = a).compositeOver(it), it) >= minimum }
    if (reads(asked)) return asked
    if (!reads(1f)) return 1f
    var low = asked
    var high = 1f
    repeat(12) {
        val mid = (low + high) / 2f
        if (reads(mid)) high = mid else low = mid
    }
    return high
}

/**
 * This colour, quieter: faded to [alpha], or to as much of it as leaves the
 * words readable. For secondary text. A plain `copy(alpha = …)` reads on the
 * theme it was tried on and fades into the cards of the next one.
 */
@Composable
@ReadOnlyComposable
internal fun Color.quiet(alpha: Float): Color {
    val scheme = MaterialTheme.colorScheme
    val grounds = LocalTextGround.current?.let(::listOf) ?: listOf(
        scheme.background, scheme.surface, scheme.surfaceVariant, scheme.surfaceContainer, scheme.surfaceContainerHigh,
    ).map { if (it.alpha < 1f) it.compositeOver(scheme.background) else it }
    return copy(alpha = quietAlpha(copy(alpha = 1f), grounds, alpha * this.alpha))
}
