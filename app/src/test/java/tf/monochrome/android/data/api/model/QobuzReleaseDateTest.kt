package tf.monochrome.android.data.api.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** An artist's records say when they came out, or the years picked on a genre find none of them. */
class QobuzReleaseDateTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private fun release(fields: String) = json.decodeFromString(QobuzRelease.serializer(), """{"title":"Homework"$fields}""")

    @Test fun theDateIsReadWhicheverWayItIsSaid() {
        assertEquals("1997-01-20", release(""","release_date_original":"1997-01-20"""").released)
        assertEquals("1997-01-20", release(""","dates":{"download":"2014-01-01","original":"1997-01-20","stream":"2014-01-01"}""").released)
        assertEquals("2014-01-01", release(""","dates":{"original":null,"stream":"2014-01-01"}""").released)
    }

    @Test fun anotherShapeCostsTheDateAndNotTheArtist() {
        for (odd in listOf("", ""","dates":null""", ""","dates":"1997"""", ""","dates":[1997]""", ""","release_date_original":853718400""", ""","release_date_original":{"y":1997}""")) {
            val it = release(odd)
            assertEquals("Homework", it.title)
            assertNull(odd, it.released)
        }
    }
}
