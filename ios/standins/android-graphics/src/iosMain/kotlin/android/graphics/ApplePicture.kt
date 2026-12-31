package android.graphics

import kotlin.math.max
import kotlin.math.min
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaque
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringGetCString
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFNumberIntType
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextSetInterpolationQuality
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetAlphaInfo
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.CoreGraphics.kCGInterpolationHigh
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.CGImageSourceGetType
import platform.ImageIO.CGImageSourceRef
import platform.ImageIO.kCGImagePropertyOrientation
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceShouldCacheImmediately
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize

/** An encoded picture as Apple's ImageIO reads it. [close] it. */
internal class ApplePicture private constructor(private val source: CGImageSourceRef) {
    class Header(val width: Int, val height: Int, val mimeType: String?)

    private var closed = false

    fun close() {
        if (!closed) {
            closed = true
            CFRelease(source)
        }
    }

    /** The size without decoding; [turned]: as it stands once its EXIF turning is applied. */
    fun header(turned: Boolean): Header? {
        val properties = CGImageSourceCopyPropertiesAtIndex(source, 0.convert(), null) ?: return null
        try {
            val width = number(properties, kCGImagePropertyPixelWidth) ?: return null
            val height = number(properties, kCGImagePropertyPixelHeight) ?: return null
            if (width <= 0 || height <= 0) return null
            // 5 to 8 are the four that lie on their side.
            val onItsSide = turned && (number(properties, kCGImagePropertyOrientation) ?: 1) >= 5
            return Header(if (onItsSide) height else width, if (onItsSide) width else height, mimeType())
        } finally {
            CFRelease(properties)
        }
    }

    private fun mimeType(): String? = when (val type = text(CGImageSourceGetType(source))) {
        null -> null
        "public.jpeg" -> "image/jpeg"
        "public.png" -> "image/png"
        "org.webmproject.webp", "public.webp" -> "image/webp"
        "com.compuserve.gif" -> "image/gif"
        "public.heic", "public.heics" -> "image/heic"
        "public.heif" -> "image/heif"
        "public.avif" -> "image/avif"
        "public.tiff" -> "image/tiff"
        "com.microsoft.bmp" -> "image/bmp"
        "com.microsoft.ico" -> "image/x-ico"
        else -> type
    }

    /** The picture at [width] x [height], read at about that size rather than whole. */
    fun decode(width: Int, height: Int, turned: Boolean, mutable: Boolean): Bitmap? {
        val image = thumbnail(max(width, height), turned) ?: return null
        try {
            val alpha = when (CGImageGetAlphaInfo(image)) {
                CGImageAlphaInfo.kCGImageAlphaNone,
                CGImageAlphaInfo.kCGImageAlphaNoneSkipFirst,
                CGImageAlphaInfo.kCGImageAlphaNoneSkipLast,
                -> false
                else -> true
            }
            val pixels = Bitmap.allocate(width, height, Bitmap.info(width, height, Bitmap.Config.ARGB_8888, alpha))
            val map = pixels.peekPixels() ?: return null
            val space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB)
            val context = CGBitmapContextCreate(
                interpretCPointer<COpaque>(map.addr), width.convert(), height.convert(), 8.convert(), map.rowBytes.convert(), space,
                CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big,
            )
            CGColorSpaceRelease(space)
            if (context != null) {
                CGContextSetInterpolationQuality(context, kCGInterpolationHigh)
                CGContextDrawImage(context, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), image)
                CGContextRelease(context)
            }
            map.close()
            if (context == null) {
                pixels.close()
                return null
            }
            return Bitmap(pixels, Bitmap.Config.ARGB_8888, mutable)
        } finally {
            CGImageRelease(image)
        }
    }

    private fun thumbnail(longest: Int, turned: Boolean): CGImageRef? = memScoped {
        val options = CFDictionaryCreateMutable(
            null, 0.convert(), kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr,
        ) ?: return null
        val size = alloc<IntVar>()
        size.value = longest
        val limit = CFNumberCreate(null, kCFNumberIntType, size.ptr)
        // Never the small preview some cameras put in the file.
        CFDictionarySetValue(options, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
        CFDictionarySetValue(options, kCGImageSourceThumbnailMaxPixelSize, limit)
        CFDictionarySetValue(options, kCGImageSourceCreateThumbnailWithTransform, if (turned) kCFBooleanTrue else kCFBooleanFalse)
        CFDictionarySetValue(options, kCGImageSourceShouldCacheImmediately, kCFBooleanTrue)
        val image = CGImageSourceCreateThumbnailAtIndex(source, 0.convert(), options)
        if (limit != null) CFRelease(limit)
        CFRelease(options)
        image
    }

    companion object {
        /** Null when ImageIO sees no picture in the bytes. They are copied. */
        fun open(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): ApplePicture? {
            if (length == 0) return null
            val data = bytes.usePinned { CFDataCreate(null, it.addressOf(offset).reinterpret(), length.convert()) } ?: return null
            val source = CGImageSourceCreateWithData(data, null)
            CFRelease(data)
            return source?.let { ApplePicture(it) }
        }

        private fun number(properties: CFDictionaryRef, key: CFStringRef?): Int? = memScoped {
            val value: CFNumberRef = CFDictionaryGetValue(properties, key)?.reinterpret() ?: return null
            val out = alloc<IntVar>()
            if (CFNumberGetValue(value, kCFNumberIntType, out.ptr)) out.value else null
        }

        private fun text(string: CFStringRef?): String? = memScoped {
            string ?: return null
            val buffer = allocArray<ByteVar>(256)
            if (CFStringGetCString(string, buffer, 256.convert(), kCFStringEncodingUTF8)) buffer.toKString() else null
        }
    }
}
