package tf.monochrome.android.ui.player

import android.graphics.RuntimeShader
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.VertexMode

// How the 3D spectrogram's mesh reaches the screen (Spectrogram3D.kt). The
// phone's way is in its file of this name.

/**
 * Draws a mesh of triangles: lit by [shader] through its texture
 * coordinates, or in its own colours with none. One a caller, kept.
 *
 * Android's canvas takes a count with each array; Skia's takes arrays of
 * exactly the mesh's length, so the mesh is copied into arrays of that
 * length, kept from frame to frame while the mesh keeps its size.
 */
internal class MeshPainter {
    private val paint = Paint().apply { color = 0xFFFFFFFF.toInt() }
    private var positions = FloatArray(0)
    private var coords = FloatArray(0)
    private var tints = IntArray(0)
    private var order = ShortArray(0)

    /** [verts] and [texs] are x, y pairs, [vertexCount] of them; [indices] three a triangle, [indexCount] in all. */
    fun draw(
        canvas: Canvas,
        vertexCount: Int,
        verts: FloatArray,
        texs: FloatArray?,
        colors: IntArray?,
        indices: ShortArray,
        indexCount: Int,
        shader: RuntimeShader?,
    ) {
        if (vertexCount <= 0 || indexCount <= 0) return
        if (positions.size != vertexCount * 2) positions = FloatArray(vertexCount * 2)
        System.arraycopy(verts, 0, positions, 0, vertexCount * 2)
        if (texs != null) {
            if (coords.size != vertexCount * 2) coords = FloatArray(vertexCount * 2)
            System.arraycopy(texs, 0, coords, 0, vertexCount * 2)
        }
        if (colors != null) {
            if (tints.size != vertexCount) tints = IntArray(vertexCount)
            System.arraycopy(colors, 0, tints, 0, vertexCount)
        }
        if (order.size != indexCount) order = ShortArray(indexCount)
        System.arraycopy(indices, 0, order, 0, indexCount)

        // The shader as its uniforms are now: Android's paint reads them at the draw as well.
        val lit = shader?.builder?.makeShader()
        paint.shader = lit
        canvas.nativeCanvas.drawVertices(
            VertexMode.TRIANGLES,
            positions,
            if (colors != null) tints else null,
            if (texs != null) coords else null,
            order,
            // What Android's canvas uses between a mesh's colours and its paint.
            BlendMode.MODULATE,
            paint,
        )
        paint.shader = null
        lit?.close()
    }
}
