package tf.tryptify.res

/**
 * One language's words, from the file generate.py writes: a line with a
 * fingerprint of the names, the strings in R's order with a NUL between, a
 * 2, and the plurals likewise, each its six forms with a 1 between.
 */
internal class StringTable(private val strings: List<String>, private val plurals: List<List<String>>) {
    fun string(index: Int): String? = strings.getOrNull(index)

    fun plural(index: Int, quantity: Quantity): String? {
        val forms = plurals.getOrNull(index) ?: return null
        // A form the language does not write is empty in the file.
        return forms[quantity.ordinal].ifEmpty { forms[Quantity.OTHER.ordinal] }
    }

    companion object {
        fun parse(text: String, fingerprint: String, name: String): StringTable {
            val header = text.indexOf('\n')
            // R's numbers are places in this list. A file from other names
            // would show wrong words everywhere, so it is refused instead.
            check(header > 0 && text.substring(0, header) == "tryptify-strings $fingerprint") {
                "$name is not from the same build as the app"
            }
            val middle = text.indexOf('\u0002', header)
            check(middle > 0) { "$name is cut short" }
            return StringTable(
                text.substring(header + 1, middle).split('\u0000'),
                text.substring(middle + 1).split('\u0000').map { it.split('\u0001') },
            )
        }
    }
}
