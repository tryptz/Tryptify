package dagger.hilt.android

import android.content.Context
import tf.tryptify.di.Graph
import tf.tryptify.jvm.*

@Target(AnnotationTarget.CLASS)
annotation class HiltAndroidApp

@Target(AnnotationTarget.CLASS)
annotation class AndroidEntryPoint

object EntryPointAccessors {
    fun <T : Any> fromApplication(context: Context, entryPoint: Class<T>): T =
        entryPoint.cast(
            Graph.current.entryPoint(entryPoint.kotlin)
                ?: throw IllegalStateException("${entryPoint.name} is not an @EntryPoint of the graph"),
        )!!

    inline fun <reified T : Any> fromApplication(context: Context): T = fromApplication(context, Class(T::class))
}
