package tf.monochrome.android.ui.theme

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily

/**
 * The themes this device can actually honour, for the picker to list.
 *
 * [themeDisplayNames] is the full catalogue and stays that way — the Settings
 * subtitle looks a stored key up in it, and a device that cannot *offer* the
 * system palette must still be able to *name* it if the preference arrived from
 * a backup or from a newer Android on the same account.
 *
 * What is filtered here is only what may be chosen. Below Android 12 there is no
 * system palette to read, and [rememberMaterialYouScheme] returns null so
 * [MonochromeTheme] falls through to Monochrome. Offering a name that silently
 * resolves to a different theme is worse than not offering it: the listener
 * picks "System colors", gets Monochrome, and has no way to tell whether the
 * setting failed or their wallpaper is simply grey.
 *
 * [sdkInt] is a parameter rather than a direct read so this stays a pure
 * function the JVM unit tests can drive at both sides of the boundary; the app
 * always calls it with the default.
 */
fun selectableThemes(sdkInt: Int = Build.VERSION.SDK_INT): Map<String, String> =
    if (sdkInt >= Build.VERSION_CODES.S) themeDisplayNames
    else themeDisplayNames - MATERIAL_YOU_KEY

/**
 * One colour from the palette the scheme is about to be built from, used only as
 * a cache key.
 *
 * Which resource is the right one to watch depends on which builder will run.
 * From API 34 the scheme comes from the Material 3 *role* resources, and those
 * are the only ones the Contrast accessibility setting moves — the older
 * `system_accent1_*` ramp is left untouched by a contrast change, so seeding
 * from the ramp there would read a palette that never appears to change while
 * the whole system repaints around it. Below 34 the ramp is all there is.
 *
 * Annotated rather than guarded again internally: the ramp does not exist below
 * Android 12 and reading it there would throw, so the caller's early return is
 * the real precondition and this states it where the compiler can check it.
 */
@RequiresApi(Build.VERSION_CODES.S)
private fun systemPaletteSeed(context: Context, dark: Boolean): Int {
    val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        if (dark) android.R.color.system_primary_dark else android.R.color.system_primary_light
    } else {
        android.R.color.system_accent1_500
    }
    return context.resources.getColor(id, context.theme)
}

/**
 * The OS's own palette, as a scheme. Null below Android 12, where no such
 * palette exists, so callers can fall back to a built-in theme.
 *
 * Deliberately a thin call into Material 3 rather than a hand-rolled read of
 * `android.R.color.system_*`. From API 34 `dynamicDarkColorScheme` already
 * dispatches to a builder that reads those role resources directly, which is
 * what makes this match the rest of the system exactly — featured colours and
 * the Contrast setting included — instead of re-deriving a palette from the
 * older accent ramps. Reimplementing that mapping here would duplicate thirty-odd
 * slots the library already gets right and would go stale the next time the
 * platform adds a role.
 *
 * The [remember] is not an optimisation to taste. This sits at the theme root,
 * which recomposes continuously for the whole colour cross-fade window every
 * time the track changes (see `ColorBlend.millisFor` in MainActivity), and
 * building a scheme allocates every slot; without it this churned one full
 * ColorScheme per frame of every transition.
 *
 * Keyed on a colour read out of the palette rather than on the context, because
 * the context is not reliably a new one when the palette moves. Changing System
 * colors swaps a resource overlay, which normally recreates the activity — but
 * this activity declares `uiMode` in its own `configChanges` and so survives a
 * light/dark switch, and nothing obliges an OEM skin to deliver a contrast or
 * palette change any differently. Re-reading one colour per recomposition costs
 * a cached resource lookup and makes the cache self-invalidating whichever way
 * the change arrives.
 */
@Composable
fun rememberMaterialYouScheme(dark: Boolean): ColorScheme? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val context = LocalContext.current
    val seed = systemPaletteSeed(context, dark)
    return remember(context, dark, seed) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
}

/**
 * A pair of ARGB colours the listener picked, for the custom-theme override.
 * Held as ints so it is a stable, equals-comparable key — a [Color]-based one
 * would still work, but this is what the store hands back.
 */
data class CustomThemeColors(val accent: Int, val background: Int)

