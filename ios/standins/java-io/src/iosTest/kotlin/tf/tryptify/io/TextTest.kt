package tf.tryptify.io

import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PrintWriter
import java.io.StringReader
import java.io.StringWriter
import java.math.BigDecimal
import java.math.MathContext
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.UnsupportedCharsetException
import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tf.tryptify.jvm.Charsets
import tf.tryptify.jvm.String
import tf.tryptify.jvm.lineSequence
import tf.tryptify.jvm.printStackTrace
import tf.tryptify.jvm.toByteArray
import tf.tryptify.jvm.toString

internal fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
internal fun ByteArray.hex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

class TextTest {
    @Test
    fun codePagesOfOldTags() {
        val known = listOf(
            Triple("windows-1251", "Кино", "cae8edee"),
            Triple("windows-1252", "Beyoncé “x”", "4265796f6e63e920937894"),
            Triple("windows-31j", "椎名林檎ｱ", "92c596bc97d18ce7b1"),
            Triple("Shift_JIS", "椎名", "92c596bc"),
            Triple("GBK", "周杰伦", "d6dcbddcc2d7"),
            Triple("Big5", "周杰倫", "a950aa4eaddb"),
            Triple("x-windows-949", "방탄소년단", "b9e6c5babcd2b3e2b4dc"),
            Triple("EUC-KR", "방탄소년단", "b9e6c5babcd2b3e2b4dc"),
            Triple("windows-1253", "Βίσση", "c2dff3f3e7"),
            Triple("windows-874", "ไทย", "e4b7c2"),
            Triple("EUC-JP", "椎名", "c4c7ccbe"),
            Triple("KOI8-R", "Кино", "ebc9cecf"),
            Triple("windows-1254", "Işık", "49fefd6b"),
            Triple("windows-1256", "فيروز", "ddedd1e6d2"),
            Triple("windows-1255", "שלום", "f9ece5ed"),
        )
        for ((name, text, bytes) in known) {
            val charset = Charset.forName(name)
            assertEquals(text, String(hex(bytes), charset), name)
            assertEquals(bytes, text.toByteArray(charset).hex(), name)
            assertEquals(text, charset.newDecoder().decode(ByteBuffer.wrap(hex(bytes))).toString(), name)
        }
    }

