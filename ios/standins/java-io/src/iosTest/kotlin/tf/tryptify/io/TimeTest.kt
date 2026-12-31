package tf.tryptify.io

import java.text.DateFormat
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Currency
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import tf.tryptify.jvm.from

class TimeTest {
    /** iOS writes a no-break space before "PM" and in French numbers; which one it is changes with its data. */
    private fun plain(s: String) = s.replace('\u202F', ' ').replace('\u00A0', ' ')

    @Test
    fun daysAndMonths() {
        val d = LocalDate.of(2024, 2, 29)
        assertEquals(19782L, d.toEpochDay())
        assertEquals(d, LocalDate.ofEpochDay(19782))
        assertEquals(DayOfWeek.THURSDAY, d.dayOfWeek)
        assertEquals("2025-02-28", d.plusYears(1).toString())
        assertEquals("2024-03-31", LocalDate.of(2024, 5, 31).minusMonths(2).toString())
        assertEquals("2024-04-30", LocalDate.of(2024, 5, 31).minusMonths(1).toString())
        assertEquals(366L, ChronoUnit.DAYS.between(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 1, 1)))
        assertEquals(YearMonth.of(2024, 2), YearMonth.from(d))
        assertEquals("0001-01-01", LocalDate.of(1, 1, 1).toString())
        assertFailsWith<java.time.DateTimeException> { LocalDate.of(2023, 2, 29) }
        assertFailsWith<DateTimeParseException> { LocalDate.parse("2023-2-1") }
    }

    @Test
    fun instants() {
        assertEquals("2023-11-14T22:13:20Z", Instant.ofEpochMilli(1_700_000_000_000).toString())
        assertEquals("1969-12-31T23:59:59.999Z", Instant.ofEpochMilli(-1).toString())
        assertEquals(-1L, Instant.ofEpochMilli(-1).toEpochMilli())
        assertEquals(1_700_000_000_123, Instant.parse("2023-11-14T22:13:20.123+00:00").toEpochMilli())
        assertEquals(1_700_000_000_000, Instant.parse("2023-11-14T23:13:20+01:00").toEpochMilli())
        assertFailsWith<DateTimeParseException> { Instant.parse("2023-11-14") }
        assertTrue(Instant.now().isAfter(Instant.MIN))
        assertEquals(5000L, Date.from(Instant.ofEpochSecond(5)).time)
    }

    @Test
    fun aDaySkippedAtMidnightStartsLater() {
        val zone = ZoneId.of("America/Sao_Paulo")
        assertEquals("2018-11-04T01:00-02:00[America/Sao_Paulo]", LocalDate.of(2018, 11, 4).atStartOfDay(zone).toString())
        val paris = ZoneId.of("Europe/Paris")
        assertEquals("2024-03-31T03:30+02:00[Europe/Paris]", ZonedDateTime.of(LocalDateTime.of(2024, 3, 31, 2, 30), paris).toString())
        assertEquals("2024-10-27T02:30+02:00[Europe/Paris]", ZonedDateTime.of(LocalDateTime.of(2024, 10, 27, 2, 30), paris).toString())
        assertEquals(23, Instant.parse("2024-03-31T21:00:00Z").atZone(paris).hour)
    }

    @Test
    fun httpDates() {
        val z = ZonedDateTime.parse("Tue, 3 Jun 2008 11:05:30 GMT", DateTimeFormatter.RFC_1123_DATE_TIME)
        assertEquals(1_212_491_130L, z.toEpochSecond())
        assertEquals("Tue, 3 Jun 2008 11:05:30 GMT", z.format(DateTimeFormatter.RFC_1123_DATE_TIME))
        assertFailsWith<DateTimeParseException> { ZonedDateTime.parse("Mon, 3 Jun 2008 11:05:30 GMT", DateTimeFormatter.RFC_1123_DATE_TIME) }
    }

    @Test
    fun datesInALanguage() {
        val d = LocalDate.of(2026, 12, 31)
        assertEquals("Dec 31, 2026", d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.US)))
        assertEquals("31.12.2026", d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.GERMANY)))
        assertEquals("31 Dec", d.format(DateTimeFormatter.ofPattern("d MMM", Locale.US)))
        assertEquals("3:00 PM", plain(LocalTime.of(15, 0).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.US))))
        assertEquals("15:00", LocalTime.of(15, 0).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.GERMANY)))
        assertEquals("Monday", DayOfWeek.MONDAY.getDisplayName(TextStyle.FULL, Locale.US))
        assertEquals("Sun", DayOfWeek.SUNDAY.getDisplayName(TextStyle.SHORT, Locale.US))
        assertEquals("M", DayOfWeek.MONDAY.getDisplayName(TextStyle.NARROW, Locale.US))
        assertEquals("декабрь", Month.DECEMBER.getDisplayName(TextStyle.FULL_STANDALONE, Locale("ru")))
        assertFailsWith<java.time.DateTimeException> { d.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)) }
    }

    @Test
    fun oldDateFormats() {
        val f = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        assertEquals("20231114-221320", f.format(Date(1_700_000_000_000)))
        assertEquals(1_700_000_000_000, f.parse("20231114-221320").time)
        assertFailsWith<java.text.ParseException> { f.parse("x") }
        val medium = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.US)
        medium.timeZone = TimeZone.getTimeZone("UTC")
        assertEquals("Nov 14, 2023", medium.format(Date(1_700_000_000_000)))
    }

    @Test
    fun numbers() {
        assertEquals("1,234,567", NumberFormat.getIntegerInstance(Locale.US).format(1_234_567))
        assertEquals("1.234.567", NumberFormat.getIntegerInstance(Locale.GERMANY).format(1_234_567L))
        // Half goes to the even one, as in Java.
        assertEquals("2", NumberFormat.getIntegerInstance(Locale.US).format(2.5))
        assertEquals("42%", NumberFormat.getPercentInstance(Locale.US).format(0.42f))
        assertEquals("1.23", NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 2 }.format(1.234))
        assertEquals("$4.99", NumberFormat.getCurrencyInstance(Locale.US).apply { currency = Currency.getInstance("USD") }.format(4.99))
        val rate = DecimalFormat("0.##", DecimalFormatSymbols(Locale.US))
        assertEquals("1.25", rate.format(1.25f))
        assertEquals("1", rate.format(1.0))
        assertEquals("0.5", rate.format(0.5))
        assertEquals(12.5, NumberFormat.getNumberInstance(Locale.US).parse("12.5"))
    }
}
