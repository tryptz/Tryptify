package android.graphics

import java.io.OutputStream
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.IntBuffer
import kotlin.concurrent.AtomicLong
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.plus
import kotlinx.cinterop.rawValue
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Pixmap
import org.jetbrains.skia.impl.use
import platform.Foundation.NSRecursiveLock
import platform.posix.memcpy
import org.jetbrains.skia.Bitmap as SkBitmap
import org.jetbrains.skia.ColorSpace as SkColorSpace

/**
 * Android's `Bitmap`: a block of premultiplied pixels, here Skia's as there.
 * ARGB_8888 lies in memory as R, G, B, A bytes, which is what
 * [copyPixelsFromBuffer] and the C++ side count on; Skia's own default on an
 * iPhone is B, G, R, A.
 *
 * Skia copies a bitmap's pixels at every draw unless they are marked as never
 * changing again. So a bitmap handed to Compose, or drawn from, is marked, and
 * takes a copy of itself first if it is written to after that ([beforeWrite]).
 */
class Bitmap internal constructor(pixels: SkBitmap, config: Config?, mutable: Boolean, borrowed: Boolean = false) {
    enum class Config(internal val colorType: ColorType, internal val bytes: Int) {
        ALPHA_8(ColorType.ALPHA_8, 1),
        RGB_565(ColorType.RGB_565, 2),
        ARGB_4444(ColorType.RGBA_8888, 4),
        ARGB_8888(ColorType.RGBA_8888, 4),
        RGBA_F16(ColorType.RGBA_F16, 8),

        /** There is no bitmap in the GPU's memory here: one asked for is an ordinary one. */
        HARDWARE(ColorType.RGBA_8888, 4),
        RGBA_1010102(ColorType.RGBA_1010102, 4),
    }

    enum class CompressFormat { JPEG, PNG, WEBP, WEBP_LOSSY }

    private val lock = NSRecursiveLock()
    private var skia: SkBitmap = pixels

    /** The pixels are also someone else's (Compose's picture, a Skia image), so they stay as they are. */
    private var shared = borrowed || pixels.isImmutable

    /** Compose holds the very object, so it is not closed here. */
    private var lent = borrowed

    /** Written to again after it was drawn (a texture made new each frame): copied for a draw from then on. */
    private var rewritten = false

    /** A canvas writes into these very pixels: they are copied for others, never shared. */
    private var hasCanvas = false
    private var picture: Image? = null

    /** Goes up each time the pixels change: a shader made from an older count is stale. */
    @Volatile
    internal var generation = 0
        private set

    val width: Int = pixels.width
    val height: Int = pixels.height
    val config: Config? = config
    val isMutable: Boolean = mutable
    val density: Int = 0

    @Volatile
    var isRecycled: Boolean = false
        private set

    val rowBytes: Int get() = if (isRecycled) 0 else locked { skia.rowBytes }
    val byteCount: Int get() = rowBytes * height
    val allocationByteCount: Int get() = byteCount
    val colorSpace: ColorSpace? get() = if (config == Config.ALPHA_8) null else ColorSpace.get(ColorSpace.Named.SRGB)

    val isPremultiplied: Boolean get() = config != Config.RGB_565 && hasAlpha()

    fun hasAlpha(): Boolean = !isRecycled && locked { !skia.imageInfo.isOpaque }

    fun setHasAlpha(hasAlpha: Boolean) {
        checkAlive("setHasAlpha")
        if (config == Config.RGB_565) return
        locked {
            skia.setAlphaType(if (hasAlpha) ColorAlphaType.PREMUL else ColorAlphaType.OPAQUE)
            // Said of a picture made by Compose, this is the last thing done to
            // it: marked as finished, it is not copied at every draw.
            if (lent) skia.setImmutable()
            forgetPicture()
        }
    }