    @Test
    fun strictDecodersRefuseAndLooseOnesMark() {
        fun strict(name: String, bytes: String) = Charset.forName(name).newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(hex(bytes))).toString()
        assertFailsWith<CharacterCodingException> { strict("UTF-8", "e9") }
        assertFailsWith<CharacterCodingException> { strict("UTF-8", "c328") }
        assertFailsWith<CharacterCodingException> { strict("windows-31j", "92") }
        assertFailsWith<CharacterCodingException> { strict("GBK", "ff41") }
        assertEquals("é", strict("UTF-8", "c3a9"))
        assertEquals("a\uFFFDb", String(hex("61ff62"), Charsets.UTF_8))
        assertEquals("\uFFFD", String(hex("e282"), Charsets.UTF_8))
        assertFailsWith<UnsupportedCharsetException> { Charset.forName("no-such-charset") }
        assertEquals("windows-1252", Charset.forName("Cp1252").name())
    }

    @Test
    fun unicodeEitherWayRound() {
        assertEquals("é😀", String(hex("e9003dd800de"), Charsets.UTF_16LE))
        assertEquals("é😀", String(hex("00e9d83dde00"), Charsets.UTF_16BE))
        assertEquals("feff00e9", "é".toByteArray(Charsets.UTF_16).hex())
        assertEquals("é", String(hex("fffee900"), Charsets.UTF_16))
        assertEquals("3f", "\uD83D".toByteArray(Charsets.UTF_8).hex())
        assertEquals("413f", "Aé".toByteArray(Charsets.US_ASCII).hex())
        assertEquals("é", hex("e9").toString(Charsets.ISO_8859_1))
    }

    /** One byte at a time, so that every character comes cut in pieces. */
    private class Drip(private val bytes: ByteArray) : InputStream() {
        private var i = 0
        override fun read(): Int = if (i < bytes.size) bytes[i++].toInt() and 0xFF else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int { val c = read(); if (c < 0) return -1; b[off] = c.toByte(); return 1 }
    }

    @Test
    fun readersJoinCharactersCutBetweenReads() {
        val text = "aé日😀\nz"
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16)) {
            val reader = BufferedReader(InputStreamReader(Drip(text.toByteArray(charset)), charset))
            assertEquals("aé日😀", reader.readLine())
            assertEquals("z", reader.readLine())
            assertNull(reader.readLine())
        }
    }

    @Test
    fun linesEndThreeWays() {
        fun lines(s: String) = BufferedReader(StringReader(s), 2).lineSequence().toList()
        assertEquals(listOf("a", "", "b", "c"), lines("a\r\n\nb\rc"))
        assertEquals(listOf("a"), lines("a\n"))
        assertEquals(emptyList(), lines(""))
    }

    @Test
    fun aStackTraceGoesWhereItIsTold() {
        val out = StringWriter()
        PrintWriter(out).use { IllegalStateException("here").printStackTrace(it) }
        assertTrue("here" in out.toString())
    }

    @Test
    fun normalForms() {
        assertEquals("e\u0301", Normalizer.normalize("é", Normalizer.Form.NFD))
        assertEquals("é", Normalizer.normalize("e\u0301", Normalizer.Form.NFC))
        assertEquals("fi", Normalizer.normalize("ﬁ", Normalizer.Form.NFKC))
        assertTrue(Normalizer.isNormalized("é", Normalizer.Form.NFC))
        assertTrue(!Normalizer.isNormalized("e\u0301", Normalizer.Form.NFC))
    }

    @Test
    fun formsAreCodedAsTheJdkDoes() {
        assertEquals("a+b%2B%C3%A9%F0%9F%98%80*-._%7E", URLEncoder.encode("a b+é😀*-._~", "UTF-8"))
        assertEquals("a b+é", URLDecoder.decode("a+b%2B%C3%A9", "UTF-8"))
        assertFailsWith<IllegalArgumentException> { URLDecoder.decode("100%", "UTF-8") }
        assertFailsWith<IllegalArgumentException> { URLDecoder.decode("%zz", "UTF-8") }
    }

    @Test
    fun addresses() {
        val u = URI("https://user:pw@Host.com:8080/x%20y/z?q=%26a#f")
        assertEquals(listOf("https", "Host.com", 8080, "/x y/z", "q=&a", "f", "user:pw"), listOf(u.scheme, u.host, u.port, u.path, u.query, u.fragment, u.userInfo))
        assertFailsWith<java.net.URISyntaxException> { URI("http://a b/") }
        assertNull(URI("http://a_b.com/").host)
        val base = URI("http://a/b/c/d;p?q")
        val resolved = mapOf(
            "g" to "http://a/b/c/g", "./g" to "http://a/b/c/g", "/g" to "http://a/g", "//g" to "http://g", "g?y" to "http://a/b/c/g?y",
            "../g" to "http://a/b/g", "../../g" to "http://a/g", "#s" to "http://a/b/c/d;p?q#s", "http://x/y" to "http://x/y",
        )
        for ((given, want) in resolved) assertEquals(want, base.resolve(given).toString())
        assertEquals("file:/a%20b/%2525.mp3", URI("file", null, "/a b/%25.mp3", null).toString())
        assertEquals("https://a.b/z?x", URL(URL("https://a.b/c/d?e"), "/z?x").toString())
        assertEquals("https://c.d/", URL(URL("https://a.b/c"), "https://c.d/").toString())
        assertFailsWith<java.net.MalformedURLException> { URL("nothing") }
    }

    @Test
    fun decimals() {
        fun seven(f: Float) = BigDecimal(f.toDouble()).round(MathContext(7)).stripTrailingZeros().toPlainString()
        assertEquals("0.1", seven(0.1f))
        assertEquals("-12.34567", seven(-12.34567f))
        assertEquals("100", seven(100f))
        assertEquals("0", seven(0f))
        assertEquals("0.1000000000000000055511151231257827021181583404541015625", BigDecimal(0.1).toString())
    }

    @Test
    fun streamsOfBytes() {
        val out = ByteArrayOutputStream()
        java.io.DataOutputStream(out).use { it.writeUTF("a\u0000é"); it.writeInt(-2); it.writeFloat(1.5f) }
        assertEquals("000561c080c3a9fffffffe3fc00000", out.toByteArray().hex())
        java.io.DataInputStream(ByteArrayInputStream(out.toByteArray())).use {
            assertEquals("a\u0000é", it.readUTF())
            assertEquals(-2, it.readInt())
            assertEquals(1.5f, it.readFloat())
            assertFailsWith<java.io.EOFException> { it.readByte() }
        }
        val pushed = java.io.PushbackInputStream(ByteArrayInputStream(byteArrayOf(3, 4)), 2)
        pushed.unread(byteArrayOf(1, 2))
        assertContentEquals(byteArrayOf(1, 2, 3, 4), pushed.readAllBytes())
    }
}
