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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import org.xml.sax.InputSource
import tf.monochrome.android.domain.model.TypeDefaults
import tf.monochrome.android.domain.model.TypeRole
import tf.monochrome.android.ui.theme.getColorScheme
import java.util.concurrent.ConcurrentHashMap

/** The theme a new install starts with, the phone's (`PreferencesManager`). */
const val DEFAULT_THEME = "monochrome_dark"

/**
 * The app's look, on Windows: the phone's colour schemes (`ColorSchemes.kt`,
 * the same file), its type scale (`TypeDefaults`, the same file) and its
 * typeface (Inter, the same font files). Nothing here is a second copy.
 */
@Composable
fun TryptifyDesktopTheme(themeKey: String, content: @Composable () -> Unit) {
    val scheme = remember(themeKey) { getColorScheme(themeKey) }
    MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
}

val InterFamily: FontFamily = FontFamily(
    Font("font/inter_light.ttf", FontWeight.Light),
    Font("font/inter_regular.ttf", FontWeight.Normal),
    Font("font/inter_medium.ttf", FontWeight.Medium),
    Font("font/inter_semibold.ttf", FontWeight.SemiBold),
    Font("font/inter_bold.ttf", FontWeight.Bold),
)

/** The phone's scale in [family], before the listener's own typography table (not on Windows yet). */
fun typographyOf(family: FontFamily): Typography {
    fun style(role: TypeRole): TextStyle {
        val spec = TypeDefaults.of(role)
        return TextStyle(
            fontFamily = family,
            fontWeight = FontWeight(spec.weight),
            fontSize = spec.sizeSp.sp,
            lineHeight = spec.lineHeightSp.sp,
            letterSpacing = spec.letterSpacingSp.sp,
        )
    }
    return Typography(
        displayLarge = style(TypeRole.DISPLAY_LARGE),
        displayMedium = style(TypeRole.DISPLAY_MEDIUM),
        displaySmall = style(TypeRole.DISPLAY_SMALL),
        headlineLarge = style(TypeRole.HEADLINE_LARGE),
        headlineMedium = style(TypeRole.HEADLINE_MEDIUM),
        headlineSmall = style(TypeRole.HEADLINE_SMALL),
        titleLarge = style(TypeRole.TITLE_LARGE),
        titleMedium = style(TypeRole.TITLE_MEDIUM),
        titleSmall = style(TypeRole.TITLE_SMALL),
        bodyLarge = style(TypeRole.BODY_LARGE),
        bodyMedium = style(TypeRole.BODY_MEDIUM),
        bodySmall = style(TypeRole.BODY_SMALL),
        labelLarge = style(TypeRole.LABEL_LARGE),
        labelMedium = style(TypeRole.LABEL_MEDIUM),
        labelSmall = style(TypeRole.LABEL_SMALL),
    )
}

val AppTypography: Typography by lazy { typographyOf(InterFamily) }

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
