package tf.tryptify.res

import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create

class LanguageTest {
    private fun choice(vararg tags: String) = chooseLanguage(tags.toList()).let { it.language.code to it.tag }

    @Test
    fun aRegionIsStillTheLanguage() {
        assertEquals("de" to "de-AT", choice("de-AT", "en-US"))
        assertEquals("es" to "es-419", choice("es-419"))
        assertEquals("en" to "en-GB", choice("en-GB", "fr-FR"))
    }

    @Test
    fun chineseIsByScript() {
        assertEquals(Language.ZH, Language.of("zh-Hans-CN"))
        assertEquals(Language.ZH, Language.of("zh-CN"))
        assertEquals(Language.ZH, Language.of("zh"))
        assertEquals(Language.ZH, Language.of("zh-Hans-HK"))
        assertEquals(Language.ZH, Language.of("zh-SG"))
        assertNull(Language.of("zh-Hant-CN"))
        assertNull(Language.of("zh-TW"))
        assertNull(Language.of("zh-HK"))
    }

    @Test
    fun theFirstTheAppHasWins() {
        assertEquals("ja" to "ja-JP", choice("pt-BR", "ja-JP", "en-US"))
        // None: English words, the listener's numbers.
        assertEquals("en" to "pt-BR", choice("pt-BR", "zh-TW"))
        assertEquals("en" to "en-US", choice())
    }

    @Test
    fun plurals() {
        assertEquals(Quantity.ONE, Language.EN.quantity(1))
        assertEquals(Quantity.ONE, Language.EN.quantity(-1))
        assertEquals(Quantity.OTHER, Language.EN.quantity(0))
        assertEquals(Quantity.OTHER, Language.EN.quantity(1_000_000))
        assertEquals(Quantity.ONE, Language.FR.quantity(0))
        assertEquals(Quantity.ONE, Language.FR.quantity(1))
        assertEquals(Quantity.OTHER, Language.FR.quantity(2))
        assertEquals(Quantity.MANY, Language.FR.quantity(2_000_000))
        assertEquals(Quantity.OTHER, Language.ES.quantity(0))
        assertEquals(Quantity.MANY, Language.ES.quantity(1_000_000))
        assertEquals(Quantity.MANY, Language.IT.quantity(3_000_000))
        assertEquals(Quantity.OTHER, Language.IT.quantity(1_500_000))
        assertEquals(Quantity.OTHER, Language.JA.quantity(1))
        assertEquals(Quantity.OTHER, Language.ZH.quantity(1))
        assertEquals(Quantity.OTHER, Language.DE.quantity(Int.MIN_VALUE))
    }
}

class StringTableTest {
    private val file = "tryptify-strings abc\none\u0000\u0000two\nlines\u0002" +
        "\u0001a track\u0001\u0001\u0001\u0001%d tracks\u0000\u0001\u0001\u0001\u0001\u0001x"

    @Test
    fun reads() {
        val table = StringTable.parse(file, "abc", "en")
        assertEquals("one", table.string(0))
        assertEquals("", table.string(1))
        assertEquals("two\nlines", table.string(2))
        assertNull(table.string(3))
        assertEquals("a track", table.plural(0, Quantity.ONE))
        assertEquals("%d tracks", table.plural(0, Quantity.OTHER))
        assertEquals("x", table.plural(1, Quantity.ONE))
        assertNull(table.plural(2, Quantity.ONE))
    }

    @Test
    fun refusesAnotherBuilds() {
        assertFailsWith<IllegalStateException> { StringTable.parse(file, "abd", "en") }
        assertFailsWith<IllegalStateException> { StringTable.parse("", "abc", "en") }
    }
}

class AssetStreamTest {
    private fun stream(bytes: ByteArray) = AssetStream(
        if (bytes.isEmpty()) NSData()
        else bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) },
    )

    @Test
    fun reads() {
        val s = stream(byteArrayOf(1, -1, 3, 4, 5))
        assertEquals(5, s.available())
        assertEquals(1, s.read())
        assertEquals(255, s.read())
        s.mark(1)
        val into = ByteArray(6)
        assertEquals(3, s.read(into, 1, 5))
        assertContentEquals(byteArrayOf(0, 3, 4, 5, 0, 0), into)
        assertEquals(-1, s.read())
        assertEquals(-1, s.read(into, 0, 6))
        assertEquals(0, s.read(into, 0, 0))
        s.reset()
        assertEquals(1, s.skip(1))
        assertEquals(4, s.read())
        assertEquals(1, s.skip(100))
        assertFailsWith<IndexOutOfBoundsException> { s.read(into, 4, 3) }
        s.close()
        assertFailsWith<java.io.IOException> { s.read() }
    }

    @Test
    fun empty() {
        assertEquals(-1, stream(ByteArray(0)).read())
        assertEquals(-1, stream(ByteArray(0)).read(ByteArray(3), 0, 3))
    }
}

