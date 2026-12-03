package tf.monochrome.android.ui.player

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas

// How the 3D spectrogram's mesh reaches the screen (Spectrogram3D.kt, which
// the Windows build compiles too). This is the phone's way; the Windows
// build has a file of the same name with its own.

/**
 * Draws a mesh of triangles: lit by [shader] through its texture
 * coordinates, or in its own colours with none. One a caller, kept: it
 * holds the paint.
 */
internal class MeshPainter {
    private val paint = android.graphics.Paint().apply { color = android.graphics.Color.WHITE }

    /** [verts] and [texs] are x, y pairs, [vertexCount] of them; [indices] three a triangle, [indexCount] in all. */
    fun draw(
        canvas: Canvas,
        vertexCount: Int,
        verts: FloatArray,
        texs: FloatArray?,
        colors: IntArray?,
        indices: ShortArray,
        indexCount: Int,
        shader: android.graphics.Shader?,
    ) {
        paint.shader = shader
        canvas.nativeCanvas.drawVertices(
            android.graphics.Canvas.VertexMode.TRIANGLES,
            vertexCount * 2, verts, 0,
            texs, 0,
            colors, 0,
            indices, 0, indexCount,
            paint,
        )
    }
}
