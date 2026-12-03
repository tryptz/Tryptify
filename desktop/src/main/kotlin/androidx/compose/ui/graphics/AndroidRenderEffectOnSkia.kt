package androidx.compose.ui.graphics

/**
 * Compose's own name for "use this platform effect on a layer", for the
 * `android.graphics.RenderEffect` this build stands in for
 * (`desktop/src/main/kotlin/android/graphics`). The phone's glass calls
 * `RenderEffect.create…(…).asComposeRenderEffect()`; on Android that
 * function is Compose's, and here it is this one, in the same package so
 * the same import finds it.
 */
fun android.graphics.RenderEffect.asComposeRenderEffect(): RenderEffect = filter.asComposeRenderEffect()
