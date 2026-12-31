package androidx.compose.ui.graphics

import org.jetbrains.skia.ColorType

// What Compose has on Android only, in its own package, so the phone's imports
// find it here.

/**
 * The bitmap as Compose draws it. It shows the pixels as they are now: one
 * written to afterwards has to be asked again, unless a canvas is drawing on it.
 */
fun android.graphics.Bitmap.asImageBitmap(): ImageBitmap = forCompose().asComposeImageBitmap()

/** Compose's picture as Android's bitmap, the same pixels. */
fun ImageBitmap.asAndroidBitmap(): android.graphics.Bitmap = android.graphics.Bitmap.of(asSkiaBitmap())

/** Android's effect on a Compose layer. */
fun android.graphics.RenderEffect.asComposeRenderEffect(): RenderEffect = filter.asComposeRenderEffect()

fun android.graphics.ColorFilter.asComposeColorFilter(): ColorFilter =
    requireNotNull(skia) { "this filter changes nothing" }.asComposeColorFilter()

fun Path.asAndroidPath(): android.graphics.Path = android.graphics.Path(asSkiaPath())

fun android.graphics.Rect.toComposeRect(): androidx.compose.ui.geometry.Rect =
    androidx.compose.ui.geometry.Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

fun android.graphics.RectF.toComposeRect(): androidx.compose.ui.geometry.Rect =
    androidx.compose.ui.geometry.Rect(left, top, right, bottom)

fun androidx.compose.ui.geometry.Rect.toAndroidRectF(): android.graphics.RectF =
    android.graphics.RectF(left, top, right, bottom)

/** Android's shader as Compose's, for a ShaderBrush: as it is now. */
fun android.graphics.Shader.asComposeShader(): Shader = skia(filtered = true).asComposeShader()