@Composable
fun MonochromeTheme(
    themeName: String = "monochrome_dark",
    fontScale: Float = 1.0f,
    customFontFamily: FontFamily? = null,
    /** Settings › Fonts › Typography: per style, a font, weight, size and spacing. */
    typographySettings: tf.monochrome.android.domain.model.TypographySettings =
        tf.monochrome.android.domain.model.TypographySettings.DEFAULT,
    /** The fonts the table draws with, loaded at their widths: by (font id, null for the main font; width). */
    typographyFonts: Map<Pair<String?, Int>, WidthFont> = emptyMap(),
    /**
     * The album palette as its *state*, not its value.
     *
     * Deliberately unread here. The palette takes a new value as the cross-fade
     * runs, and a value read in this function subscribes the whole composition
     * root to it — every provider below, on every frame of the fade, before
     * anything has decided the colour is even wanted. Passing the state down
     * lets [DynamicColorScope] read it in its own scope, so with the tint off
     * the fade touches the player and nothing else.
     *
     * [dynamicMenus] is the one case that must read it, and does so behind that
     * check so the subscription only exists when the menus really do repaint.
     */
    dynamicPalette: State<DynamicPalette?>? = null,
    paper: Paper = Paper.Crisp,
    /**
     * The listener's own two colours. When [customColors] is set it wins over
     * the named theme, the paper and Material You alike — it is the deliberate
     * override the "Custom colors" switch turns on, so nothing else gets to
     * quietly decide the scheme out from under it.
     */
    customColors: CustomThemeColors? = null,
    /**
     * "Tint the menus": let the album's colours reach the app-wide scheme, not
     * just the surfaces that opt into [DynamicColorScope]. Ignored when there is
     * no [dynamicPalette] to read.
     */
    dynamicMenus: Boolean = false,
    /**
     * The bypass for the half of [dynamicMenus] people most often do not want:
     * the accent still follows the cover, the ground stays where the theme put
     * it. Only consulted while [dynamicMenus] is on.
     */
    dynamicMenusKeepBackground: Boolean = false,
    content: @Composable () -> Unit
) {
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    // "system" follows the OS dark-mode toggle. In light mode it now reaches
    // for the *light variant of the chosen theme* rather than a single shared
    // white one, so following the system no longer means losing the theme.
    val resolvedTheme = if (themeName == "system") {
        if (systemDark) "monochrome_dark" else lightVariantOf("monochrome")
    } else themeName
    val materialYou = if (resolvedTheme == MATERIAL_YOU_KEY && customColors == null) {
        rememberMaterialYouScheme(dark = systemDark)
    } else null
    val chosen = when {
        customColors != null ->
            customScheme(Color(customColors.accent), Color(customColors.background))
        materialYou != null -> materialYou
        else -> getColorScheme(resolvedTheme, paper)
    }
    val colorScheme = tintedByAlbum(
        base = chosen,
        // Short-circuits: with the tint off this never reads the state, so the
        // fade does not invalidate this function at all.
        palette = if (dynamicMenus) dynamicPalette?.value else null,
        keepBackground = dynamicMenusKeepBackground,
    )
    val family = customFontFamily ?: InterFontFamily
    val typography = remember(fontScale, family, typographySettings, typographyFonts) {
        buildTypography(family, fontScale, typographySettings) { id, width -> typographyFonts[id to width] }
    }

    // By default the album palette is NOT overlaid on the global scheme — doing
    // so bleeds the album accent into the menus. It is published via
    // [LocalDynamicColorPalette] and only the player, mini player and lyrics opt
    // in through [DynamicColorScope]; every other surface keeps the chosen
    // theme. "Tint the menus" is the listener asking for that bleed on purpose,
    // and [tintedByAlbum] above is the only thing that grants it.
    CompositionLocalProvider(LocalDynamicColorPalette provides dynamicPalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}

/**
 * How far the app's ground travels toward the cover's dominant colour.
 *
 * Not all the way, and this is the whole reason the app-wide tint is usable at
 * all. Handing [customScheme] a raw album colour lets every bright cover flip
 * the entire app to a light scheme and every dark one flip it back, so a queue
 * strobes the menus between light and dark from track to track. A quarter of
 * the way keeps the hue plainly visible while the theme goes on deciding
 * whether this is a light app or a dark one.
 *
 * The accent takes no such wash — an accent is meant to be loud, and
 * [customScheme] already floors it for contrast wherever it lands.
 */
private const val ALBUM_GROUND_MIX = 0.25f

/**
 * The theme's ground carried a quarter of the way toward the cover's.
 *
 * Pulled out of [tintedByAlbum] so `AlbumTintTest` can hold it to the promise
 * the constant makes: whatever is playing, the tinted ground must stay on the
 * same side of the light/dark line as the theme's own, so the menus never flip
 * polarity between two tracks.
 */
internal fun albumTintedGround(base: Color, album: Color): Color =
    lerp(base, album, ALBUM_GROUND_MIX)

/**
 * The app-wide scheme rebuilt around the album, for "Tint the menus".
 *
 * Rebuilt rather than patched: swapping the accent slots the way
 * [DynamicColorScope] does works on a player whose foregrounds are hardcoded
 * white, and falls apart across the menus, where a cover's accent lands on
 * surfaces the base theme derived from a different colour entirely and can end
 * up under 4.5:1 on any of them. [customScheme] takes an accent and a ground and
 * derives every other slot from them with the contrast floors applied, which is
 * exactly this job — the same machinery the listener's own two colours use.
 *
 * A passthrough when the tint is off, when nothing is playing, or when the cover
 * yielded no palette.
 */
@Composable
private fun tintedByAlbum(
    base: ColorScheme,
    palette: DynamicPalette?,
    keepBackground: Boolean,
): ColorScheme {
    if (palette == null) return base
    return remember(base, palette, keepBackground) {
        customScheme(
            accent = palette.primary,
            background = if (keepBackground) base.background
            else albumTintedGround(base.background, palette.background),
        )
    }
}

/**
 * [content] in the accent of [palette] (the app's, [LocalDynamicColorPalette]),
 * for the menus of a mode that follows the music: Trypt Mania, whose picked
 * song is the palette's source while it is open ([DynamicColorSource]).
 *
 * Through [tintedByAlbum], never [DynamicColorScope]'s slot swap: this covers
 * menus, where a swapped accent can land under 4.5:1. The ground is kept, as the
 * player keeps it; the accent alone follows the cover. Tinting the ground too
 * would tint it twice under "Tint the menus too", once for the playing track
 * and again here, past the quarter that keeps light and dark from flipping.
 *
 * Takes the state, not the value, so the fade recomposes this scope and its
 * content and nothing above it. A passthrough while there is no palette.
 */
@Composable
fun AlbumTintScope(palette: State<DynamicPalette?>?, content: @Composable () -> Unit) {
    // One call site for the content whether or not there is a palette: two
    // would tear down and rebuild everything inside each time a cover with
    // colours followed one without, a game mid-run included.
    MaterialTheme(
        colorScheme = tintedByAlbum(MaterialTheme.colorScheme, palette?.value, keepBackground = true),
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        content = content,
    )
}

/**
 * The album-art-derived palette for the currently playing track, as state:
 * whose value is null when Dynamic Colours is off, nothing is playing, or
 * extraction failed, and the outer state is null when no source is providing
 * one at all. Published by [MonochromeTheme] and consumed by
 * [DynamicColorScope]. Kept out of the global MaterialTheme on purpose so the
 * menus never pick up the album accent.
 *
 * The state rather than the value, so that reading it is a choice each consumer
 * makes in its own recompose scope. It changes as the cross-fade runs, and
 * publishing the value would have every provider between here and the player
 * recompose on every frame of it whether or not they paint with the colour.
 */
val LocalDynamicColorPalette = compositionLocalOf<State<DynamicPalette?>?> { null }

/**
 * What colour a sheet of glass should be tinted.
 *
 * A tint the listener set by hand wins outright — they picked it, and nothing
 * else is entitled to overrule them. Otherwise the current scheme's primary.
 *
 * Deliberately *not* the album palette directly. Reading it here made every
 * pane in the app drift with what was playing, menus and search bars included,
 * which is the bleed the theme goes out of its way to prevent. The album
 * reaches the glass the same way it reaches everything else — by the screen
 * opting into [DynamicColorScope], where the scheme's own primary becomes the
 * album's. That keeps it to the places where following the music is the point:
 * the player, the world radio globe, and Trypt Mania ([AlbumTintScope], the
 * song picked on its wheel).
 */
@Composable
fun glassTint(explicitArgb: Int): Color {
    if (explicitArgb != 0) return Color(explicitArgb)
    // Inside a pane, the accent its text was moved to is not the glass's
    // colour: a chip on a sheet is tinted as the sheet is.
    return tf.monochrome.android.ui.components.LocalGlassAccent.current ?: MaterialTheme.colorScheme.primary
}

/**
 * Overlays the album-art dynamic palette ([LocalDynamicColorPalette]) onto the
 * current colour scheme for [content] only — swapping the same primary/secondary
 * slots the app-wide theme used to. Wrap the player, mini player and lyrics in
 * this so they follow the album art while the rest of the UI (the menus) stays
 * on the user's chosen theme. A transparent passthrough when no palette is set.
 */
@Composable
fun DynamicColorScope(content: @Composable () -> Unit) {
    // The read that the theme root deliberately does not do. It happens here,
    // inside a restartable scope, so a moving palette recomposes this and its
    // content rather than the whole app.
    val palette = LocalDynamicColorPalette.current?.value
    if (palette == null) {
        content()
        return
    }
    val base = MaterialTheme.colorScheme
    val scheme = remember(base, palette) {
        base.copy(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            primaryContainer = palette.primaryContainer,
            secondary = palette.secondary,
            onSecondary = palette.onSecondary,
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        content = content,
    )
}
