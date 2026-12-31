package tf.tryptify.media.decode

import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.min
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.HTTPBody
import platform.Foundation.HTTPMethod
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorAppTransportSecurityRequiresSecureConnection
import platform.Foundation.NSURLErrorBadServerResponse
import platform.Foundation.NSURLErrorCannotParseResponse
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNetworkConnectionLost
import platform.Foundation.NSURLErrorTimedOut
import platform.Foundation.NSURLErrorUnknown
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.NSURLSessionTask
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.darwin.NSObject
import platform.posix.memcpy
import tf.tryptify.jvm.InterruptedException
import tf.tryptify.jvm.Thread

/** Why iOS gave no bytes. */
class HttpFailure(
    message: String?,
    val code: Int,
    /** The network's doing, rather than the address's or the server's. */
    val connection: Boolean = true,
    /** iOS allows no plain http there. */
    val cleartext: Boolean = false,
) : IOException(message)

/**
 * One answer to one request, read as it comes. A blocked [open] or [read]
 * ends with an InterruptedIOException when its thread is interrupted.
 */
abstract class HttpStream {
    abstract val status: Int
    abstract val message: String?

    /** The address that answered in the end. */
    abstract val address: String
    abstract val headers: Map<String, List<String>>

    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    /** The bytes read, or -1 at the end. */
    abstract fun read(buffer: ByteArray, offset: Int, length: Int): Int
    abstract fun close()

    fun readAtMost(most: Int): ByteArray {
        val all = ByteArray(most)
        var have = 0
        while (have < most) {
            val n = read(all, have, most - have)
            if (n < 0) break
            have += n
        }
        return all.copyOf(have)
    }

    companion object {
        fun open(
            address: String,
            method: String = "GET",
            body: ByteArray? = null,
            headers: Map<String, String> = emptyMap(),
            connectTimeoutMs: Int = 15_000,
            readTimeoutMs: Int = 15_000,
            crossProtocolRedirects: Boolean = true,
        ): HttpStream {
            val url = NSURL.URLWithString(address) ?: throw HttpFailure("Not an address", 0, connection = false)
            val request = NSMutableURLRequest(url)
            request.setHTTPMethod(method)
            body?.let { request.setHTTPBody(it.toData()) }
            for ((name, value) in headers) request.setValue(value, forHTTPHeaderField = name)
            // iOS has one patience for both: how long nothing at all may come.
            request.setTimeoutInterval(maxOf(connectTimeoutMs, readTimeoutMs) / 1000.0)
            val stream = SessionStream(address, headers, crossProtocolRedirects)
            try {
                autoreleasepool { stream.start(request) }
            } catch (e: HttpFailure) {
                stream.close()
                // Old Shoutcast servers answer "ICY 200 OK", which is no HTTP to iOS.
                if (method == "GET" && url.scheme?.lowercase() == "http" && e.code in MAY_BE_ICY && headers.keys.any { it.equals("Icy-MetaData", ignoreCase = true) }) {
                    icy(address, headers, connectTimeoutMs, readTimeoutMs)?.let { return it }
                }
                throw e
            } catch (e: IOException) {
                stream.close()
                throw e
            }
            return stream
        }

        /** Null when that server is no better understood this way. */
        private fun icy(address: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): HttpStream? {
            val made = try {
                IcyStream.open(address, headers, connectTimeoutMs, readTimeoutMs)
            } catch (e: InterruptedIOException) {
                throw e
            } catch (_: IOException) {
                return null
            }
            if (made.status in 200..299) return made
            made.close()
            return null
        }

        private val MAY_BE_ICY = setOf(
            NSURLErrorCannotParseResponse.toInt(), NSURLErrorBadServerResponse.toInt(), NSURLErrorNetworkConnectionLost.toInt(), NSURLErrorUnknown.toInt(),
        )
    }
}

internal fun ByteArray.toData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

internal fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

/** The one NSURLSession, so that one song's segments and seeks share their connections. */
private object Sessions {
    private val lock = ReentrantLock()
    private val running = HashMap<ULong, SessionStream>()

    private val session: NSURLSession by lazy {
        val config = NSURLSessionConfiguration.ephemeralSessionConfiguration
        config.requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
        config.URLCache = null
        config.HTTPCookieStorage = null
        config.HTTPShouldSetCookies = false
        config.HTTPMaximumConnectionsPerHost = 8
        config.waitsForConnectivity = false
        // A radio station plays for days.
        config.timeoutIntervalForResource = 30.0 * 24 * 3600
        val queue = NSOperationQueue()
        queue.maxConcurrentOperationCount = 1
        queue.name = "tf.tryptify.http"
        NSURLSession.sessionWithConfiguration(config, Told(), queue)
    }

    fun start(request: NSURLRequest, stream: SessionStream): NSURLSessionDataTask {
        val task = session.dataTaskWithRequest(request)
        lock.lock()
        try {
            running[task.taskIdentifier] = stream
        } finally {
            lock.unlock()
        }
        task.resume()
        return task
    }

    fun of(task: NSURLSessionTask): SessionStream? {
        lock.lock()
        try {
            return running[task.taskIdentifier]
        } finally {
            lock.unlock()
        }
    }

    fun forget(task: NSURLSessionTask) {
        lock.lock()
        try {
            running.remove(task.taskIdentifier)
        } finally {
            lock.unlock()
        }
    }