    private inline fun <R> locked(block: () -> R): R {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun checkAlive(what: String) {
        check(!isRecycled) { "Can't call $what() on a recycled bitmap" }
    }

    /** Runs [block] with the pixels as they are in memory; the pointer is good only inside it. */
    internal inline fun <R> withPixmap(block: (Pixmap) -> R): R {
        lockPixels()
        try {
            val pixmap = checkNotNull(currentPixmap()) { "the bitmap has no pixels" }
            try {
                return block(pixmap)
            } finally {
                pixmap.close()
            }
        } finally {
            unlockPixels()
        }
    }

    internal fun lockPixels() = lock.lock()
    internal fun unlockPixels() = lock.unlock()
    internal fun currentPixmap(): Pixmap? = if (isRecycled) null else skia.peekPixels()

    /** Call with the lock held, before the pixels are changed. */
    private fun beforeWrite() {
        if (shared) {
            val fresh = allocate(width, height, info(width, height, config ?: Config.ARGB_8888, !skia.imageInfo.isOpaque))
            val from = skia.peekPixels()
            val to = fresh.peekPixels()
            if (from != null && to != null) from.readPixels(to)
            from?.close()
            to?.close()
            if (!lent) skia.close()
            skia = fresh
            shared = false
            lent = false
            rewritten = true
        }
        changed()
    }

    private fun forgetPicture() {
        picture?.close()
        picture = null
        generation++
    }

    /** The pixels were written to. */
    internal fun changed() = locked {
        forgetPicture()
        if (!isRecycled) skia.notifyPixelsChanged()
    }

    /** Skia's own bitmap for a canvas to draw into. */
    internal fun forCanvas(): SkBitmap = locked {
        beforeWrite()
        hasCanvas = true
        skia
    }

    /** The pixels as they are now, for a draw or a shader. Kept until they change; not the caller's to close. */
    internal fun <R> withImage(block: (Image) -> R): R = locked {
        check(!isRecycled) { "Canvas: trying to use a recycled bitmap $this" }
        val image = picture ?: run {
            if (!hasCanvas && !rewritten) freeze()
            Image.makeFromBitmap(skia).also { picture = it }
        }
        block(image)
    }

    private fun freeze() {
        if (!shared) {
            skia.setImmutable()
            shared = true
        }
    }

    /**
     * Skia's bitmap for Compose to keep. One that is still being written (a
     * canvas's, a texture's) is lent as it is, live as on Android, and Compose
     * copies it at each draw. Any other is marked as finished and never copied.
     */
    internal fun forCompose(): SkBitmap = locked {
        checkAlive("asImageBitmap")
        if (!hasCanvas && !rewritten) freeze()
        lent = true
        skia
    }

    fun recycle() = locked {
        if (isRecycled) return@locked
        isRecycled = true
        picture?.close()
        picture = null
        // What Skia still draws of them keeps the pixels; only Compose holds this object itself.
        if (!lent && !hasCanvas) skia.close()
    }

    fun prepareToDraw() = Unit

    private fun checkArea(x: Int, y: Int, width: Int, height: Int, offset: Int, stride: Int, size: Int) {
        require(x >= 0) { "x must be >= 0" }
        require(y >= 0) { "y must be >= 0" }
        require(width >= 0) { "width must be >= 0" }
        require(height >= 0) { "height must be >= 0" }
        require(x + width <= this.width) { "x + width must be <= bitmap.width()" }
        require(y + height <= this.height) { "y + height must be <= bitmap.height()" }
        require(abs(stride) >= width) { "abs(stride) must be >= width" }
        val last = offset + (height - 1) * stride
        if (offset < 0 || offset + width > size || last < 0 || last + width > size) throw IndexOutOfBoundsException()
    }

    /** Unpremultiplied ARGB ints, [stride] ints from one row to the next. */
    fun getPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        checkAlive("getPixels")
        if (width == 0 || height == 0) return
        checkArea(x, y, width, height, offset, stride, pixels.size)
        withPixmap { from ->
            pixels.usePinned { pin ->
                if (stride > 0) {
                    from.readPixels(intInfo(width, height), pin.addressOf(offset).rawValue, stride * 4, x, y)
                } else {
                    for (row in 0 until height) {
                        from.readPixels(intInfo(width, 1), pin.addressOf(offset + row * stride).rawValue, width * 4, x, y + row)
                    }
                }
            }
        }
    }

