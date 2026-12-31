package android

import android.net.Uri
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UriTest {
    @Test fun partsOfAWebLink() {
        val uri = Uri.parse("https://me:pw@www.tryptify.com:8443/listen/a%20b?q=1+2&x&q=%C3%A9#top")
        assertEquals("https", uri.scheme)
        assertEquals("www.tryptify.com", uri.host)
        assertEquals(8443, uri.port)
        assertEquals("me:pw", uri.userInfo)
        assertEquals(listOf("listen", "a b"), uri.pathSegments)
        assertEquals("a b", uri.lastPathSegment)
        assertEquals("1 2", uri.getQueryParameter("q"))
        assertEquals(listOf("1+2", "é"), uri.getQueryParameters("q"))
        assertEquals("", uri.getQueryParameter("x"))
        assertNull(uri.getQueryParameter("nope"))
        assertEquals("top", uri.fragment)
    }

    @Test fun signInCallbacks() {
        val uri = Uri.parse("tryptify://lastfm-callback?token=abc")
        assertEquals("lastfm-callback", uri.host)
        assertEquals("", uri.path)
        assertEquals("abc", uri.getQueryParameter("token"))
    }

    @Test fun opaqueLinks() {
        val uri = Uri.fromParts("package", "tf.monotrypt.android", null)
        assertEquals("package:tf.monotrypt.android", uri.toString())
        assertTrue(uri.isOpaque)
        assertNull(uri.path)
        assertFailsWith<UnsupportedOperationException> { uri.getQueryParameter("a") }
    }

    @Test fun encodingIsAndroids() {
        assertEquals("a%2Fb%20c%2B%C3%A9~!*'()", Uri.encode("a/b c+é~!*'()"))
        assertEquals("a/b", Uri.encode("a/b", "/"))
        assertEquals("primary%3AMusic%2Fa.flac", Uri.encode("primary:Music/a.flac"))
        assertEquals("a+b", Uri.decode("a+b"))
        assertEquals("\uFFFD", Uri.decode("%zz").take(1))
        assertEquals("\uD83C\uDFB5", Uri.decode(Uri.encode("\uD83C\uDFB5")))
    }

    @Test fun building() {
        val uri = Uri.Builder().scheme("content").authority("a.b").appendPath("tree").appendPath("x/y").appendQueryParameter("k", "a b").build()
        assertEquals("content://a.b/tree/x%2Fy?k=a%20b", uri.toString())
        assertEquals("content://m/audio/12", Uri.withAppendedPath(Uri.parse("content://m/audio"), "12").toString())
        assertEquals("https://h/p?b=2", Uri.parse("https://h/p?a=1").buildUpon().clearQuery().appendQueryParameter("b", "2").build().toString())
    }
}
