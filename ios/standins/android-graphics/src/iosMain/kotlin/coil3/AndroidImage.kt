package coil3

/**
 * Coil's picture as Android's bitmap. Coil has a function of this name here
 * whose answer is Skia's own bitmap; this one leaves no parameter out, so a
 * plain `toBitmap()` is this.
 */
fun Image.toBitmap(): android.graphics.Bitmap {
    val skia: org.jetbrains.skia.Bitmap = toBitmap(width = width, height = height)
    return android.graphics.Bitmap.of(skia)
}
