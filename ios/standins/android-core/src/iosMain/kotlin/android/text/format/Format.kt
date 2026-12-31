package android.text.format

import android.content.Context
import java.util.Locale
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.currentLocale

/** A size as Android writes it: thousands, not 1024s, and a point more precise the smaller the number. */
object Formatter {
    fun formatFileSize(context: Context?, sizeBytes: Long): String = write(sizeBytes, shorter = false, Locale.getDefault())
    fun formatShortFileSize(context: Context?, sizeBytes: Long): String = write(sizeBytes, shorter = true, Locale.getDefault())

    internal fun write(sizeBytes: Long, shorter: Boolean, locale: Locale): String {
        val negative = sizeBytes < 0
        var value = if (negative) -sizeBytes.toDouble() else sizeBytes.toDouble()
        var unit = 0
        // Past 900 the next unit is shorter to read: "0.90 MB", not "901 kB".
        while (value > 900 && unit < 5) {
            value /= 1000
            unit++
        }
        val digits = when {
            unit == 0 || value >= 100 -> 0
            value < 1 -> 2
            value < 10 -> if (shorter) 1 else 2
            else -> if (shorter) 0 else 2
        }
        val number = java.util.Formatter(locale).format("%.${digits}f", if (negative) -value else value).toString()
        val units = if (locale.language == "fr") FRENCH else UNITS
        return "$number ${units[unit]}"
    }

    private val UNITS = arrayOf("B", "kB", "MB", "GB", "TB", "PB")
    private val FRENCH = arrayOf("o", "ko", "Mo", "Go", "To", "Po")
}

object DateFormat {
    /** The order and the marks [locale] writes a skeleton's parts in: "MMMd" is "MMM d", "d MMM" or "M月d日". */
    fun getBestDateTimePattern(locale: Locale, skeleton: String): String =
        NSDateFormatter.dateFormatFromTemplate(skeleton, 0u, NSLocale(localeIdentifier = locale.toLanguageTag())) ?: skeleton

    /** As the listener set the phone. */
    fun is24HourFormat(context: Context): Boolean =
        NSDateFormatter.dateFormatFromTemplate("j", 0u, NSLocale.currentLocale)?.contains('a') != true
}

object DateUtils {
    const val SECOND_IN_MILLIS = 1000L
    const val MINUTE_IN_MILLIS = 60 * SECOND_IN_MILLIS
    const val HOUR_IN_MILLIS = 60 * MINUTE_IN_MILLIS
    const val DAY_IN_MILLIS = 24 * HOUR_IN_MILLIS
    const val WEEK_IN_MILLIS = 7 * DAY_IN_MILLIS

    /** "3:07", "1:02:03". */
    fun formatElapsedTime(elapsedSeconds: Long): String {
        val hours = elapsedSeconds / 3600
        val minutes = elapsedSeconds % 3600 / 60
        val seconds = (elapsedSeconds % 60).toString().padStart(2, '0')
        return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$seconds" else "${minutes.toString().padStart(2, '0')}:$seconds"
    }
}
