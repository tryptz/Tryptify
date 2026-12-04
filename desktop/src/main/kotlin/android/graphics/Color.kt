package android.graphics

/** Android's `Color`: what the shared code asks of it. */
class Color private constructor() {
    companion object {
        /** An ARGB int from four channels in 0..1, as Android packs it. */
        @JvmStatic
        fun argb(alpha: Float, red: Float, green: Float, blue: Float): Int =
            ((alpha * 255f + 0.5f).toInt() shl 24) or
                ((red * 255f + 0.5f).toInt() shl 16) or
                ((green * 255f + 0.5f).toInt() shl 8) or
                (blue * 255f + 0.5f).toInt()
    }
}
