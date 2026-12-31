import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import tf.tryptify.jvm.*

/** Code points, cases and Character, with what a JDK 21 answered. */
class TextTest {
    private val yoshi = "\uD842\uDFB7野家"

    @Test
    fun codePoints() {
        assertEquals(134071, yoshi.codePointAt(0))
        assertEquals(0xDFB7, yoshi.codePointAt(1))
        assertEquals(134071, yoshi.codePointBefore(2))
        assertEquals(3, yoshi.codePointCount(0, yoshi.length))
        assertEquals(2, yoshi.offsetByCodePoints(0, 1))
        assertEquals(0, yoshi.offsetByCodePoints(2, -1))
        assertFailsWith<IndexOutOfBoundsException> { yoshi.offsetByCodePoints(0, 4) }
        assertContentEquals(intArrayOf(134071, 0x91CE, 0x5BB6), yoshi.codePoints().toArray())
        assertEquals(yoshi.substring(0, 2), String(Character.toChars(134071)))
        assertEquals(yoshi.substring(0, 2), StringBuilder().appendCodePoint(134071).toString())
    }

    @Test
    fun characterIsTheJdks() {
        // code point, type, script, letter, white space
        val expected = listOf(
            listOf(97, 2, "LATIN", true, false), listOf(12354, 5, "HIRAGANA", true, false), listOf(12450, 5, "KATAKANA", true, false),
            listOf(20013, 5, "HAN", true, false), listOf(44032, 5, "HANGUL", true, false), listOf(3585, 5, "THAI", true, false),
            listOf(1488, 5, "HEBREW", true, false), listOf(49, 9, "COMMON", false, false), listOf(134071, 5, "HAN", true, false),
            listOf(768, 6, "INHERITED", false, false), listOf(128512, 28, "COMMON", false, false), listOf(4352, 5, "HANGUL", true, false),
            listOf(12288, 12, "COMMON", false, true), listOf(160, 12, "COMMON", false, false), listOf(8232, 13, "COMMON", false, true),
        )
        for ((point, type, script, letter, white) in expected) {
            point as Int
            assertEquals(type, Character.getType(point), "type of $point")
            assertEquals(script, Character.UnicodeScript.of(point).name, "script of $point")
            assertEquals(letter, Character.isLetter(point), "letter $point")
            assertEquals(white, Character.isWhitespace(point), "white space $point")
        }
        assertEquals(Character.NON_SPACING_MARK.toInt(), Character.getType('\u0301'))
        assertEquals(0, Character.getType(0x10FFFF))
        assertFailsWith<IllegalArgumentException> { Character.UnicodeScript.of(-1) }
        assertSame(Character.UnicodeBlock.HIRAGANA, Character.UnicodeBlock.of('あ'))
        assertSame(Character.UnicodeBlock.HANGUL_SYLLABLES, Character.UnicodeBlock.of('한'))
        assertNull(Character.UnicodeBlock.of('ꙮ'))
    }

    @Test
    fun digits() {
        assertEquals(10, Character.digit('a', 16))
        assertEquals(-1, Character.digit('g', 16))
        assertEquals(-1, Character.digit('8', 8))
        assertEquals('f', Character.forDigit(15, 16))
    }

    @Test
    fun cases() {
        assertEquals("TITLE", "title".uppercase(Locale.ROOT))
        assertEquals("T\u0130TLE", "title".uppercase(Locale.forLanguageTag("tr")))
        assertEquals("\u0131", "I".lowercase(Locale.forLanguageTag("tr")))
        assertEquals("STRASSE", "straße".uppercase(Locale.GERMANY))
        assertEquals("Ss", 'ß'.titlecase(Locale.ROOT))
        assertEquals("Français", "français".replaceFirstChar { it.titlecase(Locale.FRANCE) })
    }

    @Test
    fun bytesAndBuilders() {
        assertEquals("é", String(byteArrayOf(-61, -87)))
        assertEquals("b", String("abc".toByteArray(), 1, 1))
        assertEquals("bc", String(charArrayOf('a', 'b', 'c'), 1, 2))
        val text = StringBuilder("abcd")
        text.setCharAt(0, 'x')
        text.deleteCharAt(1)
        text.replace(1, 2, "--")
        assertEquals("x--d", text.toString())
        assertEquals(0, StringBuilder("ab").also { it.setLength(0) }.length)
    }

    @Test
    fun classes() {
        assertEquals("TextTest", TextTest::class.java.simpleName)
        assertEquals(TextTest::class.java, javaClass)
        assertEquals("java.lang.IllegalStateException", IllegalStateException().javaClass.name)
        assertEquals("IllegalStateException", IllegalStateException().javaClass.simpleName)
        assertFailsWith<ClassNotFoundException> { Class.forName("no.such.Class") }
        assertTrue(String::class.java.isInstance("a"))
        assertFalse(String::class.java.isInstance(1))
    }
}
