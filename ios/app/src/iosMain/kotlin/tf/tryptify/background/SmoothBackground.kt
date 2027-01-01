package tf.tryptify.background

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.skiaPaint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas

// The player's gradients, without bands. On Android they go through a noise
// shader over a layer of their own (Modifier.dithered), which is kept until the
// gradient changes. Compose on iPhone keeps no layer's picture: it made each of
// the four full-screen passes anew on every frame of a moving waveform. Skia
// dithers a gradient while it draws it when its paint says so, at no pass at
// all. ios/port/edits puts these in the place of the plain calls.

/** `Modifier.background(brush)`, dithered. */
fun Modifier.smoothBackground(brush: Brush): Modifier = drawBehind {
    dithered(brush) { canvas, paint -> canvas.drawRect(0f, 0f, size.width, size.height, paint) }
}

/** `DrawScope.drawCircle(brush, radius, center)`, dithered. */
fun DrawScope.smoothCircle(brush: Brush, radius: Float, center: Offset) =
    dithered(brush) { canvas, paint -> canvas.drawCircle(center, radius, paint) }

private inline fun DrawScope.dithered(brush: Brush, crossinline draw: (Canvas, Paint) -> Unit) {
    val paint = Paint()
    brush.applyTo(size, paint, 1f)
    paint.skiaPaint.isDither = true
    drawIntoCanvas { draw(it, paint) }
}
