package androidx.core.graphics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix

// androidx.core's Kotlin shorthands for android.graphics.

fun createBitmap(width: Int, height: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap =
    Bitmap.createBitmap(width, height, config)

fun Bitmap.scale(width: Int, height: Int, filter: Boolean = true): Bitmap =
    Bitmap.createScaledBitmap(this, width, height, filter)

inline fun Bitmap.applyCanvas(block: Canvas.() -> Unit): Bitmap {
    Canvas(this).block()
    return this
}

operator fun Bitmap.get(x: Int, y: Int): Int = getPixel(x, y)
operator fun Bitmap.set(x: Int, y: Int, color: Int) = setPixel(x, y, color)

inline fun Canvas.withSave(block: Canvas.() -> Unit) {
    val checkpoint = save()
    try {
        block()
    } finally {
        restoreToCount(checkpoint)
    }
}

inline fun Canvas.withTranslation(x: Float = 0.0f, y: Float = 0.0f, block: Canvas.() -> Unit) = withSave {
    translate(x, y)
    block()
}

inline fun Canvas.withRotation(degrees: Float = 0.0f, pivotX: Float = 0.0f, pivotY: Float = 0.0f, block: Canvas.() -> Unit) =
    withSave {
        rotate(degrees, pivotX, pivotY)
        block()
    }

inline fun Canvas.withScale(x: Float = 1.0f, y: Float = 1.0f, pivotX: Float = 0.0f, pivotY: Float = 0.0f, block: Canvas.() -> Unit) =
    withSave {
        scale(x, y, pivotX, pivotY)
        block()
    }

inline fun Canvas.withMatrix(matrix: Matrix = Matrix(), block: Canvas.() -> Unit) = withSave {
    concat(matrix)
    block()
}

val Int.alpha: Int get() = this shr 24 and 0xff
val Int.red: Int get() = this shr 16 and 0xff
val Int.green: Int get() = this shr 8 and 0xff
val Int.blue: Int get() = this and 0xff
fun String.toColorInt(): Int = Color.parseColor(this)
