package tf.monochrome.android.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The phone's half of the glass's backdrop art: decoding the cover (Coil)
// and blurring it. What the shader is told about it, and where a pane sits
// over it, is GlassBackdropArt.kt, which the Windows build compiles too.

/**
 * The current cover as a shader input, or null when there is nothing to lens.
 *
 * Holds the previous cover while the next one decodes, for the same reason
 * `rememberAlbumColors` does: [BlurredCoverLayer] dissolves between covers over
 * seconds, so dropping to null the instant the track changes would take the
 * refraction out from under a backdrop that is still on screen.
 */
@Composable
internal fun rememberBackdropArt(coverUrl: String?, enabled: Boolean): BackdropArt? {
    val context = LocalContext.current
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(coverUrl, enabled) {
        if (!enabled || coverUrl.isNullOrBlank()) {
            // A track with no artwork has no artwork behind the glass either;
            // this is the one case where clearing is right rather than a flash.
            bitmap = null
            return@LaunchedEffect
        }
        loadArt(context, coverUrl, ART_SIZE)?.let { bitmap = it }
    }

    val bmp = bitmap ?: return null
    return remember(bmp) {
        BackdropArt(
            shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                // Bilinear, said out loud. FILTER_MODE_DEFAULT resolves the
                // sampling from the Paint's isFilterBitmap flag — and a shader
                // bound through RuntimeShader.setInputShader has no Paint, so
                // the default lands on NEAREST. That point-sampled the
                // thumbnail across the whole surface, and the glass now has
                // surfaces the size of the window — the mini player fits the
                // cover along the full width of the bar, the Audio tools sheet
                // is a full-width panel. At that magnification every texel
                // became its own flat block of colour instead of glass.
                //
                // The class doc above already reasons from "sampled with the
                // hardware's bilinear filter" — the tiny thumbnail is only a
                // stand-in for a 64dp gaussian *because* it is smoothly
                // interpolated. This is the line that makes that true.
                // TIRAMISU, not S: setFilterMode is API 33 despite the filter
                // constants themselves landing in 31. Nothing is lost by the
                // higher gate — the liquid-glass shader that samples this is
                // API 33+ anyway, so on anything older the art never reaches a
                // RuntimeShader in the first place.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
                }
            },
            width = bmp.width,
            height = bmp.height,
        )
    }
}

