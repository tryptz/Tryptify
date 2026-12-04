package android.graphics

import org.jetbrains.skia.ImageFilter

/**
 * Android's `RenderEffect`, on this build's Skia: an image filter over a
 * layer. Android's is a wrapper round the same Skia filters, made with the
 * same numbers.
 */
class RenderEffect internal constructor(internal val filter: ImageFilter) {
    companion object {
        /**
         * The layer through [shader], which reads it as the child named
         * [uniformShaderName]. The shader's uniforms are copied now: setting
         * one afterwards does not change this effect.
         */
        @JvmStatic
        fun createRuntimeShaderEffect(shader: RuntimeShader, uniformShaderName: String): RenderEffect =
            RenderEffect(ImageFilter.makeRuntimeShader(shader.builder, uniformShaderName, null))

        /** A blur of the layer. The radii are Android's, turned into Skia's sigma as Android turns them. */
        @JvmStatic
        fun createBlurEffect(radiusX: Float, radiusY: Float, edgeTreatment: Shader.TileMode): RenderEffect =
            RenderEffect(ImageFilter.makeBlur(sigmaOf(radiusX), sigmaOf(radiusY), edgeTreatment.skia))

        /** [inner] first, then [outer] over its result. */
        @JvmStatic
        fun createChainEffect(outer: RenderEffect, inner: RenderEffect): RenderEffect =
            RenderEffect(ImageFilter.makeCompose(outer.filter, inner.filter))

        /** The layer moved by ([offsetX], [offsetY]) pixels. */
        @JvmStatic
        fun createOffsetEffect(offsetX: Float, offsetY: Float): RenderEffect =
            RenderEffect(ImageFilter.makeOffset(offsetX, offsetY, null, null))

        /** [input]'s result moved by ([offsetX], [offsetY]) pixels. */
        @JvmStatic
        fun createOffsetEffect(offsetX: Float, offsetY: Float, input: RenderEffect): RenderEffect =
            RenderEffect(ImageFilter.makeOffset(offsetX, offsetY, input.filter, null))

        /** [input]'s result through [colorFilter]. */
        @JvmStatic
        fun createColorFilterEffect(colorFilter: ColorFilter, input: RenderEffect): RenderEffect =
            RenderEffect(ImageFilter.makeColorFilter(colorFilter.skia, input.filter, null))

        /** [src] over [dst] by [blendMode]: [dst] is what lies underneath. */
        @JvmStatic
        fun createBlendModeEffect(dst: RenderEffect, src: RenderEffect, blendMode: BlendMode): RenderEffect =
            RenderEffect(ImageFilter.makeBlend(blendMode.skia, dst.filter, src.filter, null))

        /** Android's own conversion (`Blur::convertRadiusToSigma` in its HWUI). */
        internal fun sigmaOf(radius: Float): Float = if (radius > 0f) 0.57735f * radius + 0.5f else 0f
    }
}
