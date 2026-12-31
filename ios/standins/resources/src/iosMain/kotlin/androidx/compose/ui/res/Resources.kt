package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import tf.tryptify.res.Res

// Compose's readers of Android resources. Each reads the language through
// Compose state inside Res, so what it wrote is written again on a change.

@Composable
@ReadOnlyComposable
fun stringResource(id: Int): String = Res.string(id)

@Composable
@ReadOnlyComposable
fun stringResource(id: Int, vararg formatArgs: Any): String = Res.string(id, *formatArgs)

@Composable
@ReadOnlyComposable
fun pluralStringResource(id: Int, count: Int): String = Res.quantityString(id, count)

@Composable
@ReadOnlyComposable
fun pluralStringResource(id: Int, count: Int, vararg formatArgs: Any): String = Res.quantityString(id, count, *formatArgs)

@Composable
@ReadOnlyComposable
fun colorResource(id: Int): Color = Color(Res.color(id))

/** A vector, PNG or WebP drawable; a shape throws, as on Android. */
@Composable
fun painterResource(id: Int): Painter =
    if (Res.isDrawableXml(id)) {
        rememberVectorPainter(remember(id) { Res.vector(id) })
    } else {
        remember(id) { BitmapPainter(Res.bitmap(id)) }
    }

@Composable
fun ImageVector.Companion.vectorResource(id: Int): ImageVector = remember(id) { Res.vector(id) }