private suspend fun loadArt(context: Context, url: String, size: Int): Bitmap? = try {
    val request = ImageRequest.Builder(context)
        .data(url)
        // A hardware bitmap cannot be wrapped in a BitmapShader on every
        // driver, nor uploaded with GLUtils.texImage2D, and at this size the
        // software copy costs nothing.
        .allowHardware(false)
        .size(size, size)
        .build()
    (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
} catch (_: Exception) {
    // Same posture as the palette extractor: a cover that will not decode
    // leaves the glass on its reconstructed field, which is what it used
    // before this existed.
    null
}

/**
 * Side of the backdrop thumbnail, in pixels.
 *
 * Small on purpose — see the class doc: lensing a sharp cover would refract
 * detail that is nowhere on the screen. But 64 was sized for one pane of the
 * player, and the glass has since grown surfaces that span the whole window:
 * the mini player fits the cover along the full width of the bar, and the
 * Audio tools sheet is a full-width panel. Stretched that far, 64 px puts a
 * texel every ~17 device pixels, and each one reads as its own block of
 * colour however smoothly it is interpolated.
 *
 * 128 is the size the ambient overlay already upscales over the entire screen
 * without looking blocky, and it is still only ~64KB, decoded once per track.
 */
private const val ART_SIZE = 128

/**
 * The cover as a plain bitmap, for the ambient visualizer's GL texture.
 *
 * Same decode as [rememberBackdropArt], but the overlay needs the bitmap
 * itself — `glTexImage2D` takes a `Bitmap`, not a `BitmapShader`. It once
 * asked for twice [ART_SIZE] because it upscales over the whole screen rather
 * than over one pane; the glass has since grown window-sized surfaces of its
 * own and the two sizes have met. Still tiny: 128px, ~64KB.
 *
 * The thumbnail is **pre-blurred here**, on a background dispatcher, rather
 * than in the GL shader: the overlay only bilinearly upscales the texture,
 * and a gaussian done on the CPU reads exactly like the 64dp `Modifier.blur`
 * [PlayerBlurredArtBackground] applies, while a blur attempted in the
 * fragment shader (sparse taps over the upscaled thumbnail) reads as blocky
 * tiles. Holds the last cover while the next decodes, like
 * [rememberBackdropArt]: dropping to null on a track change would take the
 * background out from under a dissolve that is still running.
 */
@Composable
internal fun rememberCoverBitmap(
    coverUrl: String?,
    enabled: Boolean,
    size: Int = AMBIENT_ART_SIZE,
): Bitmap? {
    val context = LocalContext.current
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(coverUrl, enabled, size) {
        if (!enabled || coverUrl.isNullOrBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        val decoded = loadArt(context, coverUrl, size) ?: return@LaunchedEffect
        // Off the main thread: three separable box passes over the thumbnail
        // are cheap but not free, and this runs per track change.
        bitmap = withContext(Dispatchers.Default) { decoded.stackBlur(AMBIENT_BLUR_RADIUS) }
    }
    return bitmap
}

/**
 * Blur radius, in thumbnail pixels.
 *
 * Sized so the blurred thumbnail stretched across the screen matches the
 * coverage of the 64dp gaussian [PlayerBlurredArtBackground] applies to the
 * full-resolution cover: 64dp is roughly a sixth of a phone's width, and a
 * sixth of the 128px thumbnail is ~21px. Three box passes of radius r give a
 * gaussian of σ ≈ r/2, so r = 21 lands in the right place. Tuned against the
 * non-ambient background; both should read as the same wash of album colour
 * with nothing recognisable left in it.
 */
private const val AMBIENT_BLUR_RADIUS = 21

/**
 * A gaussian approximation: three box-blur passes, horizontal + vertical
 * each, with a sliding-window sum — O(width · height) per pass regardless of
 * radius. Runs once per track change over a 128px thumbnail, so it costs
 * well under a frame.
 *
 * Pixels are handled in premultiplied form (as [getPixels] returns them),
 * which is exactly what a GPU blur does, so a transparent-edged cover blurs
 * the same way it would on the Compose side.
 */
internal fun Bitmap.stackBlur(radius: Int): Bitmap {
    if (radius <= 0 || isRecycled) return this
    val w = width
    val h = height
    if (w <= 0 || h <= 0) return this
    val a = IntArray(w * h)
    val b = IntArray(w * h)
    getPixels(a, 0, w, 0, 0, w, h)
    repeat(3) {
        blurAxis(a, b, w, h, radius, horizontal = true)
        blurAxis(b, a, w, h, radius, horizontal = false)
    }
    val out = Bitmap.createBitmap(w, h, config ?: Bitmap.Config.ARGB_8888)
    out.setPixels(a, 0, w, 0, 0, w, h)
    return out
}

/** One box-blur sweep along [horizontal] (x) or vertical (y), clamped edges. */
private fun blurAxis(
    src: IntArray,
    dst: IntArray,
    w: Int,
    h: Int,
    radius: Int,
    horizontal: Boolean,
) {
    val window = radius * 2 + 1
    val outer = if (horizontal) h else w
    val inner = if (horizontal) w else h
    val stride = if (horizontal) 1 else w
    for (o in 0 until outer) {
        val base = if (horizontal) o * w else o
        // Int accumulators: the window is at most 2·radius+1 samples of
        // 0..255, so a Long would be wasted — and the composed ARGB int
        // that lands back in the IntArray must be Int anyway.
        var sa = 0; var sr = 0; var sg = 0; var sb = 0
        for (i in -radius..radius) {
            val px = src[base + i.coerceIn(0, inner - 1) * stride]
            sa += (px ushr 24) and 0xFF
            sr += (px ushr 16) and 0xFF
            sg += (px ushr 8) and 0xFF
            sb += px and 0xFF
        }
        for (i in 0 until inner) {
            dst[base + i * stride] =
                ((sa / window) shl 24) or ((sr / window) shl 16) or
                    ((sg / window) shl 8) or (sb / window)
            val outPx = src[base + (i - radius).coerceIn(0, inner - 1) * stride]
            val inPx = src[base + (i + radius + 1).coerceIn(0, inner - 1) * stride]
            sa += ((inPx ushr 24) and 0xFF) - ((outPx ushr 24) and 0xFF)
            sr += ((inPx ushr 16) and 0xFF) - ((outPx ushr 16) and 0xFF)
            sg += ((inPx ushr 8) and 0xFF) - ((outPx ushr 8) and 0xFF)
            sb += (inPx and 0xFF) - (outPx and 0xFF)
        }
    }
}

/**
 * The ambient overlay's thumbnail, upscaled over the whole screen rather than
 * over one pane. The same size as [ART_SIZE] now that the glass has
 * full-width surfaces of its own; kept as its own constant because the two
 * answer different questions and need not move together.
 */
internal const val AMBIENT_ART_SIZE = 128
