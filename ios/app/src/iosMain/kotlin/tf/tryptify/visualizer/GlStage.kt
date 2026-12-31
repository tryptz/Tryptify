package tf.tryptify.visualizer

import tf.tryptify.jvm.Jni

/**
 * OpenGL with no window: ios/native/visualizer. Everything is called on the
 * thread that made the stage, which is where projectM draws too.
 */
internal object GlStage {
    private const val NAME = "Java_tf_tryptify_visualizer_GlStage_"

    /** 0 when there is none; [lastError] says why. */
    fun create(width: Int, height: Int): Long = Jni.callLong(NAME + "nativeCreate", arrayOf<Any?>(width, height))
    fun lastError(): String = Jni.callString(NAME + "nativeLastError", arrayOf<Any?>())
    fun resize(stage: Long, width: Int, height: Int): Boolean = Jni.callBoolean(NAME + "nativeResize", arrayOf<Any?>(stage, width, height))

    /** RGBA, the top row first. */
    fun readPixels(stage: Long, into: ByteArray, width: Int, height: Int): Boolean =
        Jni.callBoolean(NAME + "nativeReadPixels", arrayOf<Any?>(stage, into, width, height))

    fun describe(stage: Long): String = Jni.callString(NAME + "nativeDescribe", arrayOf<Any?>(stage))
    fun destroy(stage: Long) = Jni.callUnit(NAME + "nativeDestroy", arrayOf<Any?>(stage))
}
