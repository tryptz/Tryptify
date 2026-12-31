package tf.tryptify.android

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlin.reflect.KClass

/**
 * How each of the app's workers is made. Android makes them by name; the
 * app's wiring fills this at start. No work begins before [ready]
 * ([IosHost.open] calls it), which also takes up what the last run left
 * unfinished.
 */
object WorkerRegistry {
    private val factories = HashMap<String, (Context, WorkerParameters) -> ListenableWorker>()

    fun <W : ListenableWorker> register(type: KClass<W>, make: (Context, WorkerParameters) -> W) { factories[type.qualifiedName!!] = make }
    inline fun <reified W : ListenableWorker> register(noinline make: (Context, WorkerParameters) -> W) = register(W::class, make)

    internal fun make(className: String, context: Context, parameters: WorkerParameters): ListenableWorker? =
        factories[className]?.invoke(context, parameters)

    fun ready() = WorkManager.getInstance(AppContext.current).open()
}
