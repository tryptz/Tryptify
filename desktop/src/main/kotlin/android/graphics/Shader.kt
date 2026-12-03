package android.graphics

import org.jetbrains.skia.FilterTileMode

/**
 * Android's `Shader`, as far as the shared code uses it: something a
 * [RuntimeShader] can be given as a child. Under it is Skia's own shader,
 * which is what Android's wraps as well.
 */
abstract class Shader internal constructor() {
    /** Skia's shader for this one as it is now. A bitmap's follows the bitmap's pixels. */
    internal abstract val skia: org.jetbrains.skia.Shader

    enum class TileMode(internal val skia: FilterTileMode) {
        CLAMP(FilterTileMode.CLAMP),
        REPEAT(FilterTileMode.REPEAT),
        MIRROR(FilterTileMode.MIRROR),
        DECAL(FilterTileMode.DECAL),
    }
}
