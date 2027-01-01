package tf.tryptify.background

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import coil3.SingletonImageLoader
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import tf.tryptify.graphics.ImageRequest
import tf.tryptify.jvm.get

// The blurred cover behind the player, blurred once a song. The phone blurs it
// in a layer, whose picture Android keeps until the cover changes. Compose on
// iPhone keeps none and blurred the whole screen again on every frame. What a
// blur this wide leaves has no detail in it, so it is made small and drawn
// large: 1/16 of the screen's side, where the blur is still 7 pixels wide.

/**
 * The covers of the phone's BlurredCoverLayer: [outgoing], opaque, and over it
 * [incoming] at [progress]. Each keeps its picture when the one becomes the
 * other.
 */
@Composable
internal fun SoftCovers(
    outgoing: String?,
    incoming: String?,
    progress: () -> Float,
    blurRadius: Dp,
    decodePx: Int?,
    modifier: Modifier,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.onSizeChanged { size = it }.clipToBounds()) {
        for (url in listOf(outgoing, incoming).distinct()) {
            if (url.isNullOrBlank()) continue
            key(url) { SoftCover(url, size, blurRadius, decodePx) { if (url == incoming) progress() else 1f } }
        }
    }
}

@Composable
private fun SoftCover(url: String, size: IntSize, blurRadius: Dp, decodePx: Int?, alpha: () -> Float) {
    val context = LocalContext.current
    val radius = with(LocalDensity.current) { blurRadius.toPx() }
    var picture by remember { mutableStateOf<Image?>(null) }
    // As the phone's request crossfades: in over what is there when it has loaded.
    val loaded = remember { Animatable(0f) }
    LaunchedEffect(size, radius) {
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        picture = soften(context, url, size, radius, decodePx) ?: return@LaunchedEffect
        loaded.animateTo(1f, tween(CROSSFADE_MS))
    }
    Canvas(Modifier.fillMaxSize()) {
        val image = picture ?: return@Canvas
        val opacity = (alpha() * loaded.value).coerceIn(0f, 1f)
        if (opacity <= 0f) return@Canvas
        val paint = Paint().apply {
            // Dithered, or sixteen screen pixels a step would show as bands.
            isDither = true
            this.alpha = (opacity * 255f).roundToInt()
        }
        drawIntoCanvas {
            it.nativeCanvas.drawImageRect(
                image,
                Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
                Rect.makeWH(this.size.width, this.size.height),
                SamplingMode.MITCHELL,
                paint,
                true,
            )
        }
    }
}

/** The cover cropped to fill [size] and blurred by [radius], at 1/[SMALLER] of it; null when it does not load. */
private suspend fun soften(context: Context, url: String, size: IntSize, radius: Float, decodePx: Int?): Image? {
    val request = ImageRequest.Builder(context).data(url).size(decodePx ?: FALLBACK_PX).build()
    val cover = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image ?: return null
    return withContext(Dispatchers.Default) {
        val source = Image.makeFromBitmap(cover.toBitmap(cover.width, cover.height))
        val width = ceil(size.width / SMALLER).toInt()
        val height = ceil(size.height / SMALLER).toInt()
        // ContentScale.Crop: the largest part of the cover with the screen's shape, from its middle.
        val fit = minOf(source.width / size.width.toFloat(), source.height / size.height.toFloat())
        val crop = Rect.makeXYWH(
            (source.width - size.width * fit) / 2f,
            (source.height - size.height * fit) / 2f,
            size.width * fit,
            size.height * fit,
        )
        val small = Surface.makeRasterN32Premul(width, height).run {
            canvas.drawImageRect(source, crop, Rect.makeWH(width.toFloat(), height.toFloat()), SamplingMode.LINEAR, null, true)
            makeImageSnapshot()
        }
        // Modifier.blur's radius, as the renderer reads it, at this size.
        val sigma = (0.57735f * radius + 0.5f) / SMALLER
        Surface.makeRasterN32Premul(width, height).run {
            canvas.drawImage(small, 0f, 0f, Paint().apply { imageFilter = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP) })
            makeImageSnapshot()
        }
    }
}

private const val SMALLER = 16f
private const val CROSSFADE_MS = 200
private const val FALLBACK_PX = 512
