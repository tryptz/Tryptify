package android.graphics

import org.jetbrains.skia.FilterTileMode

/**
 * Android's `Shader`, as far as the shared glass code uses it: something a
 * [RuntimeShader] can be given as a child. Under it is Skia's own shader,
 * which is what Android's wraps as well.
 */
open class Shader internal constructor(internal val skia: org.jetbrains.skia.Shader) {
    enum class TileMode(internal val skia: FilterTileMode) {
        CLAMP(FilterTileMode.CLAMP),
        REPEAT(FilterTileMode.REPEAT),
        MIRROR(FilterTileMode.MIRROR),
        DECAL(FilterTileMode.DECAL),
    }
}
