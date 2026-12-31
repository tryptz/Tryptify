package tf.tryptify.android

import android.app.ApplicationHost
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import java.io.File
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIPresentationController
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIViewController
import platform.UIKit.presentationController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.UniformTypeIdentifiers.UTTypeFolder
import platform.UniformTypeIdentifiers.UTTypeImage
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.UniformTypeIdentifiers.UTTypeMovie
import platform.UniformTypeIdentifiers.UTTypeText
import platform.darwin.NSObject

/**
 * Files' own pickers and Photos'. Each answers once, on the main thread,
 * with links the app can open at once; null or empty when nothing was picked.
 */
internal object Pickers {
    /** UIKit does not hold a delegate: these are held until they have answered. */
    private val open = HashSet<NSObject>()

    fun documents(mimeTypes: List<String>, many: Boolean, then: (List<Uri>) -> Unit) = onMain {
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = typesOf(mimeTypes), asCopy = false)
        picker.allowsMultipleSelection = many
        show(picker) { urls -> then(urls.mapNotNull { Documents.uriOf(StoragePaths.adopt(it, isFolder = false)) }) }
    }

    fun folder(then: (Uri?) -> Unit) = onMain {
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeFolder), asCopy = false)
        show(picker) { urls -> then(urls.firstOrNull()?.let { Documents.treeOf(StoragePaths.adopt(it, isFolder = true)) }) }
    }

    /**
     * Where to save, and under what name. An empty file is put there first,
     * as on Android: the link to it is what the app then writes to.
     */
    fun create(mimeType: String, name: String, then: (Uri?) -> Unit) = onMain {
        val (stem, ending) = Documents.splitName(mimeType, Documents.safeName(name))
        val folder = NSTemporaryDirectory() + "save-" + NSUUID().UUIDString
        val path = "$folder/$stem$ending"
        val files = NSFileManager.defaultManager
        files.createDirectoryAtPath(folder, true, null, null)
        if (!files.createFileAtPath(path, null, null)) {
            Log.w("Pickers", "no room for a new file")
            return@onMain then(null)
        }
        // Moved, not copied: iOS then lets the app write to it where it went.
        val picker = UIDocumentPickerViewController(forExportingURLs = listOf(NSURL.fileURLWithPath(path)), asCopy = false)
        picker.shouldShowFileExtensions = true
        show(picker) { urls ->
            files.removeItemAtPath(folder, null)
            then(urls.firstOrNull()?.let { Documents.uriOf(StoragePaths.adopt(it, isFolder = false)) })
        }
    }

    private fun show(picker: UIDocumentPickerViewController, then: (List<NSURL>) -> Unit) {
        val delegate = DocumentsPicked(then)
        open += delegate
        picker.delegate = delegate
        present(picker) { delegate.answer(emptyList()) }
    }

    private fun present(picker: UIViewController, failed: () -> Unit) {
        val top = topController()
        ApplicationHost.covered()
        if (top == null) {
            Log.w("Pickers", "nothing to show the picker over")
            return failed()
        }
        top.presentViewController(picker, true, null)
    }

    private class DocumentsPicked(private val then: (List<NSURL>) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
        private var answered = false

        fun answer(urls: List<NSURL>) {
            if (answered) return
            answered = true
            open -= this
            // The answer first, then "in front again": Android's order too.
            then(urls)
            ApplicationHost.uncovered()
        }

        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) =
            answer(didPickDocumentsAtURLs.filterIsInstance<NSURL>())

        override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = answer(emptyList())
    }

    /** Photos' picker runs outside the app: no leave to read the library is needed. */
    fun media(images: Boolean, videos: Boolean, limit: Int, then: (List<Uri>) -> Unit) = onMain {
        val configuration = PHPickerConfiguration()
        configuration.selectionLimit = limit.toLong()
        configuration.filter = when {
            images && videos -> PHPickerFilter.anyFilterMatchingSubfilters(listOf(PHPickerFilter.imagesFilter, PHPickerFilter.videosFilter))
            videos -> PHPickerFilter.videosFilter
            else -> PHPickerFilter.imagesFilter
        }
        val picker = PHPickerViewController(configuration = configuration)
        val delegate = MediaPicked(then)
        open += delegate
        picker.delegate = delegate
        picker.presentationController?.delegate = delegate
        present(picker) { delegate.answer(emptyList()) }
    }

    private class MediaPicked(private val then: (List<Uri>) -> Unit) :
        NSObject(), PHPickerViewControllerDelegateProtocol, UIAdaptivePresentationControllerDelegateProtocol {
        private var answered = false

        fun answer(uris: List<Uri>) {
            if (answered) return
            answered = true
            open -= this
            then(uris)
            ApplicationHost.uncovered()
        }

        override fun presentationControllerDidDismiss(presentationController: UIPresentationController) = answer(emptyList())

        override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
            picker.dismissViewControllerAnimated(true, null)
            val results = didFinishPicking.filterIsInstance<PHPickerResult>()
            val copies = arrayOfNulls<Uri>(results.size)
            var left = results.size
            if (left == 0) return answer(emptyList())
            results.forEachIndexed { index, result ->
                val provider = result.itemProvider
                val type = listOf(UTTypeMovie, UTTypeImage).firstOrNull { provider.hasItemConformingToTypeIdentifier(it.identifier) } ?: UTTypeImage
                provider.loadFileRepresentationForTypeIdentifier(type.identifier) { url, error ->
                    // The file is iOS's and goes when this returns, so it is copied here.
                    val copy = url?.path?.let { keep(it) }
                    if (copy == null) Log.w("Pickers", "the picture did not come: ${error?.localizedDescription}")
                    onMain {
                        copies[index] = copy
                        if (--left == 0) answer(copies.filterNotNull())
                    }
                }
            }
        }

        private fun keep(path: String): Uri? {
            val folder = File(AppContext.current.cacheDir, "picked").also { it.mkdirs() }
            val target = File(folder, NSUUID().UUIDString + "." + path.substringAfterLast('.', "jpg"))
            return if (NSFileManager.defaultManager.copyItemAtPath(path, tf.tryptify.jvm.FilePaths.real(target.path), null)) Uri.fromFile(target) else null
        }
    }

    /** iOS's types for Android's. An unknown one, or "any", shows every file. */
    private fun typesOf(mimeTypes: List<String>): List<UTType> {
        val out = LinkedHashSet<UTType>()
        for (mime in mimeTypes) {
            out += when (mime.lowercase()) {
                "audio/*" -> UTTypeAudio
                "image/*" -> UTTypeImage
                "video/*" -> UTTypeMovie
                "text/*" -> UTTypeText
                // What Android calls a file it does not know: any may be it.
                "*/*", "application/octet-stream" -> return listOf(UTTypeItem)
                else -> UTType.typeWithMIMEType(mime)
                    ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { UTType.typeWithFilenameExtension(it) }
                    ?: continue
            }
        }
        return out.toList().ifEmpty { listOf(UTTypeItem) }
    }
}
