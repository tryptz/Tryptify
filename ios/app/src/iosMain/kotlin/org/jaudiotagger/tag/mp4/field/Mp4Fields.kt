package org.jaudiotagger.tag.mp4.field

import org.jaudiotagger.tag.TagTextField

/** A cover, its type told from its first bytes. */
class Mp4TagCoverField(internal val bytes: ByteArray)

/** A "----" atom. The app's reader names those itself, so none is ever made. */
abstract class Mp4TagReverseDnsField private constructor() : TagTextField {
    abstract val descriptor: String
}
