@file:OptIn(InternalComposeUiApi::class)

package androidx.compose.ui.text.font

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.text.platform.LoadedFont
import java.io.File
import tf.tryptify.jvm.*
import tf.tryptify.res.Bundle
import tf.tryptify.res.Res

// The Font(...) calls that exist on Android only. A font's file is read when a
// text first needs it and again if Compose has let it go, never held here:
// the app declares one variable file nine times, once for each weight.

/**
 * A font of R.font. Compose has a Font(resId, ...) here too, whose fonts iOS
 * cannot load, and it cannot be replaced. These two are chosen over it since
 * they leave no parameter out; generate.py --check refuses any longer call.
 */
fun Font(resId: Int): Font = Font(resId, FontWeight.Normal)

fun Font(resId: Int, weight: FontWeight): Font =
    // The app's own fonts are one file for each weight: no axis to set.
    LoadedFont("res:" + Res.fontFile(resId), { Res.fontBytes(resId) }, weight, FontStyle.Normal, FontVariation.Settings())

/**
 * A font file of the listener's. Its size and date are in its name, so a file
 * replaced by another under the same path is not drawn as the old one.
 */
fun Font(
    file: File,
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
    variationSettings: FontVariation.Settings = FontVariation.Settings(weight, style),
): Font = LoadedFont(
    "file:${file.path}:${file.length()}:${file.lastModified()}",
    { file.readBytes() },
    weight,
    style,
    variationSettings,
)

/**
 * A font of the assets folder. [assetManager] is Android's AssetManager, a
 * class of a layer above this one; there is one assets folder, so it is not
 * asked for anything.
 */
fun Font(
    path: String,
    assetManager: Any,
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
    variationSettings: FontVariation.Settings = FontVariation.Settings(weight, style),
): Font = LoadedFont("asset:$path", { Bundle.bytes("assets/$path") }, weight, style, variationSettings)
