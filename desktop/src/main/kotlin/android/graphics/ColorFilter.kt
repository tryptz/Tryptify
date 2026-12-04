package android.graphics

/** Android's `ColorFilter`, over Skia's. */
abstract class ColorFilter internal constructor(internal val skia: org.jetbrains.skia.ColorFilter)

/** One colour blended with every pixel: [color] is the source, the pixel the destination. */
class BlendModeColorFilter(val color: Int, val mode: BlendMode) :
    ColorFilter(org.jetbrains.skia.ColorFilter.makeBlend(color, mode.skia))
