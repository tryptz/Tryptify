import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BitmapTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    private fun encoded(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int = 90): ByteArray =
        ByteArrayOutputStream().also { assertTrue(bitmap.compress(format, quality, it)) }.toByteArray()

    @Test
    fun pixelsComeBackAsTheyWentIn() {
        val bitmap = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
        assertEquals(0, bitmap.getPixel(0, 0))
        val given = intArrayOf(red, blue, 0, 0x80FF0000.toInt(), Color.WHITE, 0xFF123456.toInt())
        bitmap.setPixels(given, 0, 3, 0, 0, 3, 2)
        val out = IntArray(6)
        bitmap.getPixels(out, 0, 3, 0, 0, 3, 2)
        assertContentEquals(given, out)
        // One column, with a wide stride and an offset.
        val column = IntArray(9)
        bitmap.getPixels(column, 1, 4, 2, 0, 1, 2)
        assertEquals(0, column[1])
        assertEquals(0xFF123456.toInt(), column[5])
    }

    @Test
    fun memoryIsRedGreenBlueAlpha() {
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(byteArrayOf(0x11, 0x22, 0x33, -1)))
        assertEquals(0xFF112233.toInt(), bitmap.getPixel(0, 0))
        val back = ByteBuffer.allocate(4)
        bitmap.copyPixelsToBuffer(back)
        assertEquals(4, back.position())
        assertContentEquals(byteArrayOf(0x11, 0x22, 0x33, -1), back.array())
    }

    @Test
    fun anImmutableOneCannotBeWrittenTo() {
        val bitmap = Bitmap.createBitmap(intArrayOf(red), 1, 1, Bitmap.Config.ARGB_8888)
        assertFalse(bitmap.isMutable)
        assertFailsWith<IllegalStateException> { bitmap.setPixel(0, 0, blue) }
        assertFailsWith<IllegalStateException> { Canvas(bitmap) }
        assertSame(bitmap, Bitmap.createScaledBitmap(bitmap, 1, 1, true))
        assertFailsWith<IllegalArgumentException> { Bitmap.createBitmap(0, 1, Bitmap.Config.ARGB_8888) }
    }

    @Test
    fun aRecycledOneSaysSo() {
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        bitmap.recycle()
        bitmap.recycle()
        assertTrue(bitmap.isRecycled)
        assertEquals(2, bitmap.width)
        assertFailsWith<IllegalStateException> { bitmap.getPixel(0, 0) }
    }

    @Test
    fun whatComposeWasGivenDoesNotChange() {
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(red)
        val shown = bitmap.asImageBitmap()
        assertTrue(shown.asSkiaBitmap().isImmutable)
        bitmap.eraseColor(blue)
        val out = IntArray(1)
        shown.readPixels(out)
        assertEquals(red, out[0])
        assertEquals(blue, bitmap.getPixel(0, 0))
        bitmap.asImageBitmap().readPixels(out)
        assertEquals(blue, out[0])
    }

    @Test
    fun oneStillBeingDrawnIsShownLive() {
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(red)
        val shown = bitmap.asImageBitmap()
        assertFalse(shown.asSkiaBitmap().isImmutable)
        canvas.drawColor(blue)
        val out = IntArray(1)
        shown.readPixels(out)
        assertEquals(blue, out[0])
    }

    @Test
    fun aCanvasDrawsIntoItsBitmapAndAShaderSeesTheChange() {
        val small = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        small.eraseColor(red)
        val paint = Paint().apply { shader = BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val out = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawPaint(paint)
        assertEquals(red, out.getPixel(3, 3))
        small.eraseColor(blue)
        canvas.drawPaint(paint)
        assertEquals(blue, out.getPixel(3, 3))
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        assertEquals(0, out.getPixel(1, 1))
    }

    @Test
    fun turnedScaledAndFlipped() {
        val two = Bitmap.createBitmap(intArrayOf(red, blue), 2, 1, Bitmap.Config.ARGB_8888)
        val flipped = Bitmap.createBitmap(two, 0, 0, 2, 1, Matrix().apply { postScale(-1f, 1f) }, false)
        assertEquals(blue, flipped.getPixel(0, 0))
        assertEquals(red, flipped.getPixel(1, 0))
        val turned = Bitmap.createBitmap(two, 0, 0, 2, 1, Matrix().apply { postRotate(90f) }, false)
        assertEquals(1, turned.width)
        assertEquals(2, turned.height)
        assertEquals(red, turned.getPixel(0, 0))
        val big = Bitmap.createScaledBitmap(two, 8, 4, false)
        assertEquals(red, big.getPixel(3, 3))
        assertEquals(blue, big.getPixel(4, 0))
        val part = Bitmap.createBitmap(two, 1, 0, 1, 1)
        assertNotSame(two, part)
        assertEquals(blue, part.getPixel(0, 0))
    }

    @Test
    fun filesAreWrittenAndRead() {
        val bitmap = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xFF3366CC.toInt())
        for ((format, type) in listOf(
            Bitmap.CompressFormat.PNG to "image/png",
            Bitmap.CompressFormat.JPEG to "image/jpeg",
            Bitmap.CompressFormat.WEBP to "image/webp",
        )) {
            val bytes = encoded(bitmap, format)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            assertNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds))
            assertEquals(listOf<Any?>(64, 32, type), listOf(bounds.outWidth, bounds.outHeight, bounds.outMimeType))
            val whole = assertNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            assertClose(0xFF3366CC.toInt(), whole.getPixel(10, 10))
            val half = assertNotNull(
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 }),
            )
            assertEquals(16 to 8, half.width to half.height)
            assertClose(0xFF3366CC.toInt(), half.getPixel(8, 4))
            val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(bytes)) { decoder, info, _ ->
                assertEquals(64, info.size.width)
                decoder.setTargetSize(32, 16)
            }
            assertEquals(32 to 16, decoded.width to decoded.height)
        }
        assertFalse(encoded(bitmap, Bitmap.CompressFormat.WEBP).decodeToString().contains("ICCP"))
    }

    private fun assertClose(expected: Int, actual: Int) {
        for (shift in 0..24 step 8) {
            assertTrue(abs((expected ushr shift and 0xFF) - (actual ushr shift and 0xFF)) <= 6, "${actual.toUInt().toString(16)}")
        }
    }

    @Test
    fun whatIsNoPictureIsNull() {
        val opts = BitmapFactory.Options()
        assertNull(BitmapFactory.decodeByteArray(ByteArray(100) { it.toByte() }, 0, 100, opts))
        assertEquals(-1, opts.outWidth)
        assertNull(BitmapFactory.decodeFile("/nowhere/at/all.png"))
        assertNull(BitmapFactory.decodeStream(null))
        assertFailsWith<java.io.IOException> { ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteArray(3))) }
    }

    @Test
    fun aShaderTakesItsUniformsAndItsChildren() {
        val shader = RuntimeShader("uniform float3 c; uniform shader s; half4 main(float2 p) { return half4(half3(c), 1) + s.eval(p); }")
        val clear = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        shader.setInputShader("s", BitmapShader(clear, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        shader.setFloatUniform("c", 1f, 0f, 0f)
        val out = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { this.shader = shader }
        Canvas(out).drawPaint(paint)
        assertEquals(red, out.getPixel(1, 1))
        shader.setFloatUniform("c", floatArrayOf(0f, 0f, 1f))
        Canvas(out).drawPaint(paint)
        assertEquals(blue, out.getPixel(1, 1))
        assertFailsWith<IllegalArgumentException> { RuntimeShader("this is no shader") }
    }

    @Test
    fun gradientsAreBlendedPremultiplied() {
        val out = Bitmap.createBitmap(101, 1, Bitmap.Config.ARGB_8888)
        Canvas(out).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 101f, 0f, red, 0, Shader.TileMode.CLAMP) })
        val middle = out.getPixel(50, 0)
        // Half as strong, and no darker: blended unmultiplied it would be a dark red.
        assertTrue(Color.red(middle) > 250, "${Color.red(middle)}")
        assertTrue(abs(Color.alpha(middle) - 128) < 4)
    }

    @Test
    fun trianglesTakePartsOfTheirArrays() {
        val out = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val verts = floatArrayOf(9f, 9f, 0f, 0f, 8f, 0f, 0f, 8f, 9f, 9f)
        val colors = intArrayOf(blue, red, red, red)
        Canvas(out).drawVertices(
            Canvas.VertexMode.TRIANGLES, 6, verts, 2, null, 0, colors, 1, null, 0, 0, Paint().apply { color = Color.WHITE },
        )
        assertEquals(red, out.getPixel(1, 1))
    }

    @Test
    fun textIsMeasuredInWholePixelsAndSetOnItsMiddle() {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 20f; textAlign = Paint.Align.CENTER }
        val width = paint.measureText("Berlin")
        assertTrue(width > 30f && width < 100f)
        assertEquals(width, kotlin.math.ceil(width))
        assertEquals(0f, paint.measureText(""))
        val out = Bitmap.createBitmap(100, 40, Bitmap.Config.ARGB_8888)
        Canvas(out).drawText("Berlin", 50f, 30f, paint)
        val pixels = IntArray(100 * 40).also { out.getPixels(it, 0, 100, 0, 0, 100, 40) }
        val columns = pixels.indices.filter { pixels[it] != 0 }.map { it % 100 }
        assertTrue(abs((columns.min() + columns.max()) / 2f - 50f) < 4f)
    }

    @Test
    fun matrices() {
        val m = Matrix().apply { setRectToRect(RectF(0f, 0f, 2f, 2f), RectF(10f, 20f, 14f, 28f), Matrix.ScaleToFit.FILL) }
        val p = floatArrayOf(1f, 1f)
        m.mapPoints(p)
        assertContentEquals(floatArrayOf(12f, 24f), p)
        val back = Matrix()
        assertTrue(m.invert(back))
        back.mapPoints(p)
        assertContentEquals(floatArrayOf(1f, 1f), p)
        m.reset()
        m.postRotate(90f, 1f, 0f)
        val q = floatArrayOf(2f, 0f)
        m.mapPoints(q)
        assertContentEquals(floatArrayOf(1f, 1f), q)
        assertTrue(m.rectStaysRect())
        assertFalse(Matrix().apply { setScale(0f, 1f) }.invert(back))
    }

    @Test
    fun colours() {
        assertEquals(0xFF336699.toInt(), Color.parseColor("#336699"))
        assertEquals(0x80336699.toInt(), Color.parseColor("#80336699"))
        assertFailsWith<IllegalArgumentException> { Color.parseColor("#33") }
        assertFailsWith<IllegalArgumentException> { Color.parseColor("#33669g") }
        val hsv = FloatArray(3)
        Color.colorToHSV(0xFF336699.toInt(), hsv)
        assertEquals(210f, hsv[0], 0.01f)
        assertEquals(0xFF336699.toInt(), Color.HSVToColor(hsv))
        assertEquals(red, Color.HSVToColor(floatArrayOf(360f, 1f, 1f)))
        assertEquals(0x80FF0000.toInt(), Color.argb(0.5f, 1f, 0f, 0f))
    }
}