    // A class, not an object: Kotlin/Native cannot build an object that is an Objective-C class.
    private class Told : NSObject(), NSURLSessionDataDelegateProtocol {
        override fun URLSession(
            session: NSURLSession,
            dataTask: NSURLSessionDataTask,
            didReceiveResponse: NSURLResponse,
            completionHandler: (NSURLSessionResponseDisposition) -> Unit,
        ) {
            of(dataTask)?.answered(didReceiveResponse)
            completionHandler(NSURLSessionResponseAllow)
        }

        override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) {
            of(dataTask)?.came(didReceiveData, dataTask)
        }

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
            val stream = of(task)
            forget(task)
            stream?.ended(didCompleteWithError)
        }

        override fun URLSession(
            session: NSURLSession,
            task: NSURLSessionTask,
            willPerformHTTPRedirection: NSHTTPURLResponse,
            newRequest: NSURLRequest,
            completionHandler: (NSURLRequest?) -> Unit,
        ) {
            completionHandler(of(task)?.redirected(newRequest))
        }
    }
}

private class SessionStream(
    private val asked: String,
    private val sent: Map<String, String>,
    private val crossProtocolRedirects: Boolean,
) : HttpStream() {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var task: NSURLSessionDataTask? = null

    // Under [lock].
    private var response: NSHTTPURLResponse? = null
    private val chunks = ArrayDeque<ByteArray>()
    private var taken = 0       // of the first chunk
    private var held = 0
    private var resting = false // the task is told to wait: enough is held
    private var over = false
    private var failure: IOException? = null

    override val status: Int get() = response?.statusCode?.toInt() ?: -1
    override val message: String? get() = response?.let { NSHTTPURLResponse.localizedStringForStatusCode(it.statusCode) }
    override val address: String get() = response?.URL?.absoluteString ?: asked
    override val headers: Map<String, List<String>> by lazy {
        response?.allHeaderFields?.entries?.associate { (k, v) -> k.toString() to listOf(v.toString()) }.orEmpty()
    }

    fun start(request: NSURLRequest) {
        val made = Sessions.start(request, this)
        lock.lock()
        try {
            task = made
            while (response == null && failure == null && !over) await()
            if (response == null) throw failure ?: HttpFailure("No answer", 0)
        } finally {
            lock.unlock()
        }
    }

    private fun await() {
        try {
            changed.await()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("interrupted")
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var wake: NSURLSessionDataTask? = null
        lock.lock()
        val count: Int
        try {
            while (chunks.isEmpty()) {
                // What came before a broken line is still good; the break is told after it.
                failure?.let { throw it }
                if (over) return -1
                await()
            }
            val first = chunks.first()
            count = min(length, first.size - taken)
            first.copyInto(buffer, offset, taken, taken + count)
            taken += count
            held -= count
            if (taken == first.size) {
                chunks.removeFirst()
                taken = 0
            }
            if (resting && held < LOW) {
                resting = false
                wake = task
            }
        } finally {
            lock.unlock()
        }
        wake?.resume()
        return count
    }

    override fun close() {
        lock.lock()
        val running: NSURLSessionDataTask?
        try {
            running = task.takeIf { !over }
            over = true
            chunks.clear()
            held = 0
            taken = 0
            changed.signalAll()
        } finally {
            lock.unlock()
        }
        running?.let {
            Sessions.forget(it)
            it.cancel()
        }
    }

    // ---- on the session's queue

    fun answered(answer: NSURLResponse) = locked {
        response = answer as? NSHTTPURLResponse
        if (response == null) failure = HttpFailure("Not an HTTP answer", 0, connection = false)
        changed.signalAll()
    }

    fun came(data: NSData, from: NSURLSessionDataTask) {
        val bytes = data.toByteArray()
        if (bytes.isEmpty()) return
        val enough = locked {
            if (over) return
            chunks.addLast(bytes)
            held += bytes.size
            changed.signalAll()
            (!resting && held > HIGH).also { if (it) resting = true }
        }
        // Radio and a song far ahead: the server waits until some is read.
        if (enough) {
            from.suspend()
            // Read empty in the meantime, between the two.
            val again = locked { !resting }
            if (again) from.resume()
        }
    }

    fun ended(error: NSError?) = locked {
        if (!over) {
            over = true
            if (error != null) failure = failureOf(error)
        }
        changed.signalAll()
    }

    /** The request to go on with, or null to take the redirect itself for the answer. */
    fun redirected(next: NSURLRequest): NSURLRequest? {
        val to = next.URL?.scheme?.lowercase()
        if (to != "http" && to != "https") return null
        if (!crossProtocolRedirects && to != asked.substringBefore(':').lowercase()) return null
        // As Media3 does, every hop is asked with the headers of the first.
        val request = NSMutableURLRequest(next.URL!!)
        request.setHTTPMethod(next.HTTPMethod() ?: "GET")
        request.setHTTPBody(next.HTTPBody())
        request.setTimeoutInterval(next.timeoutInterval)
        for ((name, value) in sent) request.setValue(value, forHTTPHeaderField = name)
        return request
    }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun failureOf(error: NSError): IOException {
        val code = if (error.domain == NSURLErrorDomain) error.code.toInt() else 0
        // Never the address: it may hold a sign-in.
        val text = error.localizedDescription
        return when (code) {
            NSURLErrorTimedOut.toInt() -> SocketTimeoutException(text)
            NSURLErrorAppTransportSecurityRequiresSecureConnection.toInt() -> HttpFailure(text, code, cleartext = true)
            else -> HttpFailure(text, code)
        }
    }

    private companion object {
        /** Held between the network and the reader: the loader has a buffer of its own. */
        const val HIGH = 1024 * 1024
        const val LOW = 256 * 1024
    }
}
