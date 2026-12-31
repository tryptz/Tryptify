package tf.tryptify.android

import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSError
import platform.Foundation.NSFileCoordinator
import platform.Foundation.NSURL
import tf.tryptify.jvm.FilePaths
import tf.tryptify.jvm.deleteRecursively

/** Android's storage provider: the documents of Documents and of the places picked in Files. */
internal object Documents {
    const val AUTHORITY = "com.android.externalstorage.documents"

    /** The link to a file or folder by the app's name for it ([StoragePaths]). Null for a path of neither. */
    fun uriOf(virtualPath: String): Uri? =
        StoragePaths.documentId(virtualPath)?.let { DocumentsContract.buildDocumentUri(AUTHORITY, it) }

    fun treeOf(virtualPath: String): Uri? =
        StoragePaths.documentId(virtualPath)?.let { DocumentsContract.buildTreeDocumentUri(AUTHORITY, it) }

    /** The file a document link means; a tree's link alone is its own folder. */
    fun fileOf(uri: Uri): File {
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrElse { DocumentsContract.getTreeDocumentId(uri) }
        if (id.split('/').any { it == ".." }) throw FileNotFoundException("Bad document: $id")
        return File(StoragePaths.pathOf(id))
    }

    /** A link of the same kind as [near] (under its tree, or bare) to another file. */
    private fun link(near: Uri, file: File): Uri? {
        val id = StoragePaths.documentId(file.path) ?: return null
        return if (DocumentsContract.isTreeUri(near)) DocumentsContract.buildDocumentUriUsingTree(near, id)
        else DocumentsContract.buildDocumentUri(AUTHORITY, id)
    }

    fun create(parent: Uri, mimeType: String, displayName: String): Uri? {
        val folder = fileOf(parent)
        if (!folder.isDirectory) return null
        val name = safeName(displayName)
        if (mimeType == Document.MIME_TYPE_DIR) {
            val made = free(folder, name, "")
            return if (made.mkdir()) link(parent, made) else null
        }
        val (stem, ending) = splitName(mimeType, name)
        val made = free(folder, stem, ending)
        return try {
            if (made.createNewFile()) link(parent, made) else null
        } catch (e: IOException) {
            null
        }
    }

    fun rename(uri: Uri, displayName: String): Uri? {
        val old = fileOf(uri)
        val new = File(old.parentFile, safeName(displayName))
        if (new.exists() || !old.renameTo(new)) return null
        return link(uri, new)
    }

    fun delete(file: File): Boolean = if (file.isDirectory) file.deleteRecursively() else file.delete()

    /** Characters a file's name cannot have become "_", as in Android's FileUtils. */
    fun safeName(name: String): String {
        if (name.isEmpty() || name == "." || name == "..") return "(invalid)"
        val clean = buildString { for (c in name) append(if (c.code < 0x20 || c == '/' || c == ':' || c.code == 0x7F) '_' else c) }
        // 255 bytes is the most a name may be; the ending is kept.
        if (clean.encodeToByteArray().size <= 255) return clean
        val ending = clean.substringAfterLast('.', "").let { if (it.isEmpty() || it.length > 10) "" else ".$it" }
        var stem = clean.removeSuffix(ending)
        while ((stem + ending).encodeToByteArray().size > 255) stem = stem.dropLast(if (stem.last().isLowSurrogate()) 2 else 1)
        return stem + ending
    }

    /**
     * Android's FileUtils.splitFileName: the ending in the name is kept when
     * it is one of [mimeType]'s; otherwise that type's own is added. An
     * unknown type (octet-stream) adds none.
     */
    fun splitName(mimeType: String, displayName: String): Pair<String, String> {
        val dot = displayName.lastIndexOf('.')
        val stem = if (dot >= 0) displayName.substring(0, dot) else displayName
        val ending = if (dot >= 0) displayName.substring(dot + 1) else null
        val types = MimeTypeMap.getSingleton()
        if (mimeType == "application/octet-stream") return if (ending != null) stem to ".$ending" else displayName to ""
        val typeOfEnding = ending?.let { types.getMimeTypeFromExtension(it.lowercase()) }
        val endingOfType = types.getExtensionFromMimeType(mimeType)
        return if (mimeType.equals(typeOfEnding, ignoreCase = true) || (ending != null && ending.equals(endingOfType, ignoreCase = true))) {
            stem to ".$ending"
        } else {
            displayName to if (endingOfType == null) "" else ".$endingOfType"
        }
    }

    /** "name", "name (1)", "name (2)"... : the first that is not there. */
    fun free(folder: File, stem: String, ending: String): File {
        var file = File(folder, stem + ending)
        var n = 0
        while (file.exists()) {
            if (++n > 1000) throw IOException("Failed to create unique file")
            file = File(folder, "$stem ($n)$ending")
        }
        return file
    }

    fun mimeOf(file: File): String =
        if (file.isDirectory) Document.MIME_TYPE_DIR else MimeTypeMap.typeOfName(file.name) ?: "application/octet-stream"

    val COLUMNS = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE,
    )

    fun column(name: String, file: File): Any? = when (name) {
        Document.COLUMN_DOCUMENT_ID -> StoragePaths.documentId(file.path)
        Document.COLUMN_MIME_TYPE -> mimeOf(file)
        Document.COLUMN_DISPLAY_NAME -> file.name
        Document.COLUMN_LAST_MODIFIED -> file.lastModified()
        Document.COLUMN_SIZE -> if (file.isDirectory) null else file.length()
        Document.COLUMN_FLAGS ->
            if (file.isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
            else Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        else -> null
    }

    /**
     * A file in iCloud Drive or another app's store may not be on the phone
     * yet. Asking iOS for it brings it; this waits until it is here.
     */
    fun fetch(file: File) {
        if (file.path.startsWith(StoragePaths.PRIMARY) || !file.path.startsWith("/storage/")) return
        val url = NSURL.fileURLWithPath(FilePaths.real(file.path))
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            NSFileCoordinator(filePresenter = null).coordinateReadingItemAtURL(url, 0u, error.ptr) { _ -> }
            error.value?.let { throw FileNotFoundException("${file.name}: ${it.localizedDescription}") }
        }
    }
}
