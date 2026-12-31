package androidx.hilt.work

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import javax.inject.Inject

@Target(AnnotationTarget.CLASS)
annotation class HiltWorker

/** The graph gives its workers to tf.tryptify.android.WorkerRegistry, which is asked when this says it has none. */
class HiltWorkerFactory @Inject constructor() : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? = null
}
