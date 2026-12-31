package dagger

import kotlin.reflect.KClass

// Hilt's and Dagger's words. ios/di-processor reads them at the build and
// writes the graph; nothing reads them in the running app.

@Target(AnnotationTarget.CLASS)
annotation class Module(val includes: Array<KClass<*>> = [], val subcomponents: Array<KClass<*>> = [])

@Target(AnnotationTarget.FUNCTION)
annotation class Provides

@Target(AnnotationTarget.FUNCTION)
annotation class Binds

/** Made at the first [get], and kept. */
fun interface Lazy<T> {
    fun get(): T
}
