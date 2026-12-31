package android.graphics

import org.jetbrains.skia.ImageFilter

/**
 * Android's `RenderEffect`: an image filter over a layer. Android's wraps the
 * same Skia filters, made with the same numbers.
 */
class RenderEffect internal constructor(internal val filter: ImageFilter) {
    companion object {
        /**
         * The layer through [shader], which reads it as the child named
         * [uniformShaderName]. The shader's uniforms are copied now: setting
         * one afterwards does not change this effect.
         */
        fun createRuntimeShaderEffect(shader: RuntimeShader, uniformShaderName: String): RenderEffect =
            RenderEffect(
                ImageFilter.makeRuntimeShader(
                    shader.builder,
                    arrayOf(uniformShaderName, BEFORE, AFTER),
                    arrayOf(null, before, after),
                ),
            )

        // Android draws a layer whole before its effect. Skia draws only what is
        // in sight, so a pane cut by its list's edge had no pixels past the cut
        // and glass showed a false rim there. The layer moved this way and that,
        // which nothing reads, makes it draw this many pixels more.
        private const val REACH = 64f
        private val before = ImageFilter.makeOffset(REACH, REACH, null, null)
        private val after = ImageFilter.makeOffset(-REACH, -REACH, null, null)

        /** A blur of the layer. The radii are Android's, turned into Skia's sigma as Android turns them. */
        fun createBlurEffect(radiusX: Float, radiusY: Float, edgeTreatment: Shader.TileMode): RenderEffect =
            RenderEffect(ImageFilter.makeBlur(sigmaOf(radiusX), sigmaOf(radiusY), edgeTreatment.skia))

        /** The same, of [input]'s result. */
        fun createBlurEffect(radiusX: Float, radiusY: Float, input: RenderEffect, edgeTreatment: Shader.TileMode): RenderEffect =
            RenderEffect(ImageFilter.makeBlur(sigmaOf(radiusX), sigmaOf(radiusY), edgeTreatment.skia, input.filter))

        /** [inner] first, then [outer] over its result. */
        fun createChainEffect(outer: RenderEffect, inner: RenderEffect): RenderEffect =
            RenderEffect(ImageFilter.makeCompose(outer.filter, inner.filter))

        /** The layer moved by ([offsetX], [offsetY]) pixels. */
        fun createOffsetEffect(offsetX: Float, offsetY: Float): RenderEffect =
            RenderEffect(ImageFilter.makeOffset(offsetX, offsetY, null, null))

        fun createOffsetEffect(offsetX: Float, offsetY: Float, input: RenderEffect): RenderEffect =
            RenderEffect(ImageFilter.makeOffset(offsetX, offsetY, input.filter, null))

        fun createColorFilterEffect(colorFilter: ColorFilter): RenderEffect =
            RenderEffect(ImageFilter.makeColorFilter(colorFilter.skia, null, null))

        fun createColorFilterEffect(colorFilter: ColorFilter, renderEffect: RenderEffect): RenderEffect =
            RenderEffect(ImageFilter.makeColorFilter(colorFilter.skia, renderEffect.filter, null))

        /** [src] over [dst] by [blendMode]: [dst] is what lies underneath. */
        fun createBlendModeEffect(dst: RenderEffect, src: RenderEffect, blendMode: BlendMode): RenderEffect =
            RenderEffect(ImageFilter.makeBlend(blendMode.skia, dst.filter, src.filter, null))

        fun createShaderEffect(shader: Shader): RenderEffect =
            RenderEffect(ImageFilter.makeShader(shader.skia(filtered = false), false, null))

        fun createBitmapEffect(bitmap: Bitmap): RenderEffect =
            RenderEffect(bitmap.withImage { ImageFilter.makeImage(it) })

        /** Android's own conversion (`Blur::convertRadiusToSigma` in its HWUI). */
        internal fun sigmaOf(radius: Float): Float = if (radius > 0f) 0.57735f * radius + 0.5f else 0f
    }
}
