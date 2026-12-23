package tf.monochrome.android.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

class StreamReaderTest {
    @get:Rule val dir = TemporaryFolder()
    private fun stream() = PartialStream(File(dir.root, "15773143_LOSSLESS.bin.part"))
    private val target get() = File(dir.root, "15773143_LOSSLESS.bin")

    private fun <T> pending(block: () -> T): FutureTask<T> {
        val started = CountDownLatch(1)
        val reader = FutureTask<T> {
            started.countDown()
            block()
        }
        thread(isDaemon = true) { reader.run() }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        assertThrows(TimeoutException::class.java) { reader.get(50, TimeUnit.MILLISECONDS) }
        return reader
    }

    @Test fun coldStartReadsTheFirstChunkBeforeCompletion() {
        val s = stream()
        val reader = pending { s.openReader(0, 3000).use { it.read() } }
        assertFalse(s.file.exists())
        s.file.writeBytes(byteArrayOf(42))
        s.publish(1)
        assertEquals(42, reader.get(2, TimeUnit.SECONDS))
        assertFalse(s.isComplete)
    }

    @Test fun openingDuringRenameAndSeekingAfterwardsReadTheSameBytes() {
        val s = stream()
        s.file.writeBytes(byteArrayOf(1, 2))
        s.publish(2)
        s.openReader(0).use { early ->
            val seek = pending { s.openReader(3, 3000).use { it.read() } }
            s.file.appendBytes(byteArrayOf(3, 4))
            s.install(4, target)
            assertEquals(4, seek.get(2, TimeUnit.SECONDS))
            assertEquals(1, early.read())
            assertFalse(s.file.exists())
            assertEquals(3, s.openReader(2).use { it.read() })
            assertEquals(-1, s.openReader(4).use { it.read() })
        }
    }

    @Test fun failedRequestBeforeFirstByteSurfacesTheRealError() {
        val s = stream()
        val reader = pending { s.openReader(0, 3000).close() }
        val cause = IOException("server unavailable")
        s.fail(cause)
        val error = assertThrows(ExecutionException::class.java) { reader.get(2, TimeUnit.SECONDS) }
        assertSame(cause, error.cause)
    }

    @Test fun cancellationAndStallReleaseTheLoader() {
        val s = stream()
        assertThrows(IOException::class.java) { s.openReader(0, 15).close() }
        val reader = pending { s.openReader(0, 3000).close() }
        s.cancel()
        val error = assertThrows(ExecutionException::class.java) { reader.get(2, TimeUnit.SECONDS) }
        assertTrue(error.cause is IOException)
    }

    @Test fun startupInterruptedBySkipRestoresTheInterruptFlag() {
        val s = stream()
        val result = FutureTask {
            Thread.currentThread().interrupt()
            val error = assertThrows(IOException::class.java) { s.openReader(0).close() }
            error.cause is InterruptedException && Thread.currentThread().isInterrupted
        }
        thread(isDaemon = true) { result.run() }
        assertTrue(result.get(2, TimeUnit.SECONDS))
    }

    @Test fun emptyOrTruncatedResponseIsNeverInstalled() {
        val s = stream()
        s.file.writeBytes(byteArrayOf())
        assertThrows(IOException::class.java) { s.install(0, target) }
        s.setTotalBytes(5)
        s.file.writeBytes(byteArrayOf(1, 2))
        assertThrows(IOException::class.java) { s.install(2, target) }
        assertFalse(target.exists())
        assertFalse(s.isComplete)
    }

    @Test fun multipleReadersCanRaceWithInstall() {
        repeat(40) { i ->
            val s = stream()
            s.file.writeBytes(byteArrayOf(i.toByte()))
            s.publish(1)
            val start = CountDownLatch(1)
            val readers = List(4) {
                FutureTask {
                    start.await()
                    s.openReader(0).use { it.read() }
                }.also { task -> thread(isDaemon = true) { task.run() } }
            }
            start.countDown()
            s.install(1, target)
            readers.forEach { assertEquals(i, it.get(2, TimeUnit.SECONDS)) }
            assertTrue(target.delete())
        }
    }
}
