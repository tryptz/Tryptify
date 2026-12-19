package tf.monochrome.android.domain.model

import java.text.Normalizer

/** Exact normalized aliases, scoped provider IDs and explicitly delimited credits.
 * Never infer an identity from a substring. Preserve original display credits. */
internal object ArtistIdentity {
    private val marks = Regex("""\p{M}+""")
    private val punctuation = Regex("""[^\p{L}\p{N}]+""")
    private val xque = Regex("""^x ?que(?: special)?(?: remixes)?(?: vol(?:ume)? [0-9]+)?$""")
    private val initials = Regex("""^(?:[a-z] ){1,5}[a-z]$""")
    private val featured = Regex("""(?i)\s+(?:feat\.?|ft\.?|featuring)\s+""")
    private val aliases = mapOf("jay z" to "jayz", "weeknd" to "the weeknd",
        "snoop doggy dogg" to "snoop dogg", "mf doom" to "mfdoom")

    fun key(credit: String): String {
        val folded = Normalizer.normalize(credit.lowercase(), Normalizer.Form.NFD)
            .replace(marks, "").replace("&", " and ").replace(punctuation, " ").trim()
        return when {
            xque.matches(folded) -> "xque"
            initials.matches(folded) -> folded.replace(" ", "")
            folded.isEmpty() -> credit.trim()
            else -> aliases[folded] ?: folded
        }
    }
    fun same(a: String, b: String) = a.isNotBlank() && key(a) == key(b)
    fun credits(a: String, b: String) = same(a, b) || a.split(featured).any { same(it, b) }
    fun providerKey(t: UnifiedTrack) = t.artistId?.takeIf { it > 0 }?.let { t.sourceType to it }
}
