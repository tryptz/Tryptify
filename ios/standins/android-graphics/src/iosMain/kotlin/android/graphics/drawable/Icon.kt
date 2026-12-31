package android.graphics.drawable

import android.content.Context
import android.graphics.Bitmap

/** Android's `Icon`: a picture named, not loaded. There is no launcher or notification bar here to draw one. */
class Icon private constructor(val type: Int, val resId: Int, val bitmap: Bitmap?) {
    companion object {
        const val TYPE_BITMAP = 1
        const val TYPE_RESOURCE = 2

        fun createWithResource(context: Context, resId: Int): Icon = Icon(TYPE_RESOURCE, resId, null)
        fun createWithBitmap(bits: Bitmap): Icon = Icon(TYPE_BITMAP, 0, bits)
    }
}
