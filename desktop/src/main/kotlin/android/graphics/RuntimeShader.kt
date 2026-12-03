package android.graphics

import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/**
 * Android's `RuntimeShader`, on this build's Skia.
 *
 * The phone's glass is written against Android's class: compile the shader
 * once, set its uniforms, make an effect from it. AGSL is Skia's shading
 * language and Android's class is a thin wrapper round Skia's runtime
 * effect, so the same calls are made on the same thing here, and the
 * phone's glass files compile for Windows without a line changed
 * (docs/windows-port.md, "Glass").
 *
 * Like Android's, the constructor throws when the shader does not compile,
 * and an effect made from it keeps the uniforms as they were when it was
 * made ([RenderEffect.createRuntimeShaderEffect]). Unlike Android's, a
 * uniform the shader does not declare is ignored instead of thrown for; the
 * phone's own tests hold the names (`SharedShaderUniformsTest`).
 */
class RuntimeShader(shader: String) {
    private val effect: RuntimeEffect = RuntimeEffect.makeForShader(shader)
    internal val builder = RuntimeShaderBuilder(effect)

    fun setFloatUniform(uniformName: String, value: Float) = builder.uniform(uniformName, value)

    fun setFloatUniform(uniformName: String, value1: Float, value2: Float) =
        builder.uniform(uniformName, value1, value2)

    fun setFloatUniform(uniformName: String, value1: Float, value2: Float, value3: Float) =
        builder.uniform(uniformName, value1, value2, value3)

    fun setFloatUniform(uniformName: String, value1: Float, value2: Float, value3: Float, value4: Float) =
        builder.uniform(uniformName, value1, value2, value3, value4)

    fun setFloatUniform(uniformName: String, values: FloatArray) = builder.uniform(uniformName, values)

    fun setIntUniform(uniformName: String, value: Int) = builder.uniform(uniformName, value)

    fun setIntUniform(uniformName: String, value1: Int, value2: Int) = builder.uniform(uniformName, value1, value2)

    fun setInputShader(shaderName: String, shader: Shader) = builder.child(shaderName, shader.skia)
}
