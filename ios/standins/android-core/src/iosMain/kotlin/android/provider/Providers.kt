package android.provider

import android.content.ContentResolver
import android.net.Uri
import java.io.FileNotFoundException
import tf.tryptify.android.Documents

interface BaseColumns {
    companion object {
        const val _ID = "_id"
        const val _COUNT = "_count"
    }
}

object OpenableColumns {
    const val DISPLAY_NAME = "_display_name"
    const val SIZE = "_size"
}

/** Files and folders by the links Android's own storage has for them: see [tf.tryptify.android.StoragePaths]. */
object DocumentsContract {
    const val EXTRA_INITIAL_URI = "android.provider.extra.INITIAL_URI"

    object Document {
        const val COLUMN_DOCUMENT_ID = "document_id"
        const val COLUMN_MIME_TYPE = "mime_type"
        const val COLUMN_DISPLAY_NAME = "_display_name"
        const val COLUMN_LAST_MODIFIED = "last_modified"
        const val COLUMN_FLAGS = "flags"
        const val COLUMN_SIZE = "_size"
        const val COLUMN_ICON = "icon"
        const val COLUMN_SUMMARY = "summary"
        const val MIME_TYPE_DIR = "vnd.android.document/directory"
        const val FLAG_SUPPORTS_WRITE = 2
        const val FLAG_SUPPORTS_DELETE = 4
        const val FLAG_DIR_SUPPORTS_CREATE = 8
        const val FLAG_SUPPORTS_RENAME = 64
    }

    // tree/<id>, tree/<id>/document/<id>, tree/<id>/document/<id>/children, document/<id>

    fun isTreeUri(uri: Uri): Boolean = uri.pathSegments.let { it.size >= 2 && it[0] == "tree" }

    fun isDocumentUri(context: android.content.Context, uri: Uri?): Boolean {
        val parts = uri?.pathSegments ?: return false
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != Documents.AUTHORITY) return false
        return (parts.size == 2 && parts[0] == "document") || (parts.size == 4 && parts[0] == "tree" && parts[2] == "document")
    }

    fun getTreeDocumentId(documentUri: Uri): String {
        val parts = documentUri.pathSegments
        if (parts.size >= 2 && parts[0] == "tree") return parts[1]
        throw IllegalArgumentException("Invalid URI: $documentUri")
    }

    fun getDocumentId(documentUri: Uri): String {
        val parts = documentUri.pathSegments
        if (parts.size >= 2 && parts[0] == "document") return parts[1]
        if (parts.size >= 4 && parts[0] == "tree" && parts[2] == "document") return parts[3]
        throw IllegalArgumentException("Invalid URI: $documentUri")
    }

    fun buildDocumentUri(authority: String, documentId: String): Uri =
        base(authority).appendPath("document").appendPath(documentId).build()

    fun buildTreeDocumentUri(authority: String, documentId: String): Uri =
        base(authority).appendPath("tree").appendPath(documentId).build()

    fun buildDocumentUriUsingTree(treeUri: Uri, documentId: String?): Uri =
        base(treeUri.authority).appendPath("tree").appendPath(getTreeDocumentId(treeUri))
            .appendPath("document").appendPath(requireNotNull(documentId) { "documentId" }).build()

    fun buildChildDocumentsUriUsingTree(treeUri: Uri, parentDocumentId: String): Uri =
        base(treeUri.authority).appendPath("tree").appendPath(getTreeDocumentId(treeUri))
            .appendPath("document").appendPath(parentDocumentId).appendPath("children").build()

    private fun base(authority: String?) = Uri.Builder().scheme("content").authority(authority)

    /** Null when it cannot be made. A name that is taken gets a number, as Android's does. */
    fun createDocument(content: ContentResolver, parentDocumentUri: Uri, mimeType: String, displayName: String): Uri? =
        Documents.create(parentDocumentUri, mimeType, displayName)

    fun renameDocument(content: ContentResolver, documentUri: Uri, displayName: String): Uri? = Documents.rename(documentUri, displayName)

    fun deleteDocument(content: ContentResolver, documentUri: Uri): Boolean {
        val file = Documents.fileOf(documentUri)
        if (!file.exists()) throw FileNotFoundException("Missing file for ${getDocumentId(documentUri)}")
        return Documents.delete(file)
    }
}

object MediaStore {
    const val AUTHORITY = "media"
    const val VOLUME_EXTERNAL = "external"
    const val VOLUME_EXTERNAL_PRIMARY = "external_primary"
    const val VOLUME_INTERNAL = "internal"
    const val UNKNOWN_STRING = "<unknown>"
    const val ACTION_IMAGE_CAPTURE = "android.media.action.IMAGE_CAPTURE"

    object MediaColumns {
        const val _ID = "_id"
        const val DATA = "_data"
        const val SIZE = "_size"
        const val DISPLAY_NAME = "_display_name"
        const val TITLE = "title"
        const val DATE_ADDED = "date_added"
        const val DATE_MODIFIED = "date_modified"
        const val MIME_TYPE = "mime_type"
        const val RELATIVE_PATH = "relative_path"
        const val IS_PENDING = "is_pending"
        const val DURATION = "duration"
        const val WIDTH = "width"
        const val HEIGHT = "height"
        const val VOLUME_NAME = "volume_name"
    }

