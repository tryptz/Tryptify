package androidx.work

import android.app.PendingIntent
import android.content.Context
import android.content.PreferenceText
import android.content.SharedPreferences
import android.net.NetworkCapabilities
import android.net.NetworkPath
import android.util.Log
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import platform.Foundation.NSRecursiveLock
import tf.tryptify.android.AppContext
import tf.tryptify.android.BackgroundTime
import tf.tryptify.android.WorkerRegistry

/** Told nothing more: each thing asked of the manager is done by the time it returns. */
class Operation internal constructor() {
    suspend fun await() = Unit
}

/** What is still to be done, as it is written down for the next start. */
internal class Work(
    val id: UUID, val worker: String, val name: String?, val input: Data, val tags: Set<String>, val network: NetworkType,
    val delayMs: Long, val backoff: BackoffPolicy, val backoffMs: Long, val after: List<UUID>,
) {
    var state = WorkInfo.State.ENQUEUED
    var attempts = 0
    var output = Data.EMPTY
    var progress = Data.EMPTY
    var stopReason = WorkInfo.STOP_REASON_NOT_STOPPED
    var job: Job? = null

    /** Runs begun and never ended: the app was closed, or went down, in the middle. */
    var broken = 0

    fun info() = WorkInfo(id, state, tags, output, progress, attempts, stopReason)
}

/**
 * Android's WorkManager, inside the app: the same order, waiting and trying
 * again, on coroutines. Work goes on while the app may run, which in the
 * background is not long; what is unfinished is written down and taken up at
 * the next start.
 */
