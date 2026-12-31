package java.util

/** Collects formatted text; the formatting itself is in tf.tryptify.jvm (Format.kt). */
class Formatter(private val out: StringBuilder, private val locale: Locale?) {
    constructor() : this(StringBuilder(), Locale.getDefault())
    constructor(locale: Locale?) : this(StringBuilder(), locale)
    constructor(out: StringBuilder) : this(out, Locale.getDefault())

    fun locale(): Locale? = locale
    fun out(): StringBuilder = out
    fun format(format: String, vararg args: Any?): Formatter = format(locale, format, *args)
    fun format(l: Locale?, format: String, vararg args: Any?): Formatter {
        out.append(tf.tryptify.jvm.formatJava(l, format, args))
        return this
    }
    fun close() = Unit
    override fun toString(): String = out.toString()
}
