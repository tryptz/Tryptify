package android.graphics

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat

/**
 * Android's `BitmapFactory`. A whole picture is decoded by Skia, which is what
 * Android uses, to the same pixels. A smaller one (inSampleSize) is Apple's
 * ImageIO's, which reads a big cover straight at the size asked for; so is a
 * kind of file Skia was not built with (HEIC).
 *
 * A file's turning (EXIF) is not applied, as on Android.
 */
object BitmapFactory {
    class Options {
        /** Only the size and the kind: nothing is decoded and the answer is null. */
        var inJustDecodeBounds = false

        /** One pixel for each square of this many. */
        var inSampleSize = 0
        var inPreferredConfig: Bitmap.Config? = Bitmap.Config.ARGB_8888
        var inMutable = false

        /** Densities belong to Android's resources; a picture here is the size it is. */
        var inScaled = true
        var inDensity = 0
        var inTargetDensity = 0

        /** Not reused: each picture has pixels of its own. */
        var inBitmap: Bitmap? = null

        /** -1 when the bytes are no picture. */
        var outWidth = 0
        var outHeight = 0
        var outMimeType: String? = null
        var outConfig: Bitmap.Config? = null
    }

    fun decodeByteArray(data: ByteArray, offset: Int, length: Int): Bitmap? = decodeByteArray(data, offset, length, null)

    fun decodeByteArray(data: ByteArray, offset: Int, length: Int, opts: Options?): Bitmap? {
        if (offset or length < 0 || data.size < offset + length) throw IndexOutOfBoundsException()
        return decode(data, offset, length, opts)
    }

    fun decodeStream(input: InputStream?): Bitmap? = decodeStream(input, null, null)

    /** Null, as on Android, when the stream breaks off or holds no picture. The stream is not closed. */
    fun decodeStream(input: InputStream?, outPadding: Rect?, opts: Options?): Bitmap? {
        val bytes = try {
            input?.allBytes()
        } catch (e: IOException) {
            null
        }
        if (bytes == null) {
            failed(opts)
            return null
        }
        return decode(bytes, 0, bytes.size, opts)
    }

    fun decodeFile(pathName: String?): Bitmap? = decodeFile(pathName, null)

    fun decodeFile(pathName: String?, opts: Options?): Bitmap? {
        val bytes = try {
            pathName?.let { path -> FileInputStream(File(path)).use { it.allBytes() } }
        } catch (e: IOException) {
            null
        }
        if (bytes == null) {
            failed(opts)
            return null
        }
        return decode(bytes, 0, bytes.size, opts)
    }

    private fun failed(opts: Options?) {
        opts?.outWidth = -1
        opts?.outHeight = -1
        opts?.outMimeType = null
    }

    private fun decode(bytes: ByteArray, offset: Int, length: Int, opts: Options?): Bitmap? {
        failed(opts)
        if (length == 0) return null
        val sample = max(1, opts?.inSampleSize ?: 1)
        val data = Data.makeFromBytes(bytes, offset, length)
        val codec = try {
            Codec.makeFromData(data)
        } catch (e: IllegalArgumentException) {
            null
        } finally {
            data.close()
        }
        val bitmap = try {
            if (codec != null) {
                said(opts, codec.imageInfo.width, codec.imageInfo.height, mimeType(codec.encodedImageFormat), sample)
                when {
                    opts?.inJustDecodeBounds == true -> return null
                    sample == 1 -> whole(codec)
                    else -> apple(bytes, offset, length, sample) ?: whole(codec)?.let { smaller(it, sample) }
                }
            } else {
                val picture = ApplePicture.open(bytes, offset, length) ?: return null
                val head = picture.header(turned = false).also { picture.close() } ?: return null
                said(opts, head.width, head.height, head.mimeType, sample)
                if (opts?.inJustDecodeBounds == true) return null
                apple(bytes, offset, length, sample)
            }
        } finally {
            codec?.close()
        } ?: return null
        opts?.outWidth = bitmap.width
        opts?.outHeight = bitmap.height
        val wanted = opts?.inPreferredConfig
        val mutable = opts?.inMutable == true
        return when {
            wanted == Bitmap.Config.RGB_565 && !bitmap.hasAlpha() -> bitmap.copy(wanted, mutable)
            mutable -> bitmap.copy(Bitmap.Config.ARGB_8888, true)
            else -> bitmap
        }
    }

    private fun said(opts: Options?, width: Int, height: Int, mimeType: String?, sample: Int) {
        opts ?: return
        opts.outWidth = max(1, width / sample)
        opts.outHeight = max(1, height / sample)
        opts.outMimeType = mimeType
        opts.outConfig = Bitmap.Config.ARGB_8888
    }

    private fun whole(codec: Codec): Bitmap? {
        val opaque = codec.imageInfo.colorAlphaType == ColorAlphaType.OPAQUE
        val width = codec.imageInfo.width
        val height = codec.imageInfo.height
        val pixels = Bitmap.allocate(width, height, Bitmap.info(width, height, Bitmap.Config.ARGB_8888, !opaque))
        try {
            codec.readPixels(pixels)
        } catch (e: IllegalArgumentException) {
            // A file cut short shows what there is of it, as on Android.
            val partial = e.message?.let { it.startsWith("Incomplete input") || it.startsWith("Error in input") } == true
            if (!partial) {
                pixels.close()
                return null
            }
        } catch (e: RuntimeException) {
            pixels.close()
            return null
        }
        return Bitmap(pixels, Bitmap.Config.ARGB_8888, false)
    }

    private fun apple(bytes: ByteArray, offset: Int, length: Int, sample: Int): Bitmap? {
        val picture = ApplePicture.open(bytes, offset, length) ?: return null
        try {
            val head = picture.header(turned = false) ?: return null
            return picture.decode(max(1, head.width / sample), max(1, head.height / sample), turned = false, mutable = false)
        } finally {
            picture.close()
        }
    }

    private fun smaller(bitmap: Bitmap, sample: Int): Bitmap =
        Bitmap.createScaledBitmap(bitmap, max(1, bitmap.width / sample), max(1, bitmap.height / sample), true)

    private fun mimeType(format: EncodedImageFormat): String? = when (format) {
        EncodedImageFormat.BMP -> "image/bmp"
        EncodedImageFormat.GIF -> "image/gif"
        EncodedImageFormat.ICO -> "image/x-ico"
        EncodedImageFormat.JPEG -> "image/jpeg"
        EncodedImageFormat.PNG -> "image/png"
        EncodedImageFormat.WBMP -> "image/vnd.wap.wbmp"
        EncodedImageFormat.WEBP -> "image/webp"
        EncodedImageFormat.DNG -> "image/x-adobe-dng"
        EncodedImageFormat.HEIF -> "image/heif"
        else -> null
    }
}

/** The rest of the stream. */
internal fun InputStream.allBytes(): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = read(buffer, 0, buffer.size)
        if (n < 0) return out.toByteArray()
        out.write(buffer, 0, n)
    }
}
