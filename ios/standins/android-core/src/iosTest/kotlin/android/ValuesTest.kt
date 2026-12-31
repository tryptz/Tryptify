package android

import android.content.PreferenceText
import android.database.MatrixCursor
import android.os.Bundle
import android.os.LocaleList
import android.text.format.Formatter
import android.util.Base64
import android.util.LruCache
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import java.util.Locale
import java.util.UUID
import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import androidx.work.Work
import androidx.work.WorkManager
import androidx.work.WorkText
import androidx.work.workDataOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tf.tryptify.android.Documents
import tf.tryptify.android.WebSheets
import tf.tryptify.jvm.AndroidKeys

class ValuesTest {
    @Test fun sizesAsAndroidWritesThem() {
        fun short(bytes: Long) = Formatter.write(bytes, true, Locale.US)
        assertEquals("0 B", short(0))
        assertEquals("900 B", short(900))
        assertEquals("0.90 kB", short(901))
        assertEquals("1.5 kB", short(1_500))
        assertEquals("12 MB", short(12_345_678))
        assertEquals("345 MB", short(345_000_000))
        assertEquals("1.2 GB", short(1_234_000_000))
        assertEquals("12.35 MB", Formatter.write(12_345_678, false, Locale.US))
        assertEquals("1,5 ko", Formatter.write(1_500, true, Locale.FRANCE))
    }

    @Test fun preferencesComeBackAsTheyWere() {
        val values = mapOf(
            "text" to "a\tb\nc\\t\r", "none" to "", "int" to -5, "long" to Long.MIN_VALUE, "float" to 0.1f, "yes" to true,
            "set" to setOf("x\ty", "", "z"), "empty" to emptySet<String>(), "key\twith tab" to 1,
        )
        assertEquals(values, PreferenceText.parse(PreferenceText.write(values)))
    }

    @Test fun workComesBackAsItWas() {
        val work = Work(
            UUID.fromString("00000000-0000-0001-0000-000000000002"), "a.B", "queue", workDataOf("s" to "x\ny", "i" to 3, "n" to null, "d" to 0.1, "l" to arrayOf("p", "q")),
            setOf("a.B", "tag"), NetworkType.CONNECTED, 0, BackoffPolicy.EXPONENTIAL, 30_000, listOf(UUID.fromString("00000000-0000-0003-0000-000000000004")),
        ).also { it.attempts = 2; it.broken = 1 }
        val (order, back) = assertNotNull(WorkText.read(WorkText.write(work, 7)))
        assertEquals(7, order)
        assertEquals(work.id, back.id)
        assertEquals(work.input, back.input)
        assertEquals(work.tags, back.tags)
        assertEquals(work.after, back.after)
        assertEquals("queue", back.name)
        assertEquals(2, back.attempts)
        assertNull(WorkText.read("nonsense"))
    }

    @Test fun backoffDoubles() {
        assertEquals(listOf(30_000L, 60_000L, 120_000L), (1..3).map { WorkManager.backoff(BackoffPolicy.EXPONENTIAL, 30_000, it) })
        assertEquals(listOf(10_000L, 20_000L, 30_000L), (1..3).map { WorkManager.backoff(BackoffPolicy.LINEAR, 10_000, it) })
        assertEquals(5 * 60 * 60 * 1000L, WorkManager.backoff(BackoffPolicy.EXPONENTIAL, 30_000, 60))
    }

    @Test fun base64() {
        val bytes = ByteArray(100) { (it * 7).toByte() }
        for (flags in listOf(Base64.DEFAULT, Base64.NO_WRAP, Base64.NO_PADDING, Base64.URL_SAFE)) {
            assertContentEquals(bytes, Base64.decode(Base64.encodeToString(bytes, flags), flags))
        }
        assertEquals(77, Base64.encodeToString(bytes, Base64.DEFAULT).indexOf('\n') + 1)
        assertEquals("Zg==\n", Base64.encodeToString("f".encodeToByteArray(), Base64.DEFAULT))
        assertEquals("fo", Base64.decode(" Z m\n8", Base64.DEFAULT).decodeToString())
        assertFailsWith<IllegalArgumentException> { Base64.decode("Zg=", Base64.DEFAULT) }
        assertFailsWith<IllegalArgumentException> { Base64.decode("Z", Base64.DEFAULT) }
    }

    @Test fun theLeastRecentlyUsedGoes() {
        val gone = ArrayList<String>()
        val cache = object : LruCache<String, String>(10) {
            override fun sizeOf(key: String, value: String) = value.length
            override fun entryRemoved(evicted: Boolean, key: String, oldValue: String, newValue: String?) { gone += "$key$evicted" }
        }
        cache.put("a", "1234")
        cache.put("b", "1234")
        cache["a"]
        cache.put("c", "1234")
        assertEquals(listOf("btrue"), gone)
        assertEquals(setOf("a", "c"), cache.snapshot().keys)
        cache.put("a", "1")
        assertEquals(5, cache.size())
        cache.evictAll()
        assertEquals(0, cache.size())
    }

