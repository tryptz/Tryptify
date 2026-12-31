package java.time

import platform.Foundation.NSDate
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.systemTimeZone
import platform.Foundation.timeZoneWithName

/** A zone's rules, by iOS. */
internal class SystemZone private constructor(internal val zone: NSTimeZone) {
    val id: String get() = zone.name
    fun offsetAt(epochSecond: Long): Int =
        zone.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(epochSecond.toDouble())).toInt()

    companion object {
        fun current(): SystemZone = SystemZone(NSTimeZone.systemTimeZone)
        fun named(id: String): SystemZone? = NSTimeZone.timeZoneWithName(id)?.let { SystemZone(it) }
    }
}
