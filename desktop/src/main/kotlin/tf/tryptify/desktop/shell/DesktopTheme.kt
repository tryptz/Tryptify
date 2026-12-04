package tf.tryptify.desktop.shell

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.res.loadXmlImageVector
import androidx.compose.ui.res.useResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import org.xml.sax.InputSource
import tf.monochrome.android.domain.model.TypeRole
import tf.monochrome.android.domain.model.TypeStyleOverride
import tf.monochrome.android.domain.model.TypographySettings
import tf.monochrome.android.ui.theme.buildTypography
import tf.monochrome.android.ui.theme.getColorScheme
import java.util.concurrent.ConcurrentHashMap
import tf.monochrome.android.data.fonts.DownloadedFont

/** The theme a new install starts with, the phone's (`PreferencesManager`). */
const val DEFAULT_THEME = "monochrome_dark"

/**
 * The app's look, on Windows: the phone's colour schemes (`ColorSchemes.kt`,
 * the same file) and its type, built by the phone's own `buildTypography`
 * (`ui/theme/Type.kt`, shared) from a typography table. Nothing here is a
 * second copy.
 */
@Composable
fun TryptifyDesktopTheme(themeKey: String, content: @Composable () -> Unit) {
    val scheme = remember(themeKey) { getColorScheme(themeKey) }
    MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
}

/** Inter, the phone's own font, from the same font files. */
val InterFamily: FontFamily = FontFamily(
    Font("font/inter_light.ttf", FontWeight.Light),
    Font("font/inter_regular.ttf", FontWeight.Normal),
    Font("font/inter_medium.ttf", FontWeight.Medium),
    Font("font/inter_semibold.ttf", FontWeight.SemiBold),
    Font("font/inter_bold.ttf", FontWeight.Bold),
)

/**
 * Orbitron, the owner's main font on their phone (Settings › Fonts), in its
 * six weights, 400 to 900 (`resources/desktop/font/`, under the SIL Open
 * Font License beside them). The phone fetches it from its font library;
 * this window has none yet, so it ships with it. A style asking for a
 * lighter weight than 400 is drawn at 400, the nearest the font has, as the
 * phone draws it.
 */
val OrbitronFamily: FontFamily = FontFamily(
    (400..900 step 100).map { Font("desktop/font/orbitron_$it.ttf", FontWeight(it)) },
)

/**
 * The owner's typography table, as their phone's Fonts page shows it
 * (2026-12-04): the app's sizes and widths, their own weights. Label Small
 * was not on the screen and keeps the app's.
 */
val FIRST_TYPOGRAPHY: TypographySettings = TypographySettings.DEFAULT
    .with(TypeRole.DISPLAY_LARGE, TypeStyleOverride(weight = 800))
    .with(TypeRole.DISPLAY_MEDIUM, TypeStyleOverride(weight = 400))
    .with(TypeRole.DISPLAY_SMALL, TypeStyleOverride(weight = 200))
    .with(TypeRole.HEADLINE_LARGE, TypeStyleOverride(weight = 900))
    .with(TypeRole.HEADLINE_MEDIUM, TypeStyleOverride(weight = 500))
    .with(TypeRole.HEADLINE_SMALL, TypeStyleOverride(weight = 100))
    .with(TypeRole.TITLE_LARGE, TypeStyleOverride(weight = 200))
    .with(TypeRole.TITLE_SMALL, TypeStyleOverride(weight = 100))
    .with(TypeRole.BODY_LARGE, TypeStyleOverride(weight = 200))
    .with(TypeRole.BODY_MEDIUM, TypeStyleOverride(weight = 900))
    .with(TypeRole.BODY_SMALL, TypeStyleOverride(weight = 200))
    .with(TypeRole.LABEL_LARGE, TypeStyleOverride(weight = 700))
    .with(TypeRole.LABEL_MEDIUM, TypeStyleOverride(weight = 100))

/** The window's type: the owner's table in Orbitron, at 100 % text size. */
val AppTypography: Typography by lazy { buildTypography(OrbitronFamily, 1f, FIRST_TYPOGRAPHY) }

/**
 * The phone's own glyphs (`res/drawable/ic_glass_*.xml`), read as the vector
 * files they are. A name that is not in the build is a bug in
 * `desktop/build.gradle.kts`' list, and `DesktopResourcesTest` names it.
 */
object AppIcons {
    private val cache = ConcurrentHashMap<String, ImageVector>()

    @Suppress("DEPRECATION") // the classpath loaders; Compose's resource library is for a KMP module
    fun load(name: String, density: Density): ImageVector =
        cache.getOrPut("$name@${density.density}") {
            useResource("drawable/$name.xml") { loadXmlImageVector(InputSource(it), density) }
        }
}

@Composable
fun appIcon(name: String): ImageVector {
    val density = LocalDensity.current
    return remember(name, density) { AppIcons.load(name, density) }
}

/** The window's icon (`resources/desktop/icon.png`, made by `desktop/icons/make_icon.py`). */
@Suppress("DEPRECATION")
fun windowIcon(): Painter = BitmapPainter(useResource("desktop/icon.png", ::loadImageBitmap))

private val googleFamilies = ConcurrentHashMap<List<Pair<Int, String>>, FontFamily>()

/**
 * A downloaded Google family as a font family: each file at its weight. Kept
 * by its files, so a family is made once however often it is asked for. A
 * file that has gone is left out, and a family with none left is Orbitron.
 */
fun googleFamily(font: DownloadedFont): FontFamily {
    val files = font.files.entries.filter { it.value.isFile }.map { it.key to it.value.absolutePath }.sortedBy { it.first }
    if (files.isEmpty()) return OrbitronFamily
    return googleFamilies.getOrPut(files) {
        FontFamily(files.map { (weight, path) -> Font(java.io.File(path), FontWeight(weight)) })
    }
}
