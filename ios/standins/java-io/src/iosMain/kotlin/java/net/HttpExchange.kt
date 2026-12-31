package java.net

import java.io.IOException
import java.io.InputStream
import java.nio.checkBounds
import javax.net.ssl.SSLException
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSCondition
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookieAcceptPolicy
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorDNSLookupFailed
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNetworkConnectionLost
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorTimedOut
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
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.darwin.NSObject
import platform.posix.memcpy
import tf.tryptify.io.Lock

internal class HttpAnswer(val code: Int, val headers: Map<String, String>, val address: String?)

/**
 * A request under way. NSURLSession tells of it on a queue of its own; the
 * caller waits here for what it wants next. When more has come than is being
 * read, the task is held back until the reader has caught up, so a file of any
 * size takes a few megabytes.
 */
internal class HttpExchange(
    address: String,
    method: String,
    headers: Map<String, String>,
    body: ByteArray?,
    val followRedirects: Boolean,
    private val answerTimeout: Long,
    private val readTimeout: Long,
) {
    private val host = address.substringAfter("://").substringBefore('/')
    private val changed = NSCondition()

    // All under the condition's lock.
    private var answer: HttpAnswer? = null
    private val pieces = ArrayDeque<ByteArray>()
    private var used = 0
    private var held = 0L
    private var paused = false
    private var finished = false
    private var cancelled = false
    private var error: IOException? = null

    private val task: NSURLSessionDataTask
    private val packed = headers.keys.none { it.equals("Accept-Encoding", ignoreCase = true) }

    init {
        // As Android's NetworkOnMainThreadException: a wait here would freeze the screen.
        check(!NSThread.isMainThread) { "network on the main thread" }
        task = autoreleasepool {
            val url = NSURL.URLWithString(address) ?: throw MalformedURLException("not an address iOS can open: $address")
            val request = NSMutableURLRequest(url)
            request.setHTTPMethod(method)
            headers.forEach { (k, v) -> request.setValue(v, forHTTPHeaderField = k) }
            // The waits are timed here; the system's own would count a held back body as a silent server.
            request.setTimeoutInterval(DAY)
            if (body != null) request.setHTTPBody(body.toNSData())
            Transport.session.dataTaskWithRequest(request)
        }
        Transport.add(task, this)
        task.resume()
    }

    private inline fun <T> locked(block: () -> T): T {
        changed.lock()
        try {
            return block()
        } finally {
            changed.unlock()
        }
    }

    // --- Told by the session

    fun answered(response: NSHTTPURLResponse) = locked {
        val headers = LinkedHashMap<String, String>()
        response.allHeaderFields.forEach { (k, v) -> headers[k.toString()] = v.toString() }
        // The session has unpacked the body, so what the headers say of it is no longer so.
        val coding = headers.keys.firstOrNull { it.equals("Content-Encoding", ignoreCase = true) }
        if (packed && coding != null) headers.keys.removeAll { it == coding || it.equals("Content-Length", ignoreCase = true) }
        answer = HttpAnswer(response.statusCode.toInt(), headers, response.URL?.absoluteString)
        changed.broadcast()
    }

    fun received(data: NSData) {
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isEmpty()) return
        bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        locked {
            if (cancelled) return@locked
            pieces.addLast(bytes)
            held += bytes.size
            if (held > FULL && !paused) {
                paused = true
                task.suspend()
            }
            changed.broadcast()
        }
    }

    fun completed(failure: NSError?) = locked {
        finished = true
        if (failure != null && error == null) error = meaning(failure)
        changed.broadcast()
    }

    private fun meaning(e: NSError): IOException {
        val text = e.localizedDescription
        if (e.domain != NSURLErrorDomain) return IOException(text)
        return when (e.code) {
            NSURLErrorTimedOut -> SocketTimeoutException("timeout")
            NSURLErrorCannotFindHost, NSURLErrorDNSLookupFailed, NSURLErrorNotConnectedToInternet ->
                UnknownHostException("Unable to resolve host \"$host\": $text")
            NSURLErrorCannotConnectToHost -> ConnectException("Failed to connect to $host: $text")
            NSURLErrorNetworkConnectionLost -> SocketException("Connection reset: $text")
            NSURLErrorCancelled -> SocketException("Socket closed")
            in -1206L..-1200L -> SSLException(text)
            else -> IOException(text)
        }
    }

    // --- Asked by the caller

    /** Waits until [ready], at most [timeout] ms (0: for ever). A wait that runs out ends the request. */
    private fun await(timeout: Long, ready: () -> Boolean) {
        val until = if (timeout > 0) NSDate.dateWithTimeIntervalSinceNow(timeout / 1000.0) else null
        while (!ready()) {
            if (until == null) {
                changed.wait()
            } else if (!changed.waitUntilDate(until) && !ready()) {
                if (error == null) error = SocketTimeoutException("timeout")
                drop()
                throw error!!
            }
        }
    }

    fun answer(): HttpAnswer = autoreleasepool {
        locked {
            await(answerTimeout) { answer != null || finished || cancelled }
            answer ?: throw error ?: SocketException("Socket closed")
        }
    }

    fun body(): InputStream = Body()

    private inner class Body : InputStream() {
        private var closed = false
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            checkBounds(off, len, b.size)
            if (closed) throw IOException("closed")
            if (len == 0) return 0
            return autoreleasepool {
                locked {
                    await(readTimeout) { pieces.isNotEmpty() || finished || cancelled }
                    val piece = pieces.firstOrNull()
                    if (piece == null) {
                        error?.let { throw it }
                        if (cancelled) throw SocketException("Socket closed")
                        return@locked -1
                    }
                    val n = minOf(len, piece.size - used)
                    piece.copyInto(b, off, used, used + n)
                    used += n
                    if (used == piece.size) {
                        pieces.removeFirst()
                        held -= piece.size
                        used = 0
                        if (paused && held < LOW) {
                            paused = false
                            task.resume()
                        }
                    }
                    n
                }
            }
        }
        override fun available(): Int = locked { pieces.firstOrNull()?.let { it.size - used } ?: 0 }

        /** What was not read is not waited for: the request ends. */
        override fun close() {
            if (closed) return
            closed = true
            locked { if (!finished) drop() else pieces.clear() }
        }
    }

    private fun drop() {
        cancelled = true
        pieces.clear()
        held = 0
        used = 0
        task.cancel()
        // A held back task hears of its end only once it goes on.
        if (paused) { paused = false; task.resume() }
        changed.broadcast()
    }

    fun cancel() = locked { if (!finished && !cancelled) drop() }

    private companion object {
        const val DAY = 86400.0
        const val FULL = 4L * 1024 * 1024
        const val LOW = 1L * 1024 * 1024
    }
}

