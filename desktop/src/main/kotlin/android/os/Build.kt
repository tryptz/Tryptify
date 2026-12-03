package android.os

/**
 * The little of Android's `Build` the shared code reads.
 *
 * The phone's glass asks which Android it is on before it uses a shader
 * (`RuntimeShader` came with Android 13). That code is compiled here as it
 * is (`shared/`, docs/windows-port.md), so the question has to have an
 * answer: this build's Skia has everything the newest Android's has.
 */
object Build {
    object VERSION {
        // Not a constant, or every such check would be folded away at compile
        // time and the compiler would warn of dead code in the phone's files.
        @JvmField
        val SDK_INT: Int = VERSION_CODES.BAKLAVA
    }

    object VERSION_CODES {
        const val O = 26
        const val P = 28
        const val Q = 29
        const val R = 30
        const val S = 31
        const val S_V2 = 32
        const val TIRAMISU = 33
        const val UPSIDE_DOWN_CAKE = 34
        const val VANILLA_ICE_CREAM = 35
        const val BAKLAVA = 36
    }
}
