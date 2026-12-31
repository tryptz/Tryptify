package android.icu.util

import java.util.Locale

class ULocale private constructor(private val locale: Locale) {
    fun toLocale(): Locale = locale
    fun toLanguageTag(): String = locale.toLanguageTag()
    override fun equals(other: Any?): Boolean = other is ULocale && other.locale == locale
    override fun hashCode(): Int = locale.hashCode()
    override fun toString(): String = locale.toString()

    companion object {
        fun forLocale(locale: Locale): ULocale = ULocale(locale)
        fun forLanguageTag(tag: String): ULocale = ULocale(Locale.forLanguageTag(tag))
        fun getDefault(): ULocale = ULocale(Locale.getDefault())
    }
}
