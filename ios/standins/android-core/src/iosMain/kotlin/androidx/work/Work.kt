package androidx.work

import android.app.Notification
import android.content.Context
import java.util.UUID
import kotlin.reflect.KClass
import tf.tryptify.jvm.*

/** Small values that go with a piece of work, and are kept with it. */
class Data internal constructor(internal val values: Map<String, Any?>) {
    val keyValueMap: Map<String, Any?> get() = values
    fun getString(key: String): String? = values[key] as? String
    fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
    fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
    fun getFloat(key: String, defaultValue: Float): Float = values[key] as? Float ?: defaultValue
    fun getDouble(key: String, defaultValue: Double): Double = values[key] as? Double ?: defaultValue
    fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] as? Boolean ?: defaultValue
    fun getStringArray(key: String): Array<String>? = (values[key] as? List<*>)?.filterIsInstance<String>()?.toTypedArray()
    fun hasKeyWithValueOfType(key: String, klass: Class<*>): Boolean = klass.isInstance(values[key])
    fun size(): Int = values.size
    override fun equals(other: Any?): Boolean = other is Data && other.values == values
    override fun hashCode(): Int = values.hashCode()
    override fun toString(): String = "Data $values"

    class Builder {
        private val values = LinkedHashMap<String, Any?>()
        fun putString(key: String, value: String?): Builder = apply { values[key] = value }
        fun putInt(key: String, value: Int): Builder = apply { values[key] = value }
        fun putLong(key: String, value: Long): Builder = apply { values[key] = value }
        fun putFloat(key: String, value: Float): Builder = apply { values[key] = value }
        fun putDouble(key: String, value: Double): Builder = apply { values[key] = value }
        fun putBoolean(key: String, value: Boolean): Builder = apply { values[key] = value }
        fun putStringArray(key: String, value: Array<String?>): Builder = apply { values[key] = value.toList() }
        fun putAll(data: Data): Builder = apply { values.putAll(data.values) }
        fun put(key: String, value: Any?): Builder = apply {
            values[key] = when (value) {
                null, is String, is Int, is Long, is Float, is Double, is Boolean -> value
                is Array<*> -> value.toList()
                else -> throw IllegalArgumentException("Key $key has invalid type ${value::class}")
            }
        }

        fun build(): Data = Data(LinkedHashMap(values))
    }

    companion object {
        val EMPTY: Data = Data(emptyMap())
    }
}

fun workDataOf(vararg pairs: Pair<String, Any?>): Data = Data.Builder().also { for ((key, value) in pairs) it.put(key, value) }.build()

enum class NetworkType { NOT_REQUIRED, CONNECTED, UNMETERED, NOT_ROAMING, METERED }
enum class BackoffPolicy { EXPONENTIAL, LINEAR }
enum class ExistingWorkPolicy { REPLACE, KEEP, APPEND, APPEND_OR_REPLACE }
enum class OutOfQuotaPolicy { RUN_AS_NON_EXPEDITED_WORK_REQUEST, DROP_WORK_REQUEST }

class Constraints internal constructor(val requiredNetworkType: NetworkType, private val charging: Boolean) {
    fun requiresCharging(): Boolean = charging

    class Builder {
        private var network = NetworkType.NOT_REQUIRED
        private var charging = false
        fun setRequiredNetworkType(networkType: NetworkType): Builder = apply { network = networkType }
        fun setRequiresCharging(requiresCharging: Boolean): Builder = apply { charging = requiresCharging }
        fun setRequiresBatteryNotLow(requiresBatteryNotLow: Boolean): Builder = this
        fun setRequiresStorageNotLow(requiresStorageNotLow: Boolean): Builder = this
        fun setRequiresDeviceIdle(requiresDeviceIdle: Boolean): Builder = this
        fun build(): Constraints = Constraints(network, charging)
    }

    companion object {
        val NONE: Constraints = Builder().build()
    }
}

abstract class WorkRequest internal constructor(
    val id: UUID, internal val worker: KClass<out ListenableWorker>, internal val input: Data, internal val constraints: Constraints,
    val tags: Set<String>, internal val delayMs: Long, internal val backoff: BackoffPolicy, internal val backoffMs: Long,
) {
    val stringId: String get() = id.toString()

    abstract class Builder<B : Builder<B, *>, W : WorkRequest> internal constructor(internal val worker: KClass<out ListenableWorker>) {
        internal var id: UUID = UUID.randomUUID()
        internal var input = Data.EMPTY
        internal var constraints = Constraints.NONE
        internal val tags = linkedSetOf(worker.qualifiedName ?: "")
        internal var delayMs = 0L
        internal var backoff = BackoffPolicy.EXPONENTIAL
        internal var backoffMs = DEFAULT_BACKOFF_DELAY_MILLIS

        @Suppress("UNCHECKED_CAST")
        private inline fun change(block: () -> Unit): B { block(); return this as B }

        fun setId(id: UUID): B = change { this.id = id }
        fun setInputData(inputData: Data): B = change { input = inputData }
        fun setConstraints(constraints: Constraints): B = change { this.constraints = constraints }
        fun addTag(tag: String): B = change { tags += tag }

        /** In this app all work starts at once. */
        fun setExpedited(policy: OutOfQuotaPolicy): B = change { }
        fun setInitialDelay(duration: Long, timeUnit: java.util.concurrent.TimeUnit): B = change { delayMs = timeUnit.toMillis(duration) }
        fun setBackoffCriteria(backoffPolicy: BackoffPolicy, backoffDelay: Long, timeUnit: java.util.concurrent.TimeUnit): B = change {
            backoff = backoffPolicy
            backoffMs = timeUnit.toMillis(backoffDelay).coerceIn(MIN_BACKOFF_MILLIS, MAX_BACKOFF_MILLIS)
        }

        abstract fun build(): W
    }

    companion object {
        const val DEFAULT_BACKOFF_DELAY_MILLIS = 30_000L
        const val MAX_BACKOFF_MILLIS = 5 * 60 * 60 * 1000L
        const val MIN_BACKOFF_MILLIS = 10_000L
    }
}

