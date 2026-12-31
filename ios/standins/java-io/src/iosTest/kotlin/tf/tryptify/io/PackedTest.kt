package tf.tryptify.io

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.tukaani.xz.MemoryLimitException
import org.tukaani.xz.XZInputStream
import platform.Foundation.NSTemporaryDirectory
import tf.tryptify.jvm.writeBytes

class PackedTest {
    private fun decode(s: String) = Base64.getDecoder().decode(s)
    private val lines = buildString { for (i in 0 until 400) append("line ${i % 37} of the presets\n") }.encodeToByteArray()

    private val xz = "/Td6WFoAAATm1rRGAgAhARYAAAB0L+Wj4COBAJBdADYaSh8IoCYDTQad+LKlrLBHpgmGYJfhqPu9N3bWeUpnVXWeIuZE0VgAdmMw++54" +
        "m5Uq1sfDE5rl6ESNSP9SrcKLOY4OtO8mXRPNDUQV/EBcWXMn8lQIsI4yLmipeYs8CdteM1TpY2CZ6r2eRoioO/+uYscPWnvBwLjdcJh0ePgHshDAJERM" +
        "BsRA302iH6LQAABNRBIsRHkeFQABrAGCRwAADcluorHEZ/sCAAAAAARZWg=="

    @Test
    fun xzIsUnpackedAndChecked() {
        assertContentEquals(lines, XZInputStream(ByteArrayInputStream(decode(xz))).readAllBytes())
        val broken = decode(xz).also { it[100] = (it[100] + 1).toByte() }
        assertFailsWith<IOException> { XZInputStream(ByteArrayInputStream(broken)).readAllBytes() }
        assertFailsWith<IOException> { XZInputStream(ByteArrayInputStream(decode(xz).copyOf(120))).readAllBytes() }
        assertFailsWith<MemoryLimitException> { XZInputStream(ByteArrayInputStream(decode(xz)), 1024).read() }
    }

    private fun sevenZip(base64: String): Map<String, ByteArray?> {
        val file = File(NSTemporaryDirectory(), "t${kotlin.random.Random.nextInt()}.7z")
        file.writeBytes(decode(base64))
        try {
            return SevenZFile.builder().setFile(file).get().use { z ->
                buildMap {
                    while (true) {
                        val e = z.nextEntry ?: break
                        val out = ByteArrayOutputStream()
                        val b = ByteArray(1000)
                        while (e.hasStream()) { val n = z.read(b); if (n < 0) break; out.write(b, 0, n) }
                        put(e.name, out.toByteArray())
                    }
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun sevenZipWithItsHeaderPacked() {
        val files = sevenZip(
            "N3q8ryccAAREVIPtGAEAAAAAAAAWAAAAAAAAAOvMRongI4YAlV0ANhpKHwigJgNNBp34sqWssEemCYZgl+Go+703dtZ5SmdVdZ4i5kTRWAB2YzD77nib" +
                "lSrWx8MTmuXoRI1I/1Ktwos5jg607yZdE80NRBX8QFxZcyfyVAiwjjIuaKl5izwJ214zVOljYJnqvZ5GiKg7/65ixw9ae8HAuN1wmHR4+AeyEMAkREwGxEDf" +
                "TaIhNbMi1KIHqYAA4ACYAHNdAACBMweuD9UwS/RWbCkfSB2Y9G1xstTLz7h4A7ph8pI0TGtUpgXQdcWwT+jcTalNtq5Yr+NCqbhTDueYda4UdBrJ1UsT9O2o" +
                "U1kshhJ+IfYADeBU/NKnuXH9V2mrg/sxAUbrjEgUHqTHPmq5g5rtBGwAAAAAFwaAnQEJewAHCwEAASEhARgMgJkAAA==",
        )
        assertEquals(setOf("a/lines.txt", "a/h.txt", "e.txt"), files.keys)
        assertContentEquals(lines, files["a/lines.txt"])
        assertEquals("hello", files["a/h.txt"]!!.decodeToString())
        assertEquals(0, files["e.txt"]!!.size)
    }

    @Test
    fun aZipWrittenIsReadBothWays() {
        val random = ByteArray(50_000).also { kotlin.random.Random(1).nextBytes(it) }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("Pack/é.sm"))
            zip.write(lines)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("Pack/"))
            val stored = ZipEntry("r.bin")
            stored.method = ZipEntry.STORED
            stored.size = random.size.toLong()
            stored.crc = CRC32().apply { update(random) }.value
            zip.putNextEntry(stored)
            zip.write(random)
            assertFailsWith<ZipException> { zip.putNextEntry(ZipEntry("Pack/")) }
        }
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            assertEquals("Pack/é.sm", zip.nextEntry!!.name)
            assertContentEquals(lines, zip.readAllBytes())
            assertTrue(zip.nextEntry!!.isDirectory)
            assertEquals(50_000L, zip.nextEntry!!.size)
            assertContentEquals(random, zip.readAllBytes())
            assertNull(zip.nextEntry)
        }
        val file = File(NSTemporaryDirectory(), "t${kotlin.random.Random.nextInt()}.zip")
        file.writeBytes(out.toByteArray())
        ZipFile(file).use { zip ->
            assertEquals(3, zip.size())
            // Two at once: each keeps its own place in the file.
            val a = zip.getInputStream(zip.getEntry("r.bin")!!)
            val b = zip.getInputStream(zip.getEntry("Pack/é.sm")!!)
            val first = a.readNBytes(100)
            assertContentEquals(lines, b.readAllBytes())
            assertContentEquals(random, first + a.readAllBytes())
            assertNull(zip.getEntry("no"))
        }
        file.delete()
        val broken = out.toByteArray().also { it[60] = (it[60] + 1).toByte() }
        assertFailsWith<IOException> { ZipInputStream(ByteArrayInputStream(broken)).use { it.nextEntry; it.readAllBytes() } }
    }

    @Test
    fun gzip() {
        val two = decode("H4sIAAAAAAAC/8vPS1UAAElhrCMEAAAAH4sIAAAAAAAC/yspzwcAZorKEQMAAAA=")
        assertEquals("one two", GZIPInputStream(ByteArrayInputStream(two)).readAllBytes().decodeToString())
        assertEquals("one two", GZIPInputStream(ByteArrayInputStream(two), 3).readAllBytes().decodeToString())
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(lines) }
        assertContentEquals(lines, GZIPInputStream(ByteArrayInputStream(out.toByteArray())).readAllBytes())
        assertFailsWith<ZipException> { GZIPInputStream(ByteArrayInputStream(lines)) }
        assertFailsWith<java.io.EOFException> { GZIPInputStream(ByteArrayInputStream(out.toByteArray().copyOf(40))).readAllBytes() }
    }

    @Test
    fun deflateByHand() {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(lines)
        deflater.finish()
        val packed = ByteArrayOutputStream()
        val chunk = ByteArray(64)
        while (!deflater.finished()) packed.write(chunk, 0, deflater.deflate(chunk))
        deflater.end()
        assertTrue(packed.size() < 1000)
        val inflater = Inflater(true)
        inflater.setInput(packed.toByteArray())
        val out = ByteArrayOutputStream()
        while (!inflater.finished()) out.write(chunk, 0, inflater.inflate(chunk))
        inflater.end()
        assertContentEquals(lines, out.toByteArray())
        assertEquals("352441c2", CRC32().apply { update("abc".encodeToByteArray()) }.value.toString(16))
        assertEquals("dbd1097830302e9e46d0aef991d9357f23e6a67b306f5f350691de5adf8a6dbe", MessageDigest.getInstance("SHA-256").digest(lines).hex())
    }
}
