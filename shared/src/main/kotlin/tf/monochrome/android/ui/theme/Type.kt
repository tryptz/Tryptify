package tf.monochrome.android.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.sp
import tf.monochrome.android.domain.model.TypeRole
import tf.monochrome.android.domain.model.TypographySettings

// The app's type, from the Fonts page's table. Shared: the Windows window
// builds its type with this, in its own fonts. Where a font comes from is
// each build's own (the phone's `AppFontFamily.kt` and `InterFont.kt`).

/**
 * A font as a style draws it at a letter width: [family], already as narrow
 * or wide as its own `wdth` axis can draw, and [scaleX], the squeeze left to
 * apply to its glyphs (1 when the axis reached the width; the whole width
 * for a font with no such axis).
 */
class WidthFont(val family: FontFamily, val scaleX: Float)

/**
 * The full Material 3 Typography: the app's scale ([TypeDefaults]) under the
 * listener's typography table ([settings], Settings › Fonts), in [fontFamily]
 * unless a style names another font. [scale] is the text-size setting and
 * scales every size, the table's included.
 *
 * [fontFor] hands back a style's font at its letter width (its font id, null
 * for the main font): a font with a width axis drawn that wide, and what is
 * left to squeeze. Without one, the main font is squeezed to the width.
 */
fun buildTypography(
    fontFamily: FontFamily,
    scale: Float,
    settings: TypographySettings = TypographySettings.DEFAULT,
    fontFor: (fontId: String?, widthPercent: Int) -> WidthFont? = { _, _ -> null },
): Typography {
    fun style(role: TypeRole): TextStyle {
        val spec = settings.resolved(role)
        val font = fontFor(settings[role].fontId, spec.widthPercent)
            ?: WidthFont(fontFamily, spec.widthPercent / 100f)
        return TextStyle(
            fontFamily = font.family,
            fontWeight = FontWeight(spec.weight),
            fontSize = (spec.sizeSp * scale).sp,
            lineHeight = (spec.lineHeightSp * scale).sp,
            letterSpacing = spec.letterSpacingSp.sp,
            textGeometricTransform = if (kotlin.math.abs(font.scaleX - 1f) > 0.001f) {
                TextGeometricTransform(scaleX = font.scaleX)
            } else {
                null
            },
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
