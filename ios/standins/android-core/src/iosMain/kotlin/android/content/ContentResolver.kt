package android.content

import android.database.ContentObserver
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.Volatile
import platform.Foundation.NSLock
import tf.tryptify.android.Documents
import tf.tryptify.android.IosHost
import tf.tryptify.android.StoragePaths
import tf.tryptify.jvm.*
import tf.tryptify.res.Res

class UriPermission internal constructor(val uri: Uri, val persistedTime: Long) {
    val isReadPermission: Boolean get() = true
    val isWritePermission: Boolean get() = true
}

/**
 * Files by their links: the documents of Files ([Documents]), those the app
 * hands out itself ([FileProvider]), and what it saves to Music and Downloads
 * ([MediaStore]). iOS keeps no index of a phone's songs for apps to ask, so a
 * query of MediaStore finds only the file it names.
 */
class ContentResolver private constructor() {

    fun openInputStream(uri: Uri): InputStream? {
        if (uri.scheme == SCHEME_ANDROID_RESOURCE) return Res.drawableBytes(uri.lastPathSegment?.toIntOrNull() ?: throw missing(uri)).inputStream()
        val file = fileOf(uri) ?: throw missing(uri)
        Documents.fetch(file)
        return FileInputStream(file)
    }

    fun openOutputStream(uri: Uri): OutputStream? = openOutputStream(uri, "w")

    fun openOutputStream(uri: Uri, mode: String): OutputStream? {
        val file = fileOf(uri) ?: throw missing(uri)
        if (mode != "w" && mode != "wt" && mode != "wa" && mode != "rw" && mode != "rwt") throw IllegalArgumentException("Bad mode '$mode'")
        return FileOutputStream(file, mode == "wa")
    }

