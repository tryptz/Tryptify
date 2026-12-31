package androidx.activity.result.contract

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.ActivityResult
import androidx.activity.result.PickVisualMediaRequest
import tf.tryptify.android.AppContext
import tf.tryptify.android.Permissions
import tf.tryptify.android.Pickers

/**
 * A question to iOS and the kind of its answer. The contracts below ask
 * through iOS's own pickers; one of the app's own goes through its intent,
 * and is answered as cancelled, since no iPhone app answers another's.
 */
abstract class ActivityResultContract<I, O> {
    abstract fun createIntent(context: Context, input: I): Intent
    abstract fun parseResult(resultCode: Int, intent: Intent?): O

    /** Throws ActivityNotFoundException when nothing on an iPhone could be asked. The answer comes on the main thread. */
    internal open fun ask(input: I, then: (O) -> Unit) {
        AppContext.current.startActivity(createIntent(AppContext.current, input))
        tf.tryptify.android.laterOnMain { then(parseResult(Activity.RESULT_CANCELED, null)) }
    }
}

object ActivityResultContracts {
    open class StartActivityForResult : ActivityResultContract<Intent, ActivityResult>() {
        override fun createIntent(context: Context, input: Intent): Intent = input
        override fun parseResult(resultCode: Int, intent: Intent?): ActivityResult = ActivityResult(resultCode, intent)
    }

    open class RequestPermission : ActivityResultContract<String, Boolean>() {
        override fun createIntent(context: Context, input: String): Intent = Intent("androidx.activity.result.contract.action.REQUEST_PERMISSIONS")
        override fun parseResult(resultCode: Int, intent: Intent?): Boolean = resultCode == Activity.RESULT_OK
        override fun ask(input: String, then: (Boolean) -> Unit) = Permissions.request(listOf(input)) { then(it[input] == true) }
    }

    open class RequestMultiplePermissions : ActivityResultContract<Array<String>, Map<String, Boolean>>() {
        override fun createIntent(context: Context, input: Array<String>): Intent = Intent("androidx.activity.result.contract.action.REQUEST_PERMISSIONS")
        override fun parseResult(resultCode: Int, intent: Intent?): Map<String, Boolean> = emptyMap()
        override fun ask(input: Array<String>, then: (Map<String, Boolean>) -> Unit) = Permissions.request(input.toList(), then)
    }

    private fun picked(resultCode: Int, intent: Intent?): Uri? = if (resultCode == Activity.RESULT_OK) intent?.data else null

    open class GetContent : ActivityResultContract<String, Uri?>() {
        override fun createIntent(context: Context, input: String): Intent = Intent(Intent.ACTION_GET_CONTENT).setType(input)
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? = picked(resultCode, intent)
        override fun ask(input: String, then: (Uri?) -> Unit) = Pickers.documents(listOf(input), many = false) { then(it.firstOrNull()) }
    }

    open class GetMultipleContents : ActivityResultContract<String, List<Uri>>() {
        override fun createIntent(context: Context, input: String): Intent = Intent(Intent.ACTION_GET_CONTENT).setType(input)
        override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> = listOfNotNull(picked(resultCode, intent))
        override fun ask(input: String, then: (List<Uri>) -> Unit) = Pickers.documents(listOf(input), many = true, then)
    }

    open class OpenDocument : ActivityResultContract<Array<String>, Uri?>() {
        override fun createIntent(context: Context, input: Array<String>): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? = picked(resultCode, intent)
        override fun ask(input: Array<String>, then: (Uri?) -> Unit) = Pickers.documents(input.toList(), many = false) { then(it.firstOrNull()) }
    }

    open class OpenMultipleDocuments : ActivityResultContract<Array<String>, List<Uri>>() {
        override fun createIntent(context: Context, input: Array<String>): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
        override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> = listOfNotNull(picked(resultCode, intent))
        override fun ask(input: Array<String>, then: (List<Uri>) -> Unit) = Pickers.documents(input.toList(), many = true, then)
    }

    open class OpenDocumentTree : ActivityResultContract<Uri?, Uri?>() {
        override fun createIntent(context: Context, input: Uri?): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? = picked(resultCode, intent)
        override fun ask(input: Uri?, then: (Uri?) -> Unit) = Pickers.folder(then)
    }

    open class CreateDocument(private val mimeType: String) : ActivityResultContract<String, Uri?>() {
        override fun createIntent(context: Context, input: String): Intent =
            Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mimeType).putExtra(Intent.EXTRA_TITLE, input)

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? = picked(resultCode, intent)
        override fun ask(input: String, then: (Uri?) -> Unit) = Pickers.create(mimeType, input, then)
    }

    open class PickVisualMedia : ActivityResultContract<PickVisualMediaRequest, Uri?>() {
        sealed interface VisualMediaType
        object ImageOnly : VisualMediaType
        object VideoOnly : VisualMediaType
        object ImageAndVideo : VisualMediaType
        class SingleMimeType(val mimeType: String) : VisualMediaType

        override fun createIntent(context: Context, input: PickVisualMediaRequest): Intent = Intent("android.provider.action.PICK_IMAGES")
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? = picked(resultCode, intent)
        override fun ask(input: PickVisualMediaRequest, then: (Uri?) -> Unit) = pick(input, 1) { then(it.firstOrNull()) }

        companion object {
            fun isPhotoPickerAvailable(context: Context): Boolean = true

            internal fun pick(input: PickVisualMediaRequest, limit: Int, then: (List<Uri>) -> Unit) {
                val type = input.mediaType
                val single = (type as? SingleMimeType)?.mimeType
                Pickers.media(
                    images = type == ImageOnly || type == ImageAndVideo || single?.startsWith("image/") == true,
                    videos = type == VideoOnly || type == ImageAndVideo || single?.startsWith("video/") == true,
                    limit, then,
                )
            }
        }
    }

    open class PickMultipleVisualMedia(private val maxItems: Int = 0) : ActivityResultContract<PickVisualMediaRequest, List<Uri>>() {
        override fun createIntent(context: Context, input: PickVisualMediaRequest): Intent = Intent("android.provider.action.PICK_IMAGES")
        override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> = listOfNotNull(picked(resultCode, intent))
        override fun ask(input: PickVisualMediaRequest, then: (List<Uri>) -> Unit) = PickVisualMedia.pick(input, maxItems, then)
    }
}
