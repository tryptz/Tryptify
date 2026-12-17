package tf.monochrome.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tf.monochrome.android.R
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.ui.theme.MonoDimens
import androidx.compose.ui.res.stringResource

/**
 * How a catalog presents itself on a pill: name, colour and mark.
 *
 * [light] and [dark] are the same brand hue at two lightnesses. The official
 * colours are tuned for white backgrounds; as text on this app's dark surfaces
 * Qobuz teal and Deezer purple are hard to read, so dark themes get a lifted
 * shade. A null colour means "the theme's own" — TIDAL's brand is black and
 * white, and the non-catalog sources have no brand at all.
 */
data class SourceBrand(
    val label: String,
    val light: Color?,
    val dark: Color?,
    @DrawableRes val logo: Int? = null,
    val icon: ImageVector? = null,
    // Monochrome marks are tinted with the text colour; coloured marks draw as-is.
    val tintLogo: Boolean = false,
    /** For a source that is a word rather than a brand; shown instead of [label]. */
    @androidx.annotation.StringRes val labelRes: Int? = null,
)

// The Qobuz and Deezer marks are PNGs cut from the brands' own artwork
// (drawable-nodpi, 192px): the Qobuz record "Q", and Deezer's heart. Qobuz's
// colour is the teal at the top of its brand gradient; Deezer's is the heart's.
fun SourceType.brand(): SourceBrand = when (this) {
    SourceType.API -> SourceBrand("TIDAL", null, null, logo = R.drawable.logo_tidal, tintLogo = true)
    SourceType.QOBUZ -> SourceBrand("Qobuz", Color(0xFF0F6F78), Color(0xFF4FC3C4), logo = R.drawable.logo_qobuz)
    SourceType.DEEZER -> SourceBrand("Deezer", Color(0xFFA238FF), Color(0xFFC98BFF), logo = R.drawable.logo_deezer)
    SourceType.LOCAL -> SourceBrand("Local", labelRes = R.string.source_local, light = null, dark = null, icon = Icons.Default.PhoneAndroid)
    SourceType.COLLECTION -> SourceBrand("Collection", labelRes = R.string.source_collection, light = null, dark = null, icon = Icons.Default.LibraryMusic)
    SourceType.LIVE_RADIO -> SourceBrand("Live", labelRes = R.string.source_live, light = null, dark = null, icon = Icons.Default.Radio)
    // A saved song from a service the app no longer has: it plays only from a download.
    SourceType.RETIRED -> SourceBrand("Unavailable", labelRes = R.string.source_retired, light = null, dark = null, icon = Icons.Default.Block)
    // Navidrome, Gonic, Airsonic… all the same to the listener: their own server.
    SourceType.SUBSONIC -> SourceBrand("My server", labelRes = R.string.source_subsonic, light = null, dark = null, icon = Icons.Default.Dns)
    // YouTube is fetched on the phone, SoundCloud through the built-in
    // trypt-hifi-scxyt server. The marks are vectors in the brands' own
    // colours: YouTube's red play button, SoundCloud's orange cloud
    // simplified to read at pill size. The light-theme text is darker than
    // the brand, as Qobuz's is: the label sits on the pill's own 14% tint of
    // its colour, over any light surface, Warm paper's #F0EAE0 the darkest.
    // There the brands' #FF0000 and #FF5500 read about 2.5:1, and even
    // #CC0000 and #B83D00 only 3.8:1; these read 4.75:1 and 4.9:1 at worst,
    // AA for the small label on every light theme. The marks keep the true
    // colours.
    SourceType.YOUTUBE -> SourceBrand("YouTube", Color(0xFFB00000), Color(0xFFFF5C5C), logo = R.drawable.logo_youtube)
    SourceType.SOUNDCLOUD -> SourceBrand("SoundCloud", Color(0xFF9C3300), Color(0xFFFF8A4C), logo = R.drawable.logo_soundcloud)
}

/** The brand colour for the current theme, or the theme's own when the brand has none. */
@Composable
fun SourceBrand.color(): Color {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return (if (isDark) dark else light) ?: MaterialTheme.colorScheme.onSurface
}

/** The brand mark at [size]: the catalog's logo, or a stand-in icon for non-catalog sources. */
@Composable
fun SourceBrandMark(brand: SourceBrand, size: Dp, tint: Color = brand.color()) {
    when {
        brand.logo != null -> Icon(
            painter = painterResource(brand.logo),
            contentDescription = null,
            tint = if (brand.tintLogo) tint else Color.Unspecified,
            modifier = Modifier.size(size),
        )
        brand.icon != null -> Icon(
            imageVector = brand.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size),
        )
    }
}

/** Small "where this result comes from" pill: brand mark plus name, in the brand colour. */
@Composable
fun SourcePill(source: SourceType, modifier: Modifier = Modifier) {
    val brand = source.brand()
    val color = brand.color()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f),
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 8.dp, top = MonoDimens.badgePaddingV, bottom = MonoDimens.badgePaddingV),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SourceBrandMark(brand, size = 11.dp, tint = color)
            Text(text = brand.labelRes?.let { stringResource(it) } ?: brand.label, style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

/**
 * The player's source tag: the catalog the song was picked from, and — when
 * its audio comes from somewhere else — "via" where it does come from, so a
 * TIDAL pick heard from Qobuz, or one played from its download, never passes as the catalog it is not.
 */
@Composable
fun PlayerSourceTag(source: SourceType, via: SourceType?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SourcePill(source)
        if (via != null && via != source) {
            Text(
                text = "via",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SourcePill(via)
        }
    }
}

/** What the player is playing from: (picked from, heard via). Null hides the tag. */
val LocalPlayerSource = androidx.compose.runtime.staticCompositionLocalOf<Pair<SourceType, SourceType?>?> { null }
