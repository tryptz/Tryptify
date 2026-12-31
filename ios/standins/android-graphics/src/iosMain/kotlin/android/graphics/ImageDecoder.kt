package android.graphics

import android.content.ContentResolver
import android.net.Uri
import android.util.Size
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import tf.tryptify.jvm.readBytes
import kotlin.math.max

/**
 * Android's `ImageDecoder`, on Apple's ImageIO: every kind of picture the phone
 * knows (HEIC among them), turned the way its camera was held, and made at the
 * size asked for without the whole one in memory.
 */
class ImageDecoder private constructor(private val info: ImageInfo) {
    abstract class Source internal constructor() {
        internal abstract fun bytes(): ByteArray
    }

    class ImageInfo internal constructor(val size: Size, val mimeType: String) {
        val isAnimated: Boolean get() = false
    }

    fun interface OnHeaderDecodedListener {
        fun onHeaderDecoded(decoder: ImageDecoder, info: ImageInfo, source: Source)
    }

    class DecodeException internal constructor(message: String) : IOException(message)

    private var targetWidth = info.size.width
    private var targetHeight = info.size.height

    /** There is one kind of bitmap here: whatever is asked, the pixels can be read. */
    var allocator: Int = ALLOCATOR_DEFAULT
    var isMutableRequired: Boolean = false

    fun setTargetSize(width: Int, height: Int) {
        require(width > 0 && height > 0) { "Dimensions must be positive! provided ($width, $height)" }
        targetWidth = width
        targetHeight = height
    }

    fun setTargetSampleSize(sampleSize: Int) {
        require(sampleSize >= 1) { "sampleSize must be positive! provided $sampleSize" }
        setTargetSize(max(1, info.size.width / sampleSize), max(1, info.size.height / sampleSize))
    }

    companion object {
        const val ALLOCATOR_DEFAULT = 0
        const val ALLOCATOR_SOFTWARE = 1
        const val ALLOCATOR_SHARED_MEMORY = 2
        const val ALLOCATOR_HARDWARE = 3

        fun createSource(cr: ContentResolver, uri: Uri): Source = object : Source() {
            override fun bytes(): ByteArray =
                cr.openInputStream(uri)?.use { it.allBytes() } ?: throw IOException("cannot open $uri")
        }

        fun createSource(file: File): Source = object : Source() {
            override fun bytes(): ByteArray = file.readBytes()
        }

        fun createSource(data: ByteArray): Source = object : Source() {
            override fun bytes(): ByteArray = data
        }

        /** What lies between the buffer's position and its limit now. */
        fun createSource(buffer: ByteBuffer): Source {
            val bytes = ByteArray(buffer.remaining())
            buffer.duplicate().get(bytes)
            return createSource(bytes)
        }

        fun decodeBitmap(src: Source): Bitmap = decode(src, null)
        fun decodeBitmap(src: Source, listener: OnHeaderDecodedListener): Bitmap = decode(src, listener)

        /** Throws an [IOException] when the source cannot be read or is no picture. */
        private fun decode(src: Source, listener: OnHeaderDecodedListener?): Bitmap {
            val picture = ApplePicture.open(src.bytes()) ?: throw DecodeException("Input was not a picture")
            try {
                val head = picture.header(turned = true) ?: throw DecodeException("Input was incomplete")
                val info = ImageInfo(Size(head.width, head.height), head.mimeType ?: "")
                val decoder = ImageDecoder(info)
                listener?.onHeaderDecoded(decoder, info, src)
                return picture.decode(decoder.targetWidth, decoder.targetHeight, turned = true, mutable = decoder.isMutableRequired)
                    ?: throw DecodeException("Input contained an error")
            } finally {
                picture.close()
            }
        }
    }
}
