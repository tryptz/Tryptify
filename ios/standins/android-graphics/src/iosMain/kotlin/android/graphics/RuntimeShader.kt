package android.graphics

import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/**
 * Android's `RuntimeShader`. AGSL is Skia's shading language and Android's
 * class a thin wrapper round Skia's runtime effect, so the same calls are made
 * on the same thing here.
 *
 * Like Android's, the constructor throws when the shader does not compile, and
 * a [RenderEffect] made from it keeps the uniforms as they were then. Unlike
 * Android's, a uniform the shader does not declare is passed over instead of
 * thrown for: Skia does not say. The app's tests hold the names.
 */
class RuntimeShader(shader: String) : Shader() {
    private val effect: RuntimeEffect = try {
        RuntimeEffect.makeForShader(shader + NEIGHBOURS)
    } catch (e: Throwable) {
        // What Android throws; the message is the compiler's. Skia's own here is an Error.
        throw IllegalArgumentException(e.message, e)
    }
    internal val builder = RuntimeShaderBuilder(effect)

    private inline fun change(set: RuntimeShaderBuilder.() -> Unit) {
        builder.set()
        discard()
    }

    fun setFloatUniform(uniformName: String, value: Float) = change { uniform(uniformName, value) }
    fun setFloatUniform(uniformName: String, value1: Float, value2: Float) =
        change { uniform(uniformName, value1, value2) }

    fun setFloatUniform(uniformName: String, value1: Float, value2: Float, value3: Float) =
        change { uniform(uniformName, value1, value2, value3) }

    fun setFloatUniform(uniformName: String, value1: Float, value2: Float, value3: Float, value4: Float) =
        change { uniform(uniformName, value1, value2, value3, value4) }

    fun setFloatUniform(uniformName: String, values: FloatArray) = change { uniform(uniformName, values) }

    fun setIntUniform(uniformName: String, value: Int) = change { uniform(uniformName, value) }
    fun setIntUniform(uniformName: String, value1: Int, value2: Int) = change { uniform(uniformName, value1, value2) }
    fun setIntUniform(uniformName: String, value1: Int, value2: Int, value3: Int) =
        change { uniform(uniformName, value1, value2, value3) }

    fun setIntUniform(uniformName: String, value1: Int, value2: Int, value3: Int, value4: Int) =
        change { uniform(uniformName, value1, value2, value3, value4) }

    /** A colour for a `layout(color)` uniform: red, green, blue and alpha in 0..1, not premultiplied. */
    fun setColorUniform(uniformName: String, color: Int) = change {
        uniform(
            uniformName,
            Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f, Color.alpha(color) / 255f,
        )
    }

    fun setColorUniform(uniformName: String, color: Color) = setColorUniform(uniformName, color.toArgb())

    /** [shader] as it is now: a bitmap written to afterwards has to be set again, as the app does. */
    fun setInputShader(shaderName: String, shader: Shader) = change { child(shaderName, shader.skia(filtered = false)) }

    /** The bitmap's values as they lie in memory. */
    fun setInputBuffer(shaderName: String, shader: BitmapShader) = setInputShader(shaderName, shader)

    override fun create(filtered: Boolean, matrix: Matrix33?): org.jetbrains.skia.Shader = builder.makeShader(matrix)
}

/** Two inputs no shader reads: what a [RenderEffect] asks for the pixels round a pane with. */
internal const val BEFORE = "tryptifyBefore"
internal const val AFTER = "tryptifyAfter"
private const val NEIGHBOURS = "\nuniform shader $BEFORE;\nuniform shader $AFTER;\n"
