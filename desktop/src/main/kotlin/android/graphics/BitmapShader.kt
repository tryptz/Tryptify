package android.graphics

import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode

/**
 * Android's `BitmapShader`: a bitmap as a shader. Sampled with linear
 * filtering, which is what the phone's code asks Android for
 * (`FILTER_MODE_LINEAR`, GlassBackdropArt.kt says why).
 */
class BitmapShader(bitmap: Bitmap, tileX: TileMode, tileY: TileMode) : Shader(
    Image.makeFromBitmap(bitmap.skia).makeShader(
        tileX.skia,
        tileY.skia,
        FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE),
        null,
    ),
)
