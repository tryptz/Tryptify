package java.lang.ref

import kotlin.concurrent.Volatile

abstract class Reference<T : Any> internal constructor() {
    abstract fun get(): T?
    abstract fun clear()
}

class WeakReference<T : Any>(referent: T?) : Reference<T>() {
    @Volatile
    private var held: kotlin.native.ref.WeakReference<T>? = referent?.let { kotlin.native.ref.WeakReference(it) }
    override fun get(): T? = held?.get()
    override fun clear() { held = null }
}

/** Held for good: the app has none whose memory it counts on getting back. */
class SoftReference<T : Any>(referent: T?) : Reference<T>() {
    @Volatile
    private var held: T? = referent
    override fun get(): T? = held
    override fun clear() { held = null }
}
