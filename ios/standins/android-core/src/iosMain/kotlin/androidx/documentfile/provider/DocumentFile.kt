package androidx.documentfile.provider

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import tf.tryptify.android.Documents
import tf.tryptify.android.StoragePaths

/** A file or folder by its link, asked of the file itself each time, as Android's asks its provider. */
class DocumentFile private constructor(val parentFile: DocumentFile?, private var link: Uri, private var file: File, private val listable: Boolean) {
    val uri: Uri get() = link
    val name: String? get() = if (file.exists()) file.name else null
    val type: String? get() = if (file.isFile) Documents.mimeOf(file) else null
    val isDirectory: Boolean get() = file.isDirectory
    val isFile: Boolean get() = file.isFile
    fun exists(): Boolean = file.exists()
    fun length(): Long = file.length()
    fun lastModified(): Long = file.lastModified()
    fun canRead(): Boolean = file.canRead()
    fun canWrite(): Boolean = file.canWrite()
    fun isVirtual(): Boolean = false
    fun delete(): Boolean = file.exists() && Documents.delete(file)

    fun renameTo(displayName: String): Boolean {
        val new = Documents.rename(link, displayName) ?: return false
        link = new
        file = Documents.fileOf(new)
        return true
    }

    fun createFile(mimeType: String, displayName: String): DocumentFile? = made(mimeType, displayName)
    fun createDirectory(displayName: String): DocumentFile? = made(DocumentsContract.Document.MIME_TYPE_DIR, displayName)

    private fun made(mimeType: String, displayName: String): DocumentFile? {
        if (!listable) throw UnsupportedOperationException()
        val uri = Documents.create(link, mimeType, displayName) ?: return null
        return DocumentFile(this, uri, Documents.fileOf(uri), true)
    }

    fun listFiles(): Array<DocumentFile> {
        if (!listable) throw UnsupportedOperationException()
        return file.listFiles().orEmpty().mapNotNull { child ->
            val id = StoragePaths.documentId(child.path) ?: return@mapNotNull null
            DocumentFile(this, DocumentsContract.buildDocumentUriUsingTree(link, id), child, true)
        }.toTypedArray()
    }

    fun findFile(displayName: String): DocumentFile? = listFiles().firstOrNull { it.name == displayName }

    companion object {
        fun fromSingleUri(context: Context, singleUri: Uri): DocumentFile? =
            context.contentResolver.fileOf(singleUri)?.let { DocumentFile(null, singleUri, it, false) }

        /** The tree's own folder, or the one under it that a longer link names. */
        fun fromTreeUri(context: Context, treeUri: Uri): DocumentFile? {
            val id = runCatching { DocumentsContract.getDocumentId(treeUri) }.getOrElse { DocumentsContract.getTreeDocumentId(treeUri) }
            return DocumentFile(null, DocumentsContract.buildDocumentUriUsingTree(treeUri, id), Documents.fileOf(treeUri), true)
        }

        fun fromFile(file: File): DocumentFile = DocumentFile(null, Uri.fromFile(file), file, false)
        fun isDocumentUri(context: Context, uri: Uri?): Boolean = DocumentsContract.isDocumentUri(context, uri)
    }
}
