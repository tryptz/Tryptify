package androidx.lifecycle

/** The app's own lifecycle: started while it is in front. */
class ProcessLifecycleOwner private constructor() : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    companion object {
        private val one = ProcessLifecycleOwner().also { it.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE) }
        fun get(): LifecycleOwner = one

        /** Told by the host, on the main thread. */
        internal fun moved(event: Lifecycle.Event) = one.registry.handleLifecycleEvent(event)
    }
}
