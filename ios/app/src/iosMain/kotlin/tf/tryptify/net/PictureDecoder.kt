package tf.tryptify.net

import android.graphics.ImageDecoder
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.decode.SkiaImageDecoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.maxBitmapSize
import coil3.size.Precision
import java.io.IOException
import kotlinx.cinterop.autoreleasepool
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.Buffer
import okio.FileSystem
import okio.SYSTEM
import okio.use

/**
 * Coil's pictures, read at the size they are shown at. Coil's own decoder here
 * reads each one whole (a cover of 3000 x 3000 is 36 MB), as many at once as a
 * page asks for, and shrinks it by leaving pixels out, so covers in a grid had
 * jagged edges. This is what Coil does on Android: the size asked for, smoothed,
 * turned as its camera was held, four at a time.
 */
class PictureDecoder private constructor(private val source: ImageSource, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult = atOnce.withPermit {
        val bytes = source.source().use { it.readByteArray() }
        try {
            autoreleasepool { read(bytes) }
        } catch (e: IOException) {
            // Not one Apple reads: Skia may, and says why if it cannot either.
            SkiaImageDecoder(ImageSource(Buffer().write(bytes), FileSystem.SYSTEM), options).decode()
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun read(bytes: ByteArray): DecodeResult {
        var sampled = false
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(bytes)) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            val wanted = DecodeUtils.computeDstSize(width, height, options.size, options.scale, options.maxBitmapSize)
            var times = DecodeUtils.computeSizeMultiplier(
                width, height, wanted.first, wanted.second, options.scale, options.maxBitmapSize,
            )
            if (options.precision == Precision.INEXACT) times = times.coerceAtMost(1.0)
            sampled = times < 1.0
            if (times != 1.0) {
                decoder.setTargetSize((times * width).toInt().coerceAtLeast(1), (times * height).toInt().coerceAtLeast(1))
            }
        }
        return DecodeResult(image = bitmap.asImageBitmap().asSkiaBitmap().asImage(), isSampled = sampled)
    }

    class Factory : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder =
            PictureDecoder(result.source, options)
    }

    private companion object {
        val atOnce = Semaphore(4)
    }
}
