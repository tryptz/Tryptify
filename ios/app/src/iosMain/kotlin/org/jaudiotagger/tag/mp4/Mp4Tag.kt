package org.jaudiotagger.tag.mp4

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.mp4.field.Mp4TagCoverField
import tf.tryptify.tags.Mp4Items

enum class Mp4FieldKey(internal val atom: String) { ARTWORK("covr") }

/** iTunes' own list of items. What is set here goes into the file at AudioFile.commit(). */
class Mp4Tag internal constructor(
    read: List<Pair<String, String>>, cover: ByteArray?, internal val items: Mp4Items,
) : Tag(read, cover, items.has("covr")) {
    fun hasField(mp4FieldKey: Mp4FieldKey): Boolean = items.has(mp4FieldKey.atom)

    override fun setField(genericKey: FieldKey, value: String) {
        items.set(genericKey, value)
        keep(genericKey.names.first(), value)
    }

    fun setField(field: Mp4TagCoverField) = items.setCover(field.bytes)
}
