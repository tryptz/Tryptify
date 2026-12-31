package org.jaudiotagger.tag.flac

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag

/** A picture block's insides (FLAC format, METADATA_BLOCK_PICTURE). */
class MetadataBlockDataPicture internal constructor(internal val bytes: ByteArray)

/** Vorbis comments and pictures. What is set here goes into the file at AudioFile.commit(). */
class FlacTag internal constructor(
    comments: List<Pair<String, String>>,
    internal val vendor: String,
    pictures: List<ByteArray>,
    cover: ByteArray?,
) : Tag(comments, cover, pictures.isNotEmpty()) {
    private val held = pictures.mapTo(ArrayList()) { MetadataBlockDataPicture(it) }
    val images: List<MetadataBlockDataPicture> get() = held

    override fun setField(genericKey: FieldKey, value: String) = setField(genericKey.names.first(), value)

    fun setField(vorbisFieldKey: String, value: String) = keep(vorbisFieldKey.uppercase(), value)
    fun setField(picture: MetadataBlockDataPicture) { held += picture }

    fun createArtworkField(
        imageData: ByteArray, pictureType: Int, mimeType: String, description: String,
        width: Int, height: Int, colourDepth: Int, indexedColouredCount: Int,
    ): MetadataBlockDataPicture {
        val mime = mimeType.encodeToByteArray()
        val words = description.encodeToByteArray()
        val out = ByteArray(32 + mime.size + words.size + imageData.size)
        var at = 0
        fun number(n: Int) { for (shift in intArrayOf(24, 16, 8, 0)) out[at++] = (n ushr shift).toByte() }
        fun bytes(b: ByteArray) { number(b.size); b.copyInto(out, at); at += b.size }
        number(pictureType)
        bytes(mime)
        bytes(words)
        number(width)
        number(height)
        number(colourDepth)
        number(indexedColouredCount)
        bytes(imageData)
        return MetadataBlockDataPicture(out)
    }
}
