package android.graphics

import org.jetbrains.skia.BlendMode as SkBlendMode

/** Android's `BlendMode`: Skia's, by the same names. */
enum class BlendMode(internal val skia: SkBlendMode) {
    CLEAR(SkBlendMode.CLEAR),
    SRC(SkBlendMode.SRC),
    DST(SkBlendMode.DST),
    SRC_OVER(SkBlendMode.SRC_OVER),
    DST_OVER(SkBlendMode.DST_OVER),
    SRC_IN(SkBlendMode.SRC_IN),
    DST_IN(SkBlendMode.DST_IN),
    SRC_OUT(SkBlendMode.SRC_OUT),
    DST_OUT(SkBlendMode.DST_OUT),
    SRC_ATOP(SkBlendMode.SRC_ATOP),
    DST_ATOP(SkBlendMode.DST_ATOP),
    XOR(SkBlendMode.XOR),
    PLUS(SkBlendMode.PLUS),
    MODULATE(SkBlendMode.MODULATE),
    SCREEN(SkBlendMode.SCREEN),
    OVERLAY(SkBlendMode.OVERLAY),
    DARKEN(SkBlendMode.DARKEN),
    LIGHTEN(SkBlendMode.LIGHTEN),
    COLOR_DODGE(SkBlendMode.COLOR_DODGE),
    COLOR_BURN(SkBlendMode.COLOR_BURN),
    HARD_LIGHT(SkBlendMode.HARD_LIGHT),
    SOFT_LIGHT(SkBlendMode.SOFT_LIGHT),
    DIFFERENCE(SkBlendMode.DIFFERENCE),
    EXCLUSION(SkBlendMode.EXCLUSION),
    MULTIPLY(SkBlendMode.MULTIPLY),
    HUE(SkBlendMode.HUE),
    SATURATION(SkBlendMode.SATURATION),
    COLOR(SkBlendMode.COLOR),
    LUMINOSITY(SkBlendMode.LUMINOSITY),
}

/** The older names. MULTIPLY is Skia's modulate here and ADD its plus, as on Android. */
class PorterDuff private constructor() {
    enum class Mode(internal val skia: SkBlendMode) {
        CLEAR(SkBlendMode.CLEAR),
        SRC(SkBlendMode.SRC),
        DST(SkBlendMode.DST),
        SRC_OVER(SkBlendMode.SRC_OVER),
        DST_OVER(SkBlendMode.DST_OVER),
        SRC_IN(SkBlendMode.SRC_IN),
        DST_IN(SkBlendMode.DST_IN),
        SRC_OUT(SkBlendMode.SRC_OUT),
        DST_OUT(SkBlendMode.DST_OUT),
        SRC_ATOP(SkBlendMode.SRC_ATOP),
        DST_ATOP(SkBlendMode.DST_ATOP),
        XOR(SkBlendMode.XOR),
        DARKEN(SkBlendMode.DARKEN),
        LIGHTEN(SkBlendMode.LIGHTEN),
        MULTIPLY(SkBlendMode.MODULATE),
        SCREEN(SkBlendMode.SCREEN),
        ADD(SkBlendMode.PLUS),
        OVERLAY(SkBlendMode.OVERLAY),
    }
}

open class Xfermode internal constructor(internal val skia: SkBlendMode)

class PorterDuffXfermode(mode: PorterDuff.Mode) : Xfermode(mode.skia)