class VectorXmlTest {
    private fun vector(body: String, more: String = "") = parseVector(
        """<?xml version="1.0" encoding="utf-8"?>
        <!-- a > in a comment -->
        <vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"
            android:width="24dp" android:height="16.5dp" android:viewportWidth="48" android:viewportHeight="33" $more>
        $body
        </vector>""",
    )

    private fun ImageVector.path(i: Int = 0) = root[i] as VectorPath

    @Test
    fun sizeAndTint() {
        val v = vector("", """android:tint="#80FF0000" android:tintMode="multiply" android:autoMirrored="true"""")
        assertEquals(24.dp, v.defaultWidth)
        assertEquals(16.5.dp, v.defaultHeight)
        assertEquals(48f, v.viewportWidth)
        assertEquals(Color(0x80FF0000), v.tintColor)
        assertEquals(BlendMode.Modulate, v.tintBlendMode)
        assertTrue(v.autoMirror)
        assertFalse(vector("").autoMirror)
        assertEquals(Color.Unspecified, vector("").tintColor)
    }

    @Test
    fun aPath() {
        val p = vector(
            """<path android:name="a &amp; b" android:fillColor="#FFF" android:strokeColor="#01020304" android:strokeWidth="2"
                android:strokeLineCap="round" android:strokeLineJoin="round" android:fillType="evenOdd"
                android:trimPathEnd="0.5" android:pathData="M1,1 L2,2z" />""",
        ).path()
        assertEquals("a & b", p.name)
        assertEquals(SolidColor(Color.White), p.fill)
        assertEquals(SolidColor(Color(0x01020304)), p.stroke)
        assertEquals(2f, p.strokeLineWidth)
        assertEquals(StrokeCap.Round, p.strokeLineCap)
        assertEquals(StrokeJoin.Round, p.strokeLineJoin)
        assertEquals(PathFillType.EvenOdd, p.pathFillType)
        assertEquals(0.5f, p.trimPathEnd)
        assertEquals(3, p.pathData.size)
        val bare = vector("""<path android:pathData="M1,1h2"/>""").path()
        assertNull(bare.fill)
        assertNull(bare.stroke)
    }

    @Test
    fun aClipHoldsTheRestOfItsGroup() {
        val v = vector(
            """<group android:translateX="3" android:scaleY="2">
                 <path android:pathData="M0,0h1"/><clip-path android:pathData="M0,0h9v9z"/><path android:pathData="M1,1h1"/>
               </group><path android:pathData="M2,2h1"/>""",
        )
        assertEquals(2, v.root.size)
        val group = v.root[0] as VectorGroup
        assertEquals(3f, group.translationX)
        assertEquals(1f, group.scaleX)
        assertEquals(2f, group.scaleY)
        assertEquals(2, group.size)
        assertEquals(4, (group[1] as VectorGroup).clipPathData.size)
        assertEquals(1, (group[1] as VectorGroup).size)
    }

    @Test
    fun aGradientInsideAPath() {
        val v = vector(
            """<path android:pathData="M0,0h9">
                 <aapt:attr name="android:fillColor"><gradient android:type="radial" android:centerX="4" android:gradientRadius="5">
                   <item android:offset="0" android:color="#F00"/><item android:offset="1" android:color="#0000"/>
                 </gradient></aapt:attr></path>""",
        )
        assertTrue(v.path().fill is androidx.compose.ui.graphics.ShaderBrush)
        assertNull(v.path().stroke)
    }

    @Test
    fun aShapeIsRefused() {
        assertFailsWith<IllegalArgumentException> { parseVector("<shape/>") }
    }

    @Test
    fun colors() {
        assertEquals(Color(0xFFAABBCC), parseColor("#abc"))
        assertEquals(Color(0x88AABBCC), parseColor("#8abc"))
        assertEquals(Color(0xFF010203), parseColor("#010203"))
        assertEquals(Color(0x00000000), parseColor("#00000000"))
    }
}
