package tf.tryptify.graphics

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.skiaCanvas
import coil3.PlatformContext
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.convert
import kotlinx.cinterop.interpretCPointer
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.SamplingMode
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.UIKit.UIImage

// What the phone's files must be given in place of a name that means something
// else on an iPhone: port.py rewrites these imports.

/** Compose's canvas as Android's. Compose's own property of this name is Skia's canvas here. */
val androidx.compose.ui.graphics.Canvas.nativeCanvas: android.graphics.Canvas
    get() = android.graphics.Canvas(skiaCanvas)

/**
 * [layer], recorded small, drawn [across] and [down] times its size. On Android
 * a layer is a picture of its own size, stretched; here `scale { drawLayer }`
 * draws what is in it anew at the page's size, so a shader made cheap by a
 * small layer ran on every pixel. As a filter, the small picture is stretched.
 */
fun DrawScope.drawLayerStretched(layer: GraphicsLayer, across: Float, down: Float) {
    if (across == 1f && down == 1f) return drawLayer(layer)
    val stretch = ImageFilter.makeMatrixTransform(Matrix33.makeScale(across, down), SamplingMode.LINEAR, null)
    val paint = Paint().apply { imageFilter = stretch }
    drawIntoCanvas { canvas ->
        canvas.skiaCanvas.saveLayer(null, paint)
        drawLayer(layer)
        canvas.skiaCanvas.restore()
    }
    paint.close()
    stretch.close()
}

/** `ImageRequest.Builder(context)` with Android's context, which Coil does not know here. */
object ImageRequest {
    @Suppress("FunctionName", "UNUSED_PARAMETER")
    fun Builder(context: Context): coil3.request.ImageRequest.Builder =
        coil3.request.ImageRequest.Builder(PlatformContext.INSTANCE)
}

/**
 * The pixels where they lie: rows of R, G, B, A bytes, premultiplied (one byte
 * for ALPHA_8), and the bytes from one row to the next. Good only inside [block].
 */
fun <R> Bitmap.readPixels(block: (COpaquePointer, Int) -> R): R =
    inAndroidOrder().withPixmap { block(checkNotNull(interpretCPointer(it.addr)), it.rowBytes) }

/** The picture for Apple's side (the lock screen, a share sheet), its pixels copied. */
fun Bitmap.toUIImage(): UIImage? {
    if (config != Bitmap.Config.ARGB_8888) return copy(Bitmap.Config.ARGB_8888, false)?.toUIImage()
    val order = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big
    return readPixels { pixels, rowBytes ->
        val space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB)
        val context = CGBitmapContextCreate(pixels, width.convert(), height.convert(), 8.convert(), rowBytes.convert(), space, order)
        CGColorSpaceRelease(space)
        val image = context?.let { CGBitmapContextCreateImage(it) }
        if (context != null) CGContextRelease(context)
        image?.let { made -> UIImage.imageWithCGImage(made).also { CGImageRelease(made) } }
    }
}
