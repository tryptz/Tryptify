package java.text

import platform.Foundation.NSString
import platform.Foundation.decomposedStringWithCanonicalMapping
import platform.Foundation.decomposedStringWithCompatibilityMapping
import platform.Foundation.precomposedStringWithCanonicalMapping
import platform.Foundation.precomposedStringWithCompatibilityMapping

object Normalizer {
    enum class Form { NFD, NFC, NFKD, NFKC }

    @Suppress("CAST_NEVER_SUCCEEDS")
    fun normalize(src: CharSequence, form: Form): String {
        val text = src.toString()
        // ASCII is the same in all four, and is nearly every title there is.
        if (text.all { it.code < 0x80 }) return text
        val ns = text as NSString
        return when (form) {
            Form.NFD -> ns.decomposedStringWithCanonicalMapping
            Form.NFC -> ns.precomposedStringWithCanonicalMapping
            Form.NFKD -> ns.decomposedStringWithCompatibilityMapping
            Form.NFKC -> ns.precomposedStringWithCompatibilityMapping
        }
    }

    fun isNormalized(src: CharSequence, form: Form): Boolean = normalize(src, form) == src.toString()
}
