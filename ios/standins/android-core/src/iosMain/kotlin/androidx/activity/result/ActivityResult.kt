package androidx.activity.result

import android.app.Activity
import android.content.Intent
import android.os.Parcelable
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts

class ActivityResult(val resultCode: Int, val data: Intent?) : Parcelable {
    override fun toString(): String = "ActivityResult{resultCode=${resultCodeToString(resultCode)}, data=$data}"

    companion object {
        fun resultCodeToString(resultCode: Int): String = when (resultCode) {
            Activity.RESULT_OK -> "RESULT_OK"
            Activity.RESULT_CANCELED -> "RESULT_CANCELED"
            else -> resultCode.toString()
        }
    }
}

fun interface ActivityResultCallback<O> {
    fun onActivityResult(result: O)
}

abstract class ActivityResultLauncher<I> {
    abstract val contract: ActivityResultContract<I, *>
    fun launch(input: I) = launch(input, null)
    abstract fun launch(input: I, options: Any?)
    abstract fun unregister()
}

interface ActivityResultCaller {
    fun <I, O> registerForActivityResult(contract: ActivityResultContract<I, O>, callback: ActivityResultCallback<O>): ActivityResultLauncher<I>
}

internal class Launcher<I, O>(override val contract: ActivityResultContract<I, O>, private val callback: (O) -> Unit) : ActivityResultLauncher<I>() {
    private var live = true

    override fun launch(input: I, options: Any?) {
        check(live) { "Launcher has been unregistered" }
        contract.ask(input) { if (live) callback(it) }
    }

    override fun unregister() { live = false }
}

class PickVisualMediaRequest {
    var mediaType: ActivityResultContracts.PickVisualMedia.VisualMediaType = ActivityResultContracts.PickVisualMedia.ImageAndVideo
        internal set
    var maxItems: Int = Int.MAX_VALUE
        internal set

    class Builder {
        private val made = PickVisualMediaRequest()
        fun setMediaType(mediaType: ActivityResultContracts.PickVisualMedia.VisualMediaType): Builder = apply { made.mediaType = mediaType }
        fun setMaxItems(maxItems: Int): Builder = apply { made.maxItems = maxItems }
        fun build(): PickVisualMediaRequest = made
    }
}

fun PickVisualMediaRequest(
    mediaType: ActivityResultContracts.PickVisualMedia.VisualMediaType = ActivityResultContracts.PickVisualMedia.ImageAndVideo,
): PickVisualMediaRequest = PickVisualMediaRequest.Builder().setMediaType(mediaType).build()

fun PickVisualMediaRequest(mediaType: ActivityResultContracts.PickVisualMedia.VisualMediaType, maxItems: Int): PickVisualMediaRequest =
    PickVisualMediaRequest.Builder().setMediaType(mediaType).setMaxItems(maxItems).build()
