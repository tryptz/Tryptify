package android.graphics

/** Android's `ColorSpace`: its name. Every bitmap here is kept in sRGB, as decoded. */
class ColorSpace private constructor(val name: String, private val named: Named) {
    enum class Named { SRGB, LINEAR_SRGB, DISPLAY_P3 }

    val isSrgb: Boolean get() = named == Named.SRGB
    override fun toString(): String = name

    companion object {
        private val all = mapOf(
            Named.SRGB to ColorSpace("sRGB IEC61966-2.1", Named.SRGB),
            Named.LINEAR_SRGB to ColorSpace("sRGB IEC61966-2.1 (Linear)", Named.LINEAR_SRGB),
            Named.DISPLAY_P3 to ColorSpace("Display P3", Named.DISPLAY_P3),
        )

        fun get(name: Named): ColorSpace = all.getValue(name)
    }
}
