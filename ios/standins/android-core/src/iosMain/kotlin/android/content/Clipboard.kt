package android.content

import android.net.Uri
import android.os.Parcelable
import platform.UIKit.UIPasteboard
import tf.tryptify.android.askMain

class ClipDescription(val label: CharSequence?, private val types: Array<String>) {
    val mimeTypeCount: Int get() = types.size
    fun getMimeType(index: Int): String = types[index]
    fun hasMimeType(mimeType: String): Boolean = mimeType in types

    companion object {
        const val MIMETYPE_TEXT_PLAIN = "text/plain"
        const val MIMETYPE_TEXT_HTML = "text/html"
        const val MIMETYPE_TEXT_URILIST = "text/uri-list"
    }
}

class ClipData(val description: ClipDescription, item: Item) : Parcelable {
    constructor(label: CharSequence?, mimeTypes: Array<String>, item: Item) : this(ClipDescription(label, mimeTypes), item)

    private val items = arrayListOf(item)
    val itemCount: Int get() = items.size
    fun getItemAt(index: Int): Item = items[index]
    fun addItem(item: Item) { items += item }

    class Item(val text: CharSequence?, val uri: Uri? = null) {
        constructor(uri: Uri) : this(null, uri)

        fun coerceToText(context: Context): CharSequence = text ?: uri?.toString() ?: ""
    }

    companion object {
        fun newPlainText(label: CharSequence?, text: CharSequence?): ClipData =
            ClipData(ClipDescription(label, arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)), Item(text))

        fun newRawUri(label: CharSequence?, uri: Uri): ClipData =
            ClipData(ClipDescription(label, arrayOf(ClipDescription.MIMETYPE_TEXT_URILIST)), Item(null, uri))

        fun newUri(resolver: ContentResolver?, label: CharSequence?, uri: Uri): ClipData = newRawUri(label, uri)
    }
}

/** iOS asks the listener before it hands over what another app copied. */
class ClipboardManager internal constructor() {
    val primaryClip: ClipData?
        get() = askMain { UIPasteboard.generalPasteboard.string }?.let { ClipData.newPlainText(null, it) }

    /** Asked without reading, so iOS shows nothing. */
    fun hasPrimaryClip(): Boolean = askMain { UIPasteboard.generalPasteboard.hasStrings }

    val primaryClipDescription: ClipDescription?
        get() = if (hasPrimaryClip()) ClipDescription(null, arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)) else null

    fun setPrimaryClip(clip: ClipData) {
        val text = (0 until clip.itemCount).joinToString("\n") {
            val item = clip.getItemAt(it)
            (item.text ?: item.uri?.toString() ?: "").toString()
        }
        askMain { UIPasteboard.generalPasteboard.string = text }
    }

    fun clearPrimaryClip() = askMain { UIPasteboard.generalPasteboard.items = emptyList<Any?>() }
}