    fun openFileDescriptor(uri: Uri, mode: String): ParcelFileDescriptor? = openFileDescriptor(uri, mode, null)
    fun openFileDescriptor(uri: Uri, mode: String, cancellationSignal: CancellationSignal?): ParcelFileDescriptor? {
        val file = fileOf(uri) ?: throw missing(uri)
        if (mode.startsWith("r")) Documents.fetch(file)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    private fun missing(uri: Uri) = FileNotFoundException("No content provider: $uri")

    /** The file a link means, or null for a link of nobody's here. */
    internal fun fileOf(uri: Uri): File? = when (uri.scheme) {
        SCHEME_FILE -> uri.path?.let { File(it) }
        SCHEME_CONTENT -> when (uri.authority) {
            Documents.AUTHORITY -> Documents.fileOf(uri)
            MediaStore.AUTHORITY -> saved[uri]
            else -> FileProvider.fileOf(uri)
        }
        null -> uri.path?.takeIf { it.startsWith("/") }?.let { File(it) }
        else -> null
    }

    fun getType(uri: Uri): String? {
        if (uri.scheme != SCHEME_CONTENT) return null
        val file = try { fileOf(uri) } catch (e: Exception) { null } ?: return null
        return if (file.exists()) Documents.mimeOf(file) else null
    }

    fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? =
        query(uri, projection, selection, selectionArgs, sortOrder, null)

    fun query(uri: Uri, projection: Array<String>?, queryArgs: Bundle?, cancellationSignal: CancellationSignal?): Cursor? =
        query(uri, projection, null, null, null, cancellationSignal)

    fun query(
        uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?,
        cancellationSignal: CancellationSignal?,
    ): Cursor? {
        if (uri.scheme != SCHEME_CONTENT) return null
        if (uri.authority == MediaStore.AUTHORITY) return media(uri, projection, selection, selectionArgs)
        if (uri.authority != Documents.AUTHORITY) {
            val file = FileProvider.fileOf(uri) ?: return null
            val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            return MatrixCursor(columns).also { it.addRow(Array(columns.size) { i -> Documents.column(columns[i], file) }) }
        }
        val columns = projection ?: Documents.COLUMNS
        val cursor = MatrixCursor(columns)
        val file = Documents.fileOf(uri)
        val rows = if (uri.lastPathSegment == "children") {
            file.listFiles()?.toList() ?: throw FileNotFoundException("${file.name} cannot be listed")
        } else {
            if (!file.exists()) throw FileNotFoundException("Missing file for ${DocumentsContract.getDocumentId(uri)}")
            listOf(file)
        }
        for (row in rows) cursor.addRow(Array(columns.size) { Documents.column(columns[it], row) })
        return cursor
    }

    // --- MediaStore: Music, Download and the like under Documents

    /** Links handed out in this run, and the file each is. */
    @Volatile
    private var saved: Map<Uri, File> = emptyMap()
    private var given = 0L
    private val lock = NSLock()

    private fun give(collection: Uri, file: File): Uri = locked {
        saved.entries.firstOrNull { it.value == file }?.key ?: run {
            val uri = ContentUris.withAppendedId(collection, ++given)
            saved = saved + (uri to file)
            uri
        }
    }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun media(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?): Cursor {
        val columns = projection ?: arrayOf(MediaColumns._ID, MediaColumns.DATA, MediaColumns.DISPLAY_NAME, MediaColumns.SIZE, MediaColumns.MIME_TYPE)
        val cursor = MatrixCursor(columns)
        val one = saved[uri] ?: named(selection, args)
        if (one == null) {
            // Counted, not opened: these get no link of their own.
            under(uri, selection, args).forEach { add(cursor, columns, it, null) }
        } else if (one.isFile) {
            add(cursor, columns, one, if (uri in saved) uri else give(uri, one))
        }
        return cursor
    }

    private fun add(cursor: MatrixCursor, columns: Array<String>, found: File, link: Uri?) {
        cursor.addRow(Array(columns.size) {
            when (columns[it]) {
                MediaColumns._ID -> link?.lastPathSegment?.toLongOrNull()
                MediaColumns.DATA -> found.path
                MediaColumns.DATE_MODIFIED -> found.lastModified() / 1000
                MediaColumns.IS_PENDING -> 0
                MediaColumns.RELATIVE_PATH -> found.parent?.removePrefix(StoragePaths.PRIMARY + "/")?.plus("/")
                else -> Documents.column(columns[it], found)
            }
        })
    }

    /** The songs under one folder ("_data LIKE '/folder/%'"): how setup counts what a picked folder holds. */
    private fun under(uri: Uri, selection: String?, args: Array<String>?): List<File> {
        if (kindOf(uri) != "${MediaStore.AUTHORITY}/audio" || selection?.startsWith(MediaColumns.DATA + " LIKE ?") != true) return emptyList()
        val pattern = args?.singleOrNull()?.takeIf { it.endsWith("/%") } ?: return emptyList()
        val folder = File(pattern.removeSuffix("/%").replace(Regex("""\\([%_\\])"""), "$1"))
        return folder.walkTopDown().onEnter { it == folder || !it.isHidden }
            .filter { !it.isHidden && it.isFile && Documents.mimeOf(it).startsWith("audio/") }.toList()
    }

    /** The file a query asks for by folder, name and size: how the app looks whether it saved one already. */
    private fun named(selection: String?, args: Array<String>?): File? {
        val asked = selection?.split(" AND ")?.map { it.trim() } ?: return null
        if (args == null || asked.size != args.size || asked.any { !it.endsWith(" = ?") }) return null
        val values = asked.map { it.removeSuffix(" = ?") }.zip(args).toMap()
        val name = values[MediaColumns.DISPLAY_NAME] ?: return null
        val file = File(File(StoragePaths.PRIMARY, values[MediaColumns.RELATIVE_PATH] ?: return null), name)
        val size = values[MediaColumns.SIZE]
        return file.takeIf { it.isFile && (size == null || it.length().toString() == size) }
    }

    fun insert(uri: Uri, values: ContentValues?): Uri? {
        if (uri.authority != MediaStore.AUTHORITY) return null
        val kind = uri.pathSegments.getOrNull(1)
        val folder = File(StoragePaths.PRIMARY, values?.getAsString(MediaColumns.RELATIVE_PATH)?.trim('/') ?: when (kind) {
            "audio" -> "Music"
            "video" -> "Movies"
            "images" -> "Pictures"
            else -> "Download"
        })
        if (folder.path.split('/').any { it == ".." }) throw IllegalArgumentException("Invalid relative path")
        if (!folder.isDirectory && !folder.mkdirs()) return null
        val type = values?.getAsString(MediaColumns.MIME_TYPE) ?: "application/octet-stream"
        val (stem, ending) = Documents.splitName(type, Documents.safeName(values?.getAsString(MediaColumns.DISPLAY_NAME) ?: "file"))
        val file = Documents.free(folder, stem, ending)
        if (!file.createNewFile()) return null
        return give(uri, file).also { changed(it) }
    }

    fun update(uri: Uri, values: ContentValues?, where: String?, selectionArgs: Array<String>?): Int {
        val file = saved[uri] ?: return 0
        val name = values?.getAsString(MediaColumns.DISPLAY_NAME)
        if (name != null && name != file.name) {
            val new = File(file.parentFile, Documents.safeName(name))
            if (new.exists() || !file.renameTo(new)) return 0
            locked { saved = saved + (uri to new) }
        }
        changed(uri)
        return 1
    }

    fun delete(url: Uri, where: String?, selectionArgs: Array<String>?): Int {
        val file = saved[url] ?: return 0
        locked { saved = saved - url }
        val gone = file.delete()
        changed(url)
        return if (gone) 1 else 0
    }

    // --- Being let back into a picked place

    /** The folder or file picked opens again after a restart. */
    fun takePersistableUriPermission(uri: Uri, modeFlags: Int) {
        val file = fileOf(uri) ?: throw SecurityException("No persistable permission grants found for $uri")
        if (!StoragePaths.keep(uri.toString(), file.path)) throw SecurityException("No persistable permission grants found for $uri")
        if (file.path.startsWith(StoragePaths.PRIMARY)) own(uri, keep = true)
    }

    fun releasePersistableUriPermission(uri: Uri, modeFlags: Int) {
        val file = fileOf(uri) ?: return
        StoragePaths.letGo(uri.toString(), file.path)
        if (file.path.startsWith(StoragePaths.PRIMARY)) own(uri, keep = false)
    }

    val persistedUriPermissions: List<UriPermission>
        get() = (StoragePaths.kept() + ownKept()).map { UriPermission(Uri.parse(it), 0) }

    // The app's own folder needs no leave from iOS, but the app still asks later which links it kept.
    private val own get() = PreferenceFiles.open("tf.tryptify.kept_links")
    private fun ownKept(): Set<String> = own.getStringSet("links", null).orEmpty()
    private fun own(uri: Uri, keep: Boolean) {
        val now = ownKept()
        own.edit().putStringSet("links", if (keep) now + uri.toString() else now - uri.toString()).apply()
    }

    // --- Watching

    private class Watch(val uri: Uri, val under: Boolean, val observer: ContentObserver)

    @Volatile
    private var watches: List<Watch> = emptyList()
    private var listening = false

    /**
     * A change of the songs is told when the app comes back to the front:
     * that is when files may have been put in its folder, with Files or a
     * cable. A change the app makes itself is told at once.
     */
    fun registerContentObserver(uri: Uri, notifyForDescendants: Boolean, observer: ContentObserver) {
        locked { watches = watches + Watch(uri, notifyForDescendants, observer) }
        tf.tryptify.android.onMain {
            if (listening) return@onMain
            listening = true
            var left = 0L
            IosHost.onBackground { left = android.os.SystemClock.elapsedRealtime() }
            IosHost.onForeground {
                // Not for a look at another app: nobody copies a song in five seconds.
                if (left != 0L && android.os.SystemClock.elapsedRealtime() - left > 5_000) {
                    watches.filter { it.uri.authority == MediaStore.AUTHORITY }.forEach { it.observer.dispatchChange(false, it.uri) }
                }
            }
        }
    }

    fun unregisterContentObserver(observer: ContentObserver) = locked { watches = watches.filterNot { it.observer === observer } }

    fun notifyChange(uri: Uri, observer: ContentObserver?) = changed(uri, observer)
    fun notifyChange(uri: Uri, observer: ContentObserver?, flags: Int) = changed(uri, observer)

    private fun changed(uri: Uri, by: ContentObserver? = null) {
        for (watch in watches) {
            if (watch.observer === by && !by.deliverSelfNotifications()) continue
            if (watch.uri == uri || (watch.under && kindOf(uri) == kindOf(watch.uri))) watch.observer.dispatchChange(false, uri)
        }
    }

    /** "media/audio": the volume in between has more than one name for the same thing. */
    private fun kindOf(uri: Uri) = uri.authority + "/" + uri.pathSegments.getOrNull(1)

    companion object {
        const val SCHEME_CONTENT = "content"
        const val SCHEME_FILE = "file"
        const val SCHEME_ANDROID_RESOURCE = "android.resource"

        internal val shared = ContentResolver()
    }
}
