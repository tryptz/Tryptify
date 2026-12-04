package tf.monochrome.android.data.local.tags

/**
 * "Artist - Title" or "Artist ~ Title" → (artist, title), or null.
 *
 * Only a *spaced* hyphen-minus or tilde counts. A spaced tilde is how a lot of
 * DJ and scene rips name files ("Banana Inc ~ Black Magic") and practically
 * never sits inside a title. En/em dashes (`–`, `—`) are routinely used inside
 * one ("Heroine — Pat B Remix"), so splitting on them would mangle good titles.
 */
internal fun splitArtistTitle(base: String): Pair<String, String>? {
    val sep = listOf(" - ", " ~ ")
        .mapNotNull { s -> base.indexOf(s).takeIf { it > 0 }?.let { it to s } }
        .minByOrNull { it.first } ?: return null
    val artist = base.substring(0, sep.first).trim()
    val title = base.substring(sep.first + sep.second.length).trim()
    return if (artist.isNotEmpty() && title.isNotEmpty()) artist to title else null
}