class OneTimeWorkRequest internal constructor(b: Builder) :
    WorkRequest(b.id, b.worker, b.input, b.constraints, b.tags.toSet(), b.delayMs, b.backoff, b.backoffMs) {
    class Builder(workerClass: KClass<out ListenableWorker>) : WorkRequest.Builder<Builder, OneTimeWorkRequest>(workerClass) {
        constructor(workerClass: Class<out ListenableWorker>) : this(workerClass.kotlin)

        override fun build(): OneTimeWorkRequest = OneTimeWorkRequest(this)
    }
}

inline fun <reified W : ListenableWorker> OneTimeWorkRequestBuilder(): OneTimeWorkRequest.Builder = OneTimeWorkRequest.Builder(W::class)

class WorkInfo internal constructor(
    val id: UUID,
    val state: State,
    val tags: Set<String>,
    val outputData: Data = Data.EMPTY,
    val progress: Data = Data.EMPTY,
    val runAttemptCount: Int = 0,
    val stopReason: Int = STOP_REASON_NOT_STOPPED,
) {
    enum class State {
        ENQUEUED, RUNNING, SUCCEEDED, FAILED, BLOCKED, CANCELLED;

        val isFinished: Boolean get() = this == SUCCEEDED || this == FAILED || this == CANCELLED
    }

    override fun equals(other: Any?): Boolean = other is WorkInfo && other.id == id && other.state == state && other.tags == tags &&
        other.outputData == outputData && other.progress == progress && other.runAttemptCount == runAttemptCount && other.stopReason == stopReason

    override fun hashCode(): Int = id.hashCode() * 31 + state.hashCode()
    override fun toString(): String = "WorkInfo{id=$id, state=$state, tags=$tags}"

    companion object {
        const val STOP_REASON_NOT_STOPPED = -256
        const val STOP_REASON_UNKNOWN = -512
        const val STOP_REASON_CANCELLED_BY_APP = 1
        const val STOP_REASON_PREEMPT = 2
        const val STOP_REASON_TIMEOUT = 3
        const val STOP_REASON_CONSTRAINT_CONNECTIVITY = 7
        const val STOP_REASON_USER = 13
    }
}

class ForegroundInfo(val notificationId: Int, val notification: Notification, val foregroundServiceType: Int) {
    constructor(notificationId: Int, notification: Notification) : this(notificationId, notification, 0)
}

class WorkerParameters internal constructor(
    val id: UUID,
    val inputData: Data,
    val tags: Set<String>,
    val runAttemptCount: Int,
    internal val run: WorkRun,
)

abstract class WorkerFactory {
    /** Null: not one of this factory's; the app's registry (tf.tryptify.android.WorkerRegistry) is asked next. */
    abstract fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker?
}

class Configuration private constructor(val workerFactory: WorkerFactory?) {
    interface Provider {
        val workManagerConfiguration: Configuration
    }

    class Builder {
        private var factory: WorkerFactory? = null
        fun setWorkerFactory(workerFactory: WorkerFactory): Builder = apply { factory = workerFactory }
        fun setMinimumLoggingLevel(loggingLevel: Int): Builder = this
        fun build(): Configuration = Configuration(factory)
    }
}

/** What a worker says as it runs, to the manager that runs it. */
internal interface WorkRun {
    val stopReason: Int
    fun setProgress(data: Data)
}

abstract class ListenableWorker(private val appContext: Context, private val workerParams: WorkerParameters) {
    abstract class Result internal constructor() {
        abstract val outputData: Data

        class Success(override val outputData: Data = Data.EMPTY) : Result()
        class Failure(override val outputData: Data = Data.EMPTY) : Result()
        class Retry : Result() {
            override val outputData: Data get() = Data.EMPTY
        }

        companion object {
            fun success(): Result = Success()
            fun success(outputData: Data): Result = Success(outputData)
            fun retry(): Result = Retry()
            fun failure(): Result = Failure()
            fun failure(outputData: Data): Result = Failure(outputData)
        }
    }

    val applicationContext: Context get() = appContext
    val id: UUID get() = workerParams.id
    val inputData: Data get() = workerParams.inputData
    val tags: Set<String> get() = workerParams.tags
    val runAttemptCount: Int get() = workerParams.runAttemptCount
    val stopReason: Int get() = workerParams.run.stopReason
    val isStopped: Boolean get() = stopReason != WorkInfo.STOP_REASON_NOT_STOPPED

    internal abstract suspend fun work(): Result

    /** iOS shows no lasting notification: the work simply goes on, for as long as the app may run. */
    fun setForegroundAsync(foregroundInfo: ForegroundInfo) = Unit
    fun setProgressAsync(data: Data) = workerParams.run.setProgress(data)
}

abstract class CoroutineWorker(appContext: Context, params: WorkerParameters) : ListenableWorker(appContext, params) {
    private val params = params

    /** Runs on Dispatchers.Default, as on Android. */
    abstract suspend fun doWork(): Result
    open suspend fun getForegroundInfo(): ForegroundInfo = throw IllegalStateException("Not implemented")
    suspend fun setForeground(foregroundInfo: ForegroundInfo) = Unit
    suspend fun setProgress(data: Data) = params.run.setProgress(data)
    override suspend fun work(): Result = doWork()
}

abstract class Worker(appContext: Context, params: WorkerParameters) : ListenableWorker(appContext, params) {
    abstract fun doWork(): Result
    override suspend fun work(): Result = doWork()
}
