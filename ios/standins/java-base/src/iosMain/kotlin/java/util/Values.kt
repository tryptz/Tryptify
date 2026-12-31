package java.util

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.NSUUID
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterCurrencyStyle
import platform.Foundation.abbreviation
import platform.Foundation.daylightSavingTimeOffset
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.localizedName
import platform.Foundation.localizedStringForCurrencyCode
import platform.Foundation.NSTimeZoneNameStyle
import platform.Foundation.timeZoneWithName

/** A moment, in milliseconds since 1970. [Companion.from] an Instant is in java-io, beside java.time. */
open class Date(open var time: Long) : Comparable<Date> {
    constructor() : this(java.lang.System.currentTimeMillis())

    fun before(date: Date): Boolean = time < date.time
    fun after(date: Date): Boolean = time > date.time
    override fun compareTo(other: Date): Int = time.compareTo(other.time)
    override fun equals(other: Any?): Boolean = other is Date && other.time == time
    override fun hashCode(): Int = time.toInt() xor (time ushr 32).toInt()

    override fun toString(): String {
        val formatter = NSDateFormatter()
        formatter.locale = Locale.ROOT.nsLocale
        formatter.dateFormat = "EEE MMM dd HH:mm:ss zzz yyyy"
        return formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(time / 1000.0))
    }

    companion object
}

class TimeZone internal constructor(val nsTimeZone: NSTimeZone) {
    val ID: String get() = nsTimeZone.name
    val id: String get() = nsTimeZone.name

    /** Milliseconds to add to UTC at [date], summer time included. */
    fun getOffset(date: Long): Int =
        nsTimeZone.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(date / 1000.0)).toInt() * 1000
    val rawOffset: Int
        get() = getOffset(java.lang.System.currentTimeMillis()) - (nsTimeZone.daylightSavingTimeOffset * 1000).toInt()
    val displayName: String
        get() = nsTimeZone.localizedName(NSTimeZoneNameStyle.NSTimeZoneNameStyleStandard, Locale.getDefault().nsLocale) ?: ID

    override fun equals(other: Any?): Boolean = other is TimeZone && other.ID == ID
    override fun hashCode(): Int = ID.hashCode()

    companion object {
        fun getDefault(): TimeZone = TimeZone(NSTimeZone.localTimeZone)

        /** GMT for a name nobody knows, as in Java. */
        fun getTimeZone(ID: String): TimeZone =
            TimeZone(NSTimeZone.timeZoneWithName(ID) ?: NSTimeZone.timeZoneWithName("GMT") ?: NSTimeZone.localTimeZone)
    }
}

class Currency private constructor(val currencyCode: String) {
    val symbol: String get() = getSymbol(Locale.getDefault())
    fun getSymbol(locale: Locale): String {
        val formatter = NSNumberFormatter()
        formatter.locale = locale.nsLocale
        formatter.numberStyle = NSNumberFormatterCurrencyStyle
        formatter.currencyCode = currencyCode
        return formatter.currencySymbol
    }
    val displayName: String get() = Locale.getDefault().nsLocale.localizedStringForCurrencyCode(currencyCode) ?: currencyCode
    val defaultFractionDigits: Int
        get() {
            val formatter = NSNumberFormatter()
            formatter.locale = Locale.ROOT.nsLocale
            formatter.numberStyle = NSNumberFormatterCurrencyStyle
            formatter.currencyCode = currencyCode
            return formatter.maximumFractionDigits.toInt()
        }

    override fun toString(): String = currencyCode
    override fun equals(other: Any?): Boolean = other is Currency && other.currencyCode == currencyCode
    override fun hashCode(): Int = currencyCode.hashCode()

    companion object {
        fun getInstance(currencyCode: String): Currency {
            require(currencyCode.length == 3 && currencyCode.all { it in 'A'..'Z' }) { "not a currency: $currencyCode" }
            return Currency(currencyCode)
        }
    }
}

class UUID(val mostSignificantBits: Long, val leastSignificantBits: Long) : Comparable<UUID> {
    fun version(): Int = ((mostSignificantBits shr 12) and 0xF).toInt()

    override fun toString(): String {
        val high = mostSignificantBits.toULong().toString(16).padStart(16, '0')
        val low = leastSignificantBits.toULong().toString(16).padStart(16, '0')
        return "${high.substring(0, 8)}-${high.substring(8, 12)}-${high.substring(12)}-${low.substring(0, 4)}-${low.substring(4)}"
    }

    override fun equals(other: Any?): Boolean =
        other is UUID && other.mostSignificantBits == mostSignificantBits && other.leastSignificantBits == leastSignificantBits
    override fun hashCode(): Int = (mostSignificantBits xor leastSignificantBits).let { (it shr 32).toInt() xor it.toInt() }
    override fun compareTo(other: UUID): Int = compareValuesBy(this, other, { it.mostSignificantBits }, { it.leastSignificantBits })

    companion object {
        fun randomUUID(): UUID = fromString(NSUUID().UUIDString)

        fun fromString(name: String): UUID {
            val parts = name.split('-')
            require(parts.size == 5 && parts.all { it.isNotEmpty() && it.length <= 16 }) { "Invalid UUID string: $name" }
            fun part(i: Int): Long = parts[i].toULongOrNull(16)?.toLong() ?: throw IllegalArgumentException("Invalid UUID string: $name")
            val high = ((part(0) and 0xFFFFFFFFL) shl 32) or ((part(1) and 0xFFFF) shl 16) or (part(2) and 0xFFFF)
            val low = ((part(3) and 0xFFFF) shl 48) or (part(4) and 0xFFFFFFFFFFFFL)
            return UUID(high, low)
        }
    }
}