class WorkManager private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = NSRecursiveLock()

    /** In the order they came. Finished ones stay for this run, for whoever watches. */
    private val works = ArrayList<Work>()
    private val shown = MutableStateFlow<List<Pair<String?, WorkInfo>>>(emptyList())
    private val store: SharedPreferences by lazy { context.getSharedPreferences("androidx.work", Context.MODE_PRIVATE) }
    private var hold: BackgroundTime.Hold? = null

    val configuration: Configuration? by lazy { (context.applicationContext as? Configuration.Provider)?.workManagerConfiguration }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    // --- Asking for work

    fun enqueue(request: WorkRequest): Operation = locked { add(request, null, emptyList()) }
    fun enqueue(requests: List<WorkRequest>): Operation = locked { requests.forEach { add(it, null, emptyList()) }; Operation() }
    fun enqueueUniqueWork(uniqueWorkName: String, existingWorkPolicy: ExistingWorkPolicy, request: OneTimeWorkRequest): Operation =
        enqueueUniqueWork(uniqueWorkName, existingWorkPolicy, listOf(request))

    fun enqueueUniqueWork(uniqueWorkName: String, existingWorkPolicy: ExistingWorkPolicy, requests: List<OneTimeWorkRequest>): Operation = locked {
        val same = works.filter { it.name == uniqueWorkName }
        var after = emptyList<UUID>()
        if (same.isNotEmpty()) when (existingWorkPolicy) {
            ExistingWorkPolicy.KEEP -> {
                if (same.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }) return Operation()
                drop(same)
            }
            ExistingWorkPolicy.REPLACE -> drop(same)
            ExistingWorkPolicy.APPEND, ExistingWorkPolicy.APPEND_OR_REPLACE -> {
                val last = same.filter { one -> same.none { one.id in it.after } }
                val broken = last.any { it.state == WorkInfo.State.FAILED || it.state == WorkInfo.State.CANCELLED }
                if (broken && existingWorkPolicy == ExistingWorkPolicy.APPEND_OR_REPLACE) drop(same) else after = last.map { it.id }
            }
        }
        requests.forEach { add(it, uniqueWorkName, after) }
        Operation()
    }

    /** Stopped if going, and forgotten. */
    private fun drop(old: List<Work>) {
        old.forEach { end(it, WorkInfo.State.CANCELLED, WorkInfo.STOP_REASON_CANCELLED_BY_APP) }
        works.removeAll(old)
        changed()
    }

    private fun add(request: WorkRequest, name: String?, after: List<UUID>): Operation {
        val work = Work(
            request.id, request.worker.qualifiedName ?: "", name, request.input, request.tags, request.constraints.requiredNetworkType,
            request.delayMs, request.backoff, request.backoffMs, after,
        )
        works += work
        settle(work)
        return Operation()
    }

    /** Where a piece of work stands by those it comes after; begun when nothing is in its way. */
    private fun settle(work: Work) {
        val before = work.after.mapNotNull { id -> works.firstOrNull { it.id == id }?.state }
        work.state = when {
            before.any { it == WorkInfo.State.FAILED } -> WorkInfo.State.FAILED
            before.any { it == WorkInfo.State.CANCELLED } -> WorkInfo.State.CANCELLED
            before.any { !it.isFinished } -> WorkInfo.State.BLOCKED
            else -> WorkInfo.State.ENQUEUED
        }
        keep(work)
        changed()
        if (work.state == WorkInfo.State.ENQUEUED) begin(work, work.delayMs) else if (work.state.isFinished) follow(work)
    }

    private fun follow(done: Work) = works.filter { done.id in it.after && it.state == WorkInfo.State.BLOCKED }.forEach { settle(it) }

    // --- Doing it

    private fun begin(work: Work, waitMs: Long) {
        if (!open) return
        // Not started before it is written where a cancel looks for it.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (waitMs > 0) delay(waitMs)
            run(work)
        }
        work.job = job
        job.start()
    }

    private suspend fun run(work: Work) {
        if (work.network != NetworkType.NOT_REQUIRED) connected(work.network).first { it }
        val run = Run(work)
        locked {
            if (work.state != WorkInfo.State.ENQUEUED) return
            work.state = WorkInfo.State.RUNNING
            work.stopReason = WorkInfo.STOP_REASON_NOT_STOPPED
            work.broken++
            keep(work)
            changed()
        }
        val parameters = WorkerParameters(work.id, work.input, work.tags, work.attempts, run)
        val result = try {
            val worker = configuration?.workerFactory?.createWorker(context, work.worker, parameters)
                ?: WorkerRegistry.make(work.worker, context, parameters)
            if (worker == null) {
                Log.e(TAG, "Could not create Worker ${work.worker}")
                ListenableWorker.Result.failure()
            } else {
                guarded(work, worker)
            }
        } catch (e: CancellationException) {
            // Cancelled from outside, everything is settled there. One the worker threw of itself has failed.
            if (work.stopReason != WorkInfo.STOP_REASON_NOT_STOPPED) return
            ListenableWorker.Result.failure()
        } catch (e: Throwable) {
            Log.e(TAG, "${work.worker} failed because it threw an exception/error", e)
            ListenableWorker.Result.failure()
        }
        locked {
            if (work.state != WorkInfo.State.RUNNING) return
            work.broken = 0
            when (result) {
                null -> { // Offline: from the start again once there is a net, as on Android.
                    work.state = WorkInfo.State.ENQUEUED
                    work.attempts++
                    keep(work)
                    changed()
                    begin(work, 0)
                }
                is ListenableWorker.Result.Success -> {
                    work.output = result.outputData
                    end(work, WorkInfo.State.SUCCEEDED)
                }
                is ListenableWorker.Result.Retry -> {
                    work.attempts++
                    work.state = WorkInfo.State.ENQUEUED
                    keep(work)
                    changed()
                    begin(work, backoff(work.backoff, work.backoffMs, work.attempts))
                }
                else -> {
                    work.output = result.outputData
                    end(work, WorkInfo.State.FAILED)
                }
            }
        }
    }

    /** The worker's own answer, or null when the net it needs went away under it. */
    private suspend fun guarded(work: Work, worker: ListenableWorker): ListenableWorker.Result? {
        if (work.network == NetworkType.NOT_REQUIRED) return worker.work()
        var offline = false
        var answer: ListenableWorker.Result? = null
        kotlinx.coroutines.coroutineScope {
            val doing = launch(start = CoroutineStart.LAZY) { answer = worker.work() }
            val watch = launch {
                connected(work.network).collectLatest { there ->
                    if (there) return@collectLatest
                    // Almost at once, as on Android. A worker left running without a net uses up every
                    // try its songs have in a second or two; one that is stopped keeps them. The little
                    // wait is for a path that only changes.
                    delay(200)
                    offline = true
                    locked { if (work.state == WorkInfo.State.RUNNING) work.stopReason = WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY }
                    doing.cancel()
                }
            }
            doing.join()
            watch.cancel()
        }
        if (answer == null && !offline) {
            kotlin.coroutines.coroutineContext.ensureActive()
            throw CancellationException("${work.worker} cancelled itself")
        }
        return answer
    }

    private fun connected(type: NetworkType): Flow<Boolean> = callbackFlow {
        val stop = NetworkPath.listen { state ->
            trySend(
                state != null && (type != NetworkType.UNMETERED || state.capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)),
            )
        }
        awaitClose { stop() }
    }.conflate().distinctUntilChanged()

    private inner class Run(private val work: Work) : WorkRun {
        override val stopReason: Int get() = work.stopReason
        override fun setProgress(data: Data) = locked {
            if (work.state == WorkInfo.State.RUNNING) {
                work.progress = data
                changed()
            }
        }
    }

    private fun end(work: Work, state: WorkInfo.State, reason: Int = WorkInfo.STOP_REASON_NOT_STOPPED) {
        if (work.state.isFinished) return
        val going = work.job
        work.job = null
        work.state = state
        if (reason != WorkInfo.STOP_REASON_NOT_STOPPED) {
            // Before the worker hears of it: it asks why as it is stopped.
            work.stopReason = reason
            going?.cancel()
        }
        store.edit().remove(work.id.toString()).apply()
        changed()
        follow(work)
    }

    // --- Taking it back

    fun cancelUniqueWork(uniqueWorkName: String): Operation = cancel { it.name == uniqueWorkName }
    fun cancelAllWorkByTag(tag: String): Operation = cancel { tag in it.tags }
    fun cancelWorkById(id: UUID): Operation = cancel { it.id == id }
    fun cancelAllWork(): Operation = cancel { true }
    fun pruneWork(): Operation = locked { works.removeAll { it.state.isFinished }; changed(); Operation() }
    fun createCancelPendingIntent(id: UUID): PendingIntent = PendingIntent { cancelWorkById(id) }

    private inline fun cancel(which: (Work) -> Boolean): Operation = locked {
        works.filter(which).forEach { end(it, WorkInfo.State.CANCELLED, WorkInfo.STOP_REASON_CANCELLED_BY_APP) }
        Operation()
    }

    // --- Watching

    fun getWorkInfosForUniqueWorkFlow(uniqueWorkName: String): Flow<List<WorkInfo>> = watch { name, _ -> name == uniqueWorkName }
    fun getWorkInfosByTagFlow(tag: String): Flow<List<WorkInfo>> = watch { _, info -> tag in info.tags }
    fun getWorkInfoByIdFlow(id: UUID): Flow<WorkInfo?> = watch { _, info -> info.id == id }.map { it.firstOrNull() }.distinctUntilChanged()

    private fun watch(which: (String?, WorkInfo) -> Boolean): Flow<List<WorkInfo>> =
        shown.map { all -> all.filter { which(it.first, it.second) }.map { it.second } }.distinctUntilChanged()

    private fun changed() {
        shown.value = works.map { it.name to it.info() }
        val busy = works.any { it.state == WorkInfo.State.RUNNING }
        if (busy && hold == null) hold = BackgroundTime.hold("work")
        if (!busy) {
            hold?.release()
            hold = null
        }
    }

    // --- Written down

    private fun keep(work: Work) {
        if (work.state.isFinished) store.edit().remove(work.id.toString()).apply()
        else store.edit().putString(work.id.toString(), WorkText.write(work, works.indexOf(work))).apply()
    }

    /** Whether the app can make its workers yet. Until then work is taken, and waits. */
    private var open = false

    init {
        read()
        // iOS ends an app it has put to sleep without a word: no fault of the work's.
        tf.tryptify.android.onMain {
            tf.tryptify.android.IosHost.onBackground {
                locked { works.filter { it.state == WorkInfo.State.RUNNING }.forEach { it.broken = 0; keep(it) } }
            }
        }
    }

    internal fun open() = locked {
        if (open) return
        open = true
        works.filter { it.state == WorkInfo.State.ENQUEUED }.forEach { begin(it, it.delayMs) }
    }

    /** What the last run left. Work that never came through three starts is let go: it may be what ends the app. */
    private fun read() {
        val left = store.all.values.mapNotNull { text -> (text as? String)?.let { WorkText.read(it) } }.sortedBy { it.first }.map { it.second }
        for (work in left) {
            if (work.broken >= 3) {
                Log.w(TAG, "${work.worker} did not come through three times; let go")
                store.edit().remove(work.id.toString()).apply()
                continue
            }
            works += work
        }
        works.toList().forEach { settle(it) }
    }

    companion object {
        private const val TAG = "WM-WorkerWrapper"

        private val one by lazy { WorkManager(AppContext.current) }
        fun getInstance(context: Context): WorkManager = one
        fun isInitialized(): Boolean = true

        /** 30 s, 60 s, 120 s... or 30, 60, 90; never over five hours. */
        internal fun backoff(policy: BackoffPolicy, delayMs: Long, attempt: Int): Long = when (policy) {
            BackoffPolicy.LINEAR -> delayMs * attempt
            BackoffPolicy.EXPONENTIAL -> delayMs shl (attempt - 1).coerceIn(0, 20)
        }.coerceAtMost(WorkRequest.MAX_BACKOFF_MILLIS)
    }
}