    @Test fun namesOfNewFiles() {
        assertEquals("song" to ".flac", Documents.splitName("audio/flac", "song.flac"))
        assertEquals("01. Title" to ".flac", Documents.splitName("audio/flac", "01. Title"))
        assertEquals("a" to ".lrc", Documents.splitName("application/octet-stream", "a.lrc"))
        assertEquals("a.lrc" to ".txt", Documents.splitName("text/plain", "a.lrc"))
        assertEquals("backup" to ".json", Documents.splitName("application/json", "backup.json"))
        assertEquals("a_b_c", Documents.safeName("a/b:c"))
        assertTrue(Documents.safeName("x".repeat(400) + ".flac").endsWith(".flac"))
        assertEquals(255, Documents.safeName("x".repeat(400) + ".flac").length)
    }

    @Test fun mimeTypes() {
        val types = MimeTypeMap.getSingleton()
        for (ending in listOf("mp3", "flac", "m4a", "opus", "ogg", "wav", "wma", "ape", "wv", "dsf", "aiff")) {
            assertEquals("audio", types.getMimeTypeFromExtension(ending)?.substringBefore('/'), ending)
        }
        assertEquals("mp3", types.getExtensionFromMimeType("audio/mpeg"))
        assertEquals("m4a", types.getExtensionFromMimeType("audio/mp4"))
        assertNull(types.getExtensionFromMimeType("application/octet-stream"))
        assertEquals("Pack.zip", URLUtil.guessFileName("https://h/get?id=4", "attachment; filename=\"Pack.zip\"", "application/zip"))
        assertEquals("a b.zip", URLUtil.guessFileName("https://h/a%20b.zip?x", null, null))
    }

    @Test fun rows() {
        val rows = MatrixCursor(arrayOf("_id", "_display_name"))
        rows.addRow(arrayOf(7L, null))
        assertTrue(rows.moveToFirst())
        assertEquals(7, rows.getInt(rows.getColumnIndexOrThrow("_id")))
        assertTrue(rows.isNull(1))
        assertEquals(-1, rows.getColumnIndex("nope"))
        assertTrue(!rows.moveToNext() && rows.isAfterLast)
    }

    @Test fun bundles() {
        val one = Bundle().apply { putInt("a", 1); putString("s", null) }
        assertEquals(0L, one.getLong("a"))
        assertEquals("x", one.getString("s", "x"))
        assertTrue(one.containsKey("s"))
    }

    @Test fun languages() {
        val list = LocaleList.forLanguageTags("de-AT,fr")
        assertEquals(2, list.size())
        assertEquals("de-AT,fr", list.toLanguageTags())
        assertTrue(LocaleList.forLanguageTags("").isEmpty)
    }

    @Test fun touchesKeepTheirHistory() {
        fun at(x: Float) = arrayOf(MotionEvent.PointerCoords().also { it.x = x })
        val event = MotionEvent.obtain(1, 2, MotionEvent.ACTION_MOVE, 1, arrayOf(MotionEvent.PointerProperties()), at(1f), 0, 0, 1f, 1f, 0, 0, 0, 0)
        event.addBatch(3, at(5f), 0)
        assertEquals(1, event.historySize)
        assertEquals(1f, event.getHistoricalX(0, 0))
        assertEquals(5f, event.x)
        assertEquals(3, event.eventTime)
    }

    @Test fun keys() {
        assertEquals(KeyEvent.KEYCODE_A, AndroidKeys.ofUsage(0x04))
        assertEquals(KeyEvent.KEYCODE_Z, AndroidKeys.ofUsage(0x1D))
        assertEquals(KeyEvent.KEYCODE_0, AndroidKeys.ofUsage(0x27))
        assertEquals(KeyEvent.KEYCODE_9, AndroidKeys.ofUsage(0x26))
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, AndroidKeys.ofUsage(0x52))
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, AndroidKeys.ofUsage(0x999))
        assertEquals("KEYCODE_D", KeyEvent.keyCodeToString(32))
    }

    @Test fun whichPagesAreSignIns() {
        val own = listOf("tryptify", "tf.monotrypt.android")
        fun scheme(link: String) = WebSheets.callbackScheme(android.net.Uri.parse(link), own)
        assertEquals("tf.monotrypt.android", scheme("https://x.supabase.co/auth/v1/authorize?provider=google&redirect_to=tf.monotrypt.android%3A%2F%2Flogin-callback"))
        assertEquals("tryptify", scheme("https://www.last.fm/api/auth/?api_key=1"))
        assertNull(scheme("https://tryptify.com/?a=tryptify"))
    }
}