    fun setPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        checkAlive("setPixels")
        check(isMutable) { "setPixels() can only be called on a mutable bitmap" }
        if (width == 0 || height == 0) return
        checkArea(x, y, width, height, offset, stride, pixels.size)
        locked {
            beforeWrite()
            fill(pixels, offset, stride, x, y, width, height)
        }
    }

    internal fun fill(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) = withPixmap { to ->
        // The memory is premultiplied whether or not the bitmap says it has alpha.
        val info = ImageInfo(width, height, to.info.colorType, if (to.info.isOpaque) ColorAlphaType.OPAQUE else ColorAlphaType.PREMUL, SRGB)
        pixels.usePinned { pin ->
            val rows = if (stride > 0) 1 else height
            for (row in 0 until rows) {
                val from = Pixmap.make(
                    intInfo(width, if (stride > 0) height else 1),
                    pin.addressOf(offset + row * stride).rawValue,
                    if (stride > 0) stride * 4 else width * 4,
                )
                from.use {
                    it.readPixels(
                        if (stride > 0) info else info.withWidthHeight(width, 1),
                        to.getAddr(x, y + row),
                        to.rowBytes,
                    )
                }
            }
        }
    }

    fun getPixel(x: Int, y: Int): Int {
        checkAlive("getPixel")
        checkPoint(x, y)
        val one = IntArray(1)
        getPixels(one, 0, 1, x, y, 1, 1)
        return one[0]
    }

    fun setPixel(x: Int, y: Int, color: Int) {
        checkAlive("setPixel")
        check(isMutable) { "setPixel() can only be called on a mutable bitmap" }
        checkPoint(x, y)
        setPixels(intArrayOf(color), 0, 1, x, y, 1, 1)
    }

    private fun checkPoint(x: Int, y: Int) {
        require(x >= 0) { "x must be >= 0" }
        require(y >= 0) { "y must be >= 0" }
        require(x < width) { "x must be < bitmap.width()" }
        require(y < height) { "y must be < bitmap.height()" }
    }

    fun eraseColor(c: Int) {
        checkAlive("eraseColor")
        check(isMutable) { "cannot erase immutable bitmaps" }
        locked {
            beforeWrite()
            skia.erase(c)
        }
    }

    /** The buffer's bytes become the pixels, as they lie in memory. The buffer's position moves past them. */
    fun copyPixelsFromBuffer(src: Buffer) {
        checkAlive("copyPixelsFromBuffer")
        check(isMutable) { "copyPixelsFromBuffer() can only be called on a mutable bitmap" }
        val unit = unitOf(src)
        if (src.remaining().toLong() * unit < byteCount) throw RuntimeException("Buffer not large enough for pixels")
        locked {
            beforeWrite()
            withPixmap { memcpy(at(it), src.base + src.position().toLong() * unit, byteCount.toULong()) }
        }
        move(src, byteCount / unit)
    }

    fun copyPixelsToBuffer(dst: Buffer) {
        checkAlive("copyPixelsToBuffer")
        val unit = unitOf(dst)
        if (dst.remaining().toLong() * unit < byteCount) throw RuntimeException("Buffer not large enough for pixels")
        inAndroidOrder().withPixmap { memcpy(dst.base + dst.position().toLong() * unit, at(it), byteCount.toULong()) }
        move(dst, byteCount / unit)
    }

    /** Itself, or a copy when Compose or Coil made it: Skia's own bitmaps here run B, G, R, A. */
    internal fun inAndroidOrder(): Bitmap =
        if (withPixmap { it.info.colorType == ColorType.BGRA_8888 }) checkNotNull(copy(Config.ARGB_8888, false)) else this

    private fun at(pixmap: Pixmap): CPointer<ByteVar>? = interpretCPointer(pixmap.addr)

    private fun unitOf(buffer: Buffer): Int = when (buffer) {
        is ByteBuffer -> 1
        is IntBuffer -> 4
        else -> throw RuntimeException("unsupported Buffer subclass")
    }

    private fun move(buffer: Buffer, count: Int) {
        when (buffer) {
            is ByteBuffer -> buffer.position(buffer.position() + count)
            is IntBuffer -> buffer.position(buffer.position() + count)
            else -> Unit
        }
    }

    fun copy(config: Config, isMutable: Boolean): Bitmap? {
        checkAlive("copy")
        val out = allocate(width, height, info(width, height, config, hasAlpha()))
        val done = withPixmap { from -> out.peekPixels()?.use { from.readPixels(it) } ?: false }
        if (!done) return null
        if (!isMutable) out.setImmutable()
        return Bitmap(out, known(config), isMutable)
    }

    /** Only the alpha of the pixels. */
    fun extractAlpha(): Bitmap {
        checkAlive("extractAlpha")
        val out = allocate(width, height, info(width, height, Config.ALPHA_8, true))
        withPixmap { from -> out.peekPixels()?.use { from.readPixels(it) } }
        return Bitmap(out, Config.ALPHA_8, true)
    }

    fun sameAs(other: Bitmap?): Boolean {
        if (other === this) return true
        if (other == null || other.width != width || other.height != height || other.config != config) return false
        if (other.hasAlpha() != hasAlpha()) return false
        val mine = IntArray(width * height)
        val theirs = IntArray(width * height)
        getPixels(mine, 0, width, 0, 0, width, height)
        other.getPixels(theirs, 0, width, 0, 0, width, height)
        return mine.contentEquals(theirs)
    }

    /** False when the pixels cannot be written in this format; an error of the stream's own is thrown. */
    fun compress(format: CompressFormat, quality: Int, stream: OutputStream): Boolean {
        checkAlive("compress")
        require(quality in 0..100) { "quality must be 0..100" }
        val bytes = encoded(format, quality) ?: return false
        stream.write(bytes)
        return true
    }

    internal fun encoded(format: CompressFormat, quality: Int): ByteArray? {
        val image = withPixmap { from ->
            // With no colour space named: the encoders would write an ICC profile
            // into the file, and the app joins WebP frames chunk by chunk.
            from.setColorSpace(null)
            Image.makeFromPixmap(from)
        }
        return image.use {
            val data = when (format) {
                CompressFormat.JPEG -> it.encodeToData(EncodedImageFormat.JPEG, quality)
                CompressFormat.PNG -> it.encodeToData(EncodedImageFormat.PNG)
                CompressFormat.WEBP, CompressFormat.WEBP_LOSSY -> it.encodeToData(EncodedImageFormat.WEBP, quality)
            }
            data?.use { d -> d.bytes }
        }
    }

    companion object {
        const val DENSITY_NONE = 0

        internal val SRGB: SkColorSpace = SkColorSpace.sRGB
        internal val LINEAR = FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE)
        internal val NEAREST = FilterMipmap(FilterMode.NEAREST, MipmapMode.NONE)

        /** An ARGB int as it lies in memory on every phone: B, G, R, A. */
        private fun intInfo(width: Int, height: Int) =
            ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, SRGB)

        internal fun known(config: Config): Config = when (config) {
            Config.HARDWARE, Config.ARGB_4444 -> Config.ARGB_8888
            else -> config
        }

        internal fun info(width: Int, height: Int, config: Config, hasAlpha: Boolean) = ImageInfo(
            width,
            height,
            config.colorType,
            if (config == Config.RGB_565 || (!hasAlpha && config != Config.ALPHA_8)) ColorAlphaType.OPAQUE else ColorAlphaType.PREMUL,
            if (config == Config.ALPHA_8) null else SRGB,
        )

        private val sinceCollection = AtomicLong(0)

        /**
         * The collector counts Kotlin's memory only: to it a dropped cover of
         * 36 MB is a few bytes. So it is asked to look after every 64 MB of
         * pixels, as Android's is told of them.
         */
        @OptIn(NativeRuntimeApi::class)
        private fun collectSoon(bytes: Long) {
            if (sinceCollection.addAndGet(bytes) < COLLECT_AFTER) return
            sinceCollection.value = 0
            GC.schedule()
        }

        private const val COLLECT_AFTER = 64L * 1024 * 1024

        /** Cleared pixels, rows packed. */
        internal fun allocate(width: Int, height: Int, info: ImageInfo): SkBitmap {
            collectSoon(width.toLong() * height * info.bytesPerPixel)
            val bitmap = SkBitmap()
            if (!bitmap.allocPixels(info, width * info.bytesPerPixel)) {
                bitmap.close()
                throw OutOfMemoryError("no memory for a bitmap of $width x $height")
            }
            bitmap.erase(0)
            return bitmap
        }

        fun createBitmap(width: Int, height: Int, config: Config): Bitmap = createBitmap(width, height, config, true)

        /** Transparent, or black when it has no alpha. */
        fun createBitmap(width: Int, height: Int, config: Config, hasAlpha: Boolean): Bitmap {
            require(width > 0 && height > 0) { "width and height must be > 0" }
            val bitmap = Bitmap(allocate(width, height, info(width, height, config, hasAlpha)), known(config), true)
            if (!hasAlpha && config != Config.ALPHA_8) bitmap.eraseColor(Color.BLACK)
            return bitmap
        }

        fun createBitmap(colors: IntArray, width: Int, height: Int, config: Config): Bitmap =
            createBitmap(colors, 0, width, width, height, config)

        /** An immutable bitmap of [colors]. */
        fun createBitmap(colors: IntArray, offset: Int, stride: Int, width: Int, height: Int, config: Config): Bitmap {
            require(width > 0 && height > 0) { "width and height must be > 0" }
            require(abs(stride) >= width) { "abs(stride) must be >= width" }
            val last = offset + (height - 1) * stride
            if (offset < 0 || offset + width > colors.size || last < 0 || last + width > colors.size) {
                throw IndexOutOfBoundsException()
            }
            val bitmap = Bitmap(allocate(width, height, info(width, height, config, true)), known(config), false)
            bitmap.fill(colors, offset, stride, 0, 0, width, height)
            return bitmap
        }

        fun createBitmap(src: Bitmap): Bitmap = createBitmap(src, 0, 0, src.width, src.height)

        fun createBitmap(source: Bitmap, x: Int, y: Int, width: Int, height: Int): Bitmap =
            createBitmap(source, x, y, width, height, null, false)

        /** A part of [source], through [m]; the source itself when that is all of it, unchanged, and it cannot change. */
        fun createBitmap(source: Bitmap, x: Int, y: Int, width: Int, height: Int, m: Matrix?, filter: Boolean): Bitmap {
            require(x >= 0) { "x must be >= 0" }
            require(y >= 0) { "y must be >= 0" }
            require(width > 0 && height > 0) { "width and height must be > 0" }
            require(x + width <= source.width) { "x + width must be <= bitmap.width()" }
            require(y + height <= source.height) { "y + height must be <= bitmap.height()" }
            require(!source.isRecycled) { "cannot use a recycled source in createBitmap" }
            if (!source.isMutable && x == 0 && y == 0 && width == source.width && height == source.height &&
                (m == null || m.isIdentity)
            ) {
                return source
            }
            val from = Rect(x, y, x + width, y + height)
            val to = RectF(0f, 0f, width.toFloat(), height.toFloat())
            val config = source.config ?: Config.ARGB_8888
            if (m == null || m.isIdentity) {
                val out = allocate(width, height, info(width, height, config, source.hasAlpha()))
                source.withPixmap { pixels ->
                    out.peekPixels()?.use { pixels.readPixels(it.info, it.addr, it.rowBytes, x, y) }
                }
                return Bitmap(out, known(config), true)
            }
            val transformed = !m.rectStaysRect()
            val area = RectF()
            m.mapRect(area, to)
            val wide = area.width().roundToInt()
            val high = area.height().roundToInt()
            require(wide > 0 && high > 0) { "width and height must be > 0" }
            val config2 = if (transformed && config != Config.ARGB_8888 && config != Config.RGBA_F16) Config.ARGB_8888 else config
            val out = allocate(wide, high, info(wide, high, config2, transformed || source.hasAlpha()))
            val paint = Paint()
            paint.isFilterBitmap = filter
            if (transformed) paint.isAntiAlias = true
            // Straight to Skia's canvas: this bitmap is nobody's canvas afterwards,
            // so it can be drawn and shown without a copy.
            org.jetbrains.skia.Canvas(out).use { sk ->
                val canvas = Canvas(sk)
                canvas.translate(-area.left, -area.top)
                canvas.concat(m)
                canvas.drawBitmap(source, from, to, paint)
            }
            return Bitmap(out, known(config2), true)
        }

        fun createScaledBitmap(src: Bitmap, dstWidth: Int, dstHeight: Int, filter: Boolean): Bitmap {
            val m = Matrix()
            if (src.width != dstWidth || src.height != dstHeight) {
                m.setScale(dstWidth / src.width.toFloat(), dstHeight / src.height.toFloat())
            }
            return createBitmap(src, 0, 0, src.width, src.height, m, filter)
        }

        /** Skia's bitmap, whoever made it, as Android's. It is shown elsewhere, so a write goes to a copy. */
        internal fun of(skia: SkBitmap): Bitmap {
            val config = when (skia.colorType) {
                ColorType.ALPHA_8 -> Config.ALPHA_8
                ColorType.RGB_565 -> Config.RGB_565
                ColorType.RGBA_F16 -> Config.RGBA_F16
                ColorType.RGBA_1010102 -> Config.RGBA_1010102
                else -> Config.ARGB_8888
            }
            return Bitmap(skia, config, mutable = true, borrowed = true)
        }
    }
}
