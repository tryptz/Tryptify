package org.jaudiotagger.tag.id3

import org.jaudiotagger.tag.TagField

/** ID3's frames as jaudiotagger has them. The app's reader names every field itself, so none is ever made. */
abstract class AbstractID3v2Frame private constructor() : TagField {
    abstract val body: Any?
}
