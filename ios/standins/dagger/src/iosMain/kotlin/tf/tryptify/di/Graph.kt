package tf.tryptify.di

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import kotlin.concurrent.Volatile
import kotlin.reflect.KClass
import platform.Foundation.NSRecursiveLock

/** What ios/di-processor writes from the app's Hilt annotations. */
interface AppGraph {
    /** The @EntryPoint interface asked for, or null when it is not one. */
    fun entryPoint(type: KClass<*>): Any?

    /** A new @HiltViewModel of that class, or null when it is not one. */
    fun viewModel(type: KClass<*>, state: SavedStateHandle): ViewModel?

    /** Fills the @Inject fields of the application, an activity or a service. False: not one of those. */
    fun inject(target: Any): Boolean

    /** Gives android.app.ServiceHost a maker for each service of the app. */
    fun registerServices()

    /** Gives tf.tryptify.android.WorkerRegistry a maker for each @HiltWorker. */
    fun registerWorkers()

    /** Everything the app makes once, by name: the self-test makes it all. */
    fun singletons(): List<Pair<String, () -> Any?>>

    /** The classes [viewModel] knows. */
    fun viewModelTypes(): Set<KClass<*>>
}

object Graph {
    @Volatile
    private var graph: AppGraph? = null

    val current: AppGraph
        get() = graph ?: throw IllegalStateException("The app has not started: there is no graph yet")

    /** Once, before the application is made. */
    fun install(graph: AppGraph) {
        check(this.graph == null) { "The graph is there already" }
        this.graph = graph
    }
}

private object Nothing0

/**
 * A @Singleton: made once, by whichever thread asks first, while the others
 * wait. The lock lets the same thread in again, as Dagger's own does, and one
 * that threw is made again at the next call.
 */
class Single<T>(private var make: (() -> T)?) {
    private val lock = NSRecursiveLock()

    @Volatile
    private var made: Any? = Nothing0

    @Suppress("UNCHECKED_CAST")
    fun get(): T {
        val before = made
        if (before !== Nothing0) return before as T
        lock.lock()
        try {
            val now = made
            if (now !== Nothing0) return now as T
            val fresh = make!!()
            made = fresh
            make = null
            return fresh
        } finally {
            lock.unlock()
        }
    }
}

/** For a javax.inject.Provider: asked anew each time. */
class Later<T>(private val make: () -> T) : javax.inject.Provider<T> {
    override fun get(): T = make()
}

/** For a dagger.Lazy: asked once. */
class Once<T>(make: () -> T) : dagger.Lazy<T> {
    private val one = Single(make)
    override fun get(): T = one.get()
}
