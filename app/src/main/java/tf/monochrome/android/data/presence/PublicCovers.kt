// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.data.presence

import kotlinx.coroutines.withTimeoutOrNull

/**
 * The public covers found for songs whose own cover is only on the phone,
 * by song, for the presence through the Discord app: each song is looked up
 * once a session, not on every pause and seek. A song with no match is
 * remembered as none, so it is not asked again; a lookup that ran out of
 * time is not remembered, and is tried again at the song's next update.
 */
internal class PublicCovers(
    private val lookup: suspend (title: String, artist: String, durationMs: Long) -> String?,
    private val timeoutMs: Long = LOOKUP_TIMEOUT_MS,
    private val capacity: Int = CAPACITY,
) {
    private val found = object : LinkedHashMap<String, Answer>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Answer>?) = size > capacity
    }

    private data class Answer(val url: String?)

    /** Only called from the presence's one command loop, so it needs no lock. */
    suspend fun coverFor(title: String, artist: String?, durationMs: Long): String? {
        if (title.isBlank()) return null
        val key = "$title\u0000${artist.orEmpty()}\u0000${durationMs / 1000}"
        found[key]?.let { return it.url }
        val answer = withTimeoutOrNull(timeoutMs) { Answer(lookup(title, artist.orEmpty(), durationMs)) }
            ?: return null
        found[key] = answer
        return answer.url
    }

    companion object {
        /** The longest a song's card waits for its cover; it goes without one after. */
        const val LOOKUP_TIMEOUT_MS = 5_000L
        const val CAPACITY = 200
    }
}
