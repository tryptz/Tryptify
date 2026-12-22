package tf.monochrome.android.domain.usecase

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenreCatalogueTest {
    @Test fun dateWindowRequiresAReleasedDay() {
        val today = LocalDate.of(2026, 12, 22)
        assertTrue(recentRelease("2026-12-22T12:00:00Z", today))
        assertTrue(recentRelease(today.minusDays(90).toString(), today))
        for (date in listOf(null, "2026", "2026-11-31", "2026-12-23", today.minusDays(91).toString())) {
            assertFalse(recentRelease(date, today))
        }
    }

    @Test fun fullChartStillMakesRoomForNewAndRecommendedTracks() {
        val row = genreRow(listOf("A1", "A2", "A3", "A4"), listOf("B1"),
            listOf("C1"), listOf("C1", "D1"), 5, { it }, { it.take(1) })
        assertEquals(listOf("A1", "C1", "B1", "A2", "D1"), row)
    }

    @Test fun sparseRowsUseEveryUniqueRecording() {
        val tracks = listOf("A1", "A2", "A3", "A4")
        assertEquals(tracks, genreRow(emptyList(), tracks, emptyList(), emptyList(), 10, { it }, { "A" }))
        assertEquals(listOf("B1", "C1"), genreRow(emptyList(), emptyList(),
            listOf("B1"), listOf("C1", "B1"), 8, { it }, { it.take(1) }))
    }
}
