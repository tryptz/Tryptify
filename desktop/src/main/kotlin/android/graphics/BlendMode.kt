package android.graphics

/**
 * Android's `BlendMode`: the ones the shared code names, each with Skia's
 * of the same name, which is what Android's own are.
 */
enum class BlendMode(internal val skia: org.jetbrains.skia.BlendMode) {
    SRC_OVER(org.jetbrains.skia.BlendMode.SRC_OVER),
    SRC_IN(org.jetbrains.skia.BlendMode.SRC_IN),
}
