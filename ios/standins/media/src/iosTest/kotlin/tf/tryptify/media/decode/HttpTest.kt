package tf.tryptify.media.decode

import android.net.Uri
import androidx.media3.datasource.DataSchemeDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class HttpTest {
    @Test
    fun lengths() {
        assertEquals(10L, DefaultHttpDataSource.lengthFrom("10", null))
        assertEquals(-1L, DefaultHttpDataSource.lengthFrom(null, null))
        assertEquals(10L, DefaultHttpDataSource.lengthFrom(null, "bytes 90-99/100"))
        assertEquals(100L, DefaultHttpDataSource.sizeIn("bytes */100"))
    }

    @Test
    fun theEndOfTheHeaders() {
        assertEquals(12, IcyStream.endOfHead("ICY 200 OK\n\nabc".encodeToByteArray()))
        assertEquals(14, IcyStream.endOfHead("ICY 200 OK\r\n\r\nabc".encodeToByteArray()))
        assertEquals(-1, IcyStream.endOfHead("ICY 200 OK\r\nicy-name:x\r\n".encodeToByteArray()))
    }

    @Test
    fun dataAddresses() {
        assertContentEquals("hi there".encodeToByteArray(), DataSchemeDataSource.bytesOf(Uri.parse("data:application/dash+xml;base64,aGkgdGhlcmU=")))
        assertContentEquals("hi there".encodeToByteArray(), DataSchemeDataSource.bytesOf(Uri.parse("data:application/dash+xml;base64,aGkgdGhlcmU")))
        assertContentEquals("a b".encodeToByteArray(), DataSchemeDataSource.bytesOf(Uri.parse("data:text/plain,a%20b")))
    }

    @Test
    fun headersOfTheAppWin() {
        val spec = DataSpec(Uri.parse("http://a/b")).withAdditionalHeaders(mapOf("X" to "1", "Y" to "2")).withAdditionalHeaders(mapOf("X" to "3"))
        assertEquals(mapOf("X" to "3", "Y" to "2"), spec.httpRequestHeaders)
    }

    @Test
    fun aLockedSegment() {
        // openssl enc -aes-128-cbc -K 00010203...0f -iv 0, of "a segment of sound"
        val key = ByteArray(16) { it.toByte() }
        val locked = "5b7942d57c7b1150d1cf7bee15bd4947f57736ea714daee0d3f03eff5242c2c7".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("a segment of sound", SegmentLoader.unlock(locked, key, ByteArray(16)).decodeToString())
    }
}