private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

/** One session for all requests, so that a connection to a server is used again. */
private object Transport {
    private val lock = Lock()
    private val running = HashMap<ULong, HttpExchange>()

    fun add(task: NSURLSessionTask, exchange: HttpExchange) = lock.with { running[task.taskIdentifier] = exchange }
    private fun of(task: NSURLSessionTask): HttpExchange? = lock.with { running[task.taskIdentifier] }
    private fun end(task: NSURLSessionTask): HttpExchange? = lock.with { running.remove(task.taskIdentifier) }

    val session: NSURLSession by lazy {
        val configuration = NSURLSessionConfiguration.defaultSessionConfiguration
        configuration.requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
        configuration.URLCache = null
        configuration.HTTPCookieStorage = null
        configuration.HTTPShouldSetCookies = false
        configuration.HTTPCookieAcceptPolicy = NSHTTPCookieAcceptPolicy.NSHTTPCookieAcceptPolicyNever
        configuration.timeoutIntervalForRequest = 86400.0
        configuration.timeoutIntervalForResource = 7 * 86400.0
        configuration.waitsForConnectivity = false
        val queue = NSOperationQueue()
        queue.maxConcurrentOperationCount = 1
        NSURLSession.sessionWithConfiguration(configuration, Listener(), queue)
    }

    private class Listener : NSObject(), NSURLSessionDataDelegateProtocol {
        override fun URLSession(
            session: NSURLSession,
            dataTask: NSURLSessionDataTask,
            didReceiveResponse: NSURLResponse,
            completionHandler: (NSURLSessionResponseDisposition) -> Unit,
        ) {
            (didReceiveResponse as? NSHTTPURLResponse)?.let { of(dataTask)?.answered(it) }
            completionHandler(NSURLSessionResponseAllow)
        }

        override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) {
            of(dataTask)?.received(didReceiveData)
        }

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
            end(task)?.completed(didCompleteWithError)
        }

        /** Not followed: the redirect itself is the answer. */
        override fun URLSession(
            session: NSURLSession,
            task: NSURLSessionTask,
            willPerformHTTPRedirection: NSHTTPURLResponse,
            newRequest: NSURLRequest,
            completionHandler: (NSURLRequest?) -> Unit,
        ) {
            val from = willPerformHTTPRedirection.URL?.scheme?.lowercase()
            val follow = of(task)?.followRedirects == true && newRequest.URL?.scheme?.lowercase() == from
            completionHandler(if (follow) newRequest else null)
        }
    }
}