/** A piece of work as text, and back. */
internal object WorkText {
    fun write(work: Work, order: Int): String {
        val map = LinkedHashMap<String, Any>()
        map["id"] = work.id.toString()
        map["order"] = order
        map["worker"] = work.worker
        work.name?.let { map["name"] = it }
        map["tags"] = work.tags
        map["network"] = work.network.name
        map["backoff"] = work.backoff.name
        map["backoffMs"] = work.backoffMs
        map["after"] = work.after.mapTo(LinkedHashSet()) { it.toString() }
        map["attempts"] = work.attempts
        map["broken"] = work.broken
        for ((key, value) in work.input.values) when (value) {
            null -> map["null.$key"] = true
            is String, is Int, is Long, is Float, is Boolean -> map["in.$key"] = value
            is Double -> map["double.$key"] = value.toRawBits()
            is List<*> -> {
                map["size.$key"] = value.size
                value.forEachIndexed { i, one -> if (one is String) map["item.$i.$key"] = one }
            }
        }
        return PreferenceText.write(map)
    }

    fun read(text: String): Pair<Int, Work>? {
        val map = PreferenceText.parse(text)
        val input = LinkedHashMap<String, Any?>()
        for ((key, value) in map) {
            val name = key.substringAfter('.')
            when (key.substringBefore('.', "")) {
                "null" -> input[name] = null
                "in" -> input[name] = value
                "double" -> input[name] = Double.fromBits(value as Long)
                "size" -> input[name] = List(value as Int) { map["item.$it.$name"] }
            }
        }
        return try {
            @Suppress("UNCHECKED_CAST")
            val work = Work(
                UUID.fromString(map["id"] as String), map["worker"] as String, map["name"] as String?, Data(input),
                (map["tags"] as Set<String>?).orEmpty(), NetworkType.valueOf(map["network"] as String), 0L,
                BackoffPolicy.valueOf(map["backoff"] as String), map["backoffMs"] as Long,
                (map["after"] as Set<String>?).orEmpty().map { UUID.fromString(it) },
            )
            work.attempts = map["attempts"] as Int
            work.broken = map["broken"] as Int
            (map["order"] as Int) to work
        } catch (e: Exception) {
            null
        }
    }
}