    private fun collection(volume: String, kind: String): Uri = Uri.parse("content://$AUTHORITY/$volume/$kind")

    object Audio {
        object Media {
            const val _ID = "_id"
            const val DATA = "_data"
            const val SIZE = "_size"
            const val DISPLAY_NAME = "_display_name"
            const val TITLE = "title"
            const val ARTIST = "artist"
            const val ALBUM = "album"
            const val ALBUM_ID = "album_id"
            const val TRACK = "track"
            const val DATE_ADDED = "date_added"
            const val DATE_MODIFIED = "date_modified"
            const val MIME_TYPE = "mime_type"
            const val RELATIVE_PATH = "relative_path"
            const val IS_PENDING = "is_pending"
            const val DURATION = "duration"
            const val IS_MUSIC = "is_music"

            val EXTERNAL_CONTENT_URI: Uri = getContentUri(VOLUME_EXTERNAL)
            fun getContentUri(volumeName: String): Uri = collection(volumeName, "audio/media")
        }
    }

    object Video {
        object Media {
            const val _ID = "_id"
            const val DATA = "_data"
            const val SIZE = "_size"
            const val DISPLAY_NAME = "_display_name"
            const val TITLE = "title"
            const val DATE_ADDED = "date_added"
            const val DATE_MODIFIED = "date_modified"
            const val MIME_TYPE = "mime_type"
            const val RELATIVE_PATH = "relative_path"
            const val IS_PENDING = "is_pending"
            const val DURATION = "duration"

            val EXTERNAL_CONTENT_URI: Uri = getContentUri(VOLUME_EXTERNAL)
            fun getContentUri(volumeName: String): Uri = collection(volumeName, "video/media")
        }
    }

    object Images {
        object Media {
            const val _ID = "_id"
            const val DATA = "_data"
            const val SIZE = "_size"
            const val DISPLAY_NAME = "_display_name"
            const val DATE_ADDED = "date_added"
            const val DATE_MODIFIED = "date_modified"
            const val MIME_TYPE = "mime_type"
            const val RELATIVE_PATH = "relative_path"
            const val IS_PENDING = "is_pending"

            val EXTERNAL_CONTENT_URI: Uri = getContentUri(VOLUME_EXTERNAL)
            fun getContentUri(volumeName: String): Uri = collection(volumeName, "images/media")
        }
    }

    object Downloads {
        const val _ID = "_id"
        const val DATA = "_data"
        const val SIZE = "_size"
        const val DISPLAY_NAME = "_display_name"
        const val MIME_TYPE = "mime_type"
        const val RELATIVE_PATH = "relative_path"
        const val IS_PENDING = "is_pending"
        const val DATE_MODIFIED = "date_modified"

        val EXTERNAL_CONTENT_URI: Uri = getContentUri(VOLUME_EXTERNAL)
        fun getContentUri(volumeName: String): Uri = collection(volumeName, "downloads")
    }

    object Files {
        fun getContentUri(volumeName: String): Uri = collection(volumeName, "file")
    }
}

object Settings {
    const val ACTION_SETTINGS = "android.settings.SETTINGS"
    const val ACTION_APPLICATION_DETAILS_SETTINGS = "android.settings.APPLICATION_DETAILS_SETTINGS"
    const val ACTION_APP_NOTIFICATION_SETTINGS = "android.settings.APP_NOTIFICATION_SETTINGS"
    const val ACTION_APP_LOCALE_SETTINGS = "android.settings.APP_LOCALE_SETTINGS"
    const val EXTRA_APP_PACKAGE = "android.provider.extra.APP_PACKAGE"

    object Global {
        const val DEVICE_NAME = "device_name"
        const val ANIMATOR_DURATION_SCALE = "animator_duration_scale"

        fun getString(resolver: ContentResolver, name: String): String? = when (name) {
            DEVICE_NAME -> tf.tryptify.android.askMain { platform.UIKit.UIDevice.currentDevice.name }
            else -> null
        }

        /** Reduce Motion, in iOS's settings, is Android's animations off. */
        fun getFloat(resolver: ContentResolver, name: String, def: Float): Float = when (name) {
            ANIMATOR_DURATION_SCALE ->
                if (tf.tryptify.android.askMain { platform.UIKit.UIAccessibilityIsReduceMotionEnabled() }) 0f else def
            else -> def
        }

        fun getInt(resolver: ContentResolver, name: String, def: Int): Int = def
    }

    object Secure {
        const val ANDROID_ID = "android_id"

        /** The same for this app on this phone until it is removed from it. */
        fun getString(resolver: ContentResolver, name: String): String? = when (name) {
            ANDROID_ID -> tf.tryptify.android.askMain { platform.UIKit.UIDevice.currentDevice.identifierForVendor?.UUIDString }
            else -> null
        }

        fun getInt(resolver: ContentResolver, name: String, def: Int): Int = def
    }

    object System {
        fun getInt(resolver: ContentResolver, name: String, def: Int): Int = def
        fun getString(resolver: ContentResolver, name: String): String? = null
    }
}
