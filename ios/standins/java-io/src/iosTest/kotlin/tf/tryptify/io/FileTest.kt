package tf.tryptify.io

import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import platform.Foundation.NSTemporaryDirectory
import tf.tryptify.jvm.FilePaths
import tf.tryptify.jvm.appendText
import tf.tryptify.jvm.copyRecursively
import tf.tryptify.jvm.copyTo
import tf.tryptify.jvm.deleteRecursively
import tf.tryptify.jvm.extension
import tf.tryptify.jvm.nameWithoutExtension
import tf.tryptify.jvm.readBytes
import tf.tryptify.jvm.readLines
import tf.tryptify.jvm.readText
import tf.tryptify.jvm.relativeTo
import tf.tryptify.jvm.resolve
import tf.tryptify.jvm.useLines
import tf.tryptify.jvm.walkBottomUp
import tf.tryptify.jvm.walkTopDown
import tf.tryptify.jvm.writeBytes
import tf.tryptify.jvm.writeText

class FileTest {
    private val root = File(NSTemporaryDirectory(), "file-test-${Random.nextInt().toUInt()}")

    @BeforeTest fun make() { assertTrue(root.mkdirs()) }
    @AfterTest fun clear() { FilePaths.translate = { it }; root.deleteRecursively() }

    @Test
    fun names() {
        assertEquals("/a/b", File("/a//b/").path)
        assertEquals("/a/b", File("/a", "/b").path)
        assertEquals("/b", File("", "b").path)
        assertEquals("b", File(null as String?, "b").path)
        assertEquals("/a", File("/a/b").parent)
        assertNull(File("b").parent)
        assertEquals("flac", File("/x/song.v2.flac").extension)
        assertEquals("song.v2", File("/x/song.v2.flac").nameWithoutExtension)
        assertEquals("../c", File("/a/c").relativeTo(File("/a/b")).path)
        assertEquals("/a/x/y", File("/a").resolve("x/y").path)
        assertEquals("file:/no%20such", File("/no such").toURI().toString())
    }

    @Test
    fun writesReadsAndMoves() {
        val f = root.resolve("é 日.txt")
        assertFalse(f.exists())
        f.writeText("one\n")
        f.appendText("two\n")
        assertEquals("one\ntwo\n", f.readText())
        assertEquals(8L, f.length())
        assertEquals(listOf("one", "two"), f.readLines())
        assertEquals(2, f.useLines { it.count() })
        assertTrue(f.setLastModified(1_700_000_000_000))
        assertEquals(1_700_000_000_000, f.lastModified())
        val to = root.resolve("moved.txt")
        to.writeText("old")
        assertTrue(f.renameTo(to))
        assertFalse(f.exists())
        assertEquals("one\ntwo\n", to.readText())
        assertEquals("one\ntwo\n", to.copyTo(root.resolve("deep/er/copy.txt")).readText())
        assertFalse(root.delete())
        assertFalse(root.resolve("nothing").renameTo(to))
    }

    @Test
    fun whatIsNotThere() {
        val f = root.resolve("missing")
        assertFailsWith<FileNotFoundException> { f.readText() }
        assertFailsWith<FileNotFoundException> { root.readBytes() }
        assertNull(f.listFiles())
        assertEquals(0L, f.length())
        assertFalse(f.delete())
        assertFailsWith<java.io.IOException> { f.resolve("a").createNewFile() }
        assertTrue(f.createNewFile())
        assertFalse(f.createNewFile())
        assertNull(f.list())
        assertTrue(File.createTempFile("abc", ".x", root).name.endsWith(".x"))
    }

    @Test
    fun wholeFolders() {
        root.resolve("a/b").mkdirs()
        root.resolve("a/1").writeText("1")
        root.resolve("a/b/2").writeText("2")
        assertEquals(setOf("1", "b"), root.resolve("a").list()!!.toSet())
        assertEquals(listOf("b"), root.resolve("a").listFiles { f -> f.isDirectory }!!.map { it.name })
        assertEquals(root.resolve("a"), root.resolve("a").walkTopDown().first())
        assertEquals(root.resolve("a"), root.resolve("a").walkBottomUp().last())
        assertTrue(root.resolve("a").copyRecursively(root.resolve("c")))
        assertEquals("2", root.resolve("c/b/2").readText())
        assertTrue(root.resolve("a").deleteRecursively())
        assertFalse(root.resolve("a").exists())
    }

    @Test
    fun canonicalPathsStayInside() {
        val inside = File(root, "x/../y/./z").canonicalPath
        assertEquals(root.canonicalPath + "/y/z", inside)
        assertFalse(File(root, "../../etc").canonicalPath.startsWith(root.canonicalPath + "/"))
    }

    /** The app keeps "/storage/..." and the system is asked for the real folder, by every way in. */
    @Test
    fun namesThatStandForAnotherPlace() {
        val real = root.path
        FilePaths.translate = { if (it == "/storage/emulated/0" || it.startsWith("/storage/emulated/0/")) real + it.removePrefix("/storage/emulated/0") else it }
        val top = File("/storage/emulated/0")
        val song = File(top, "Music/a.flac")
        assertTrue(song.parentFile!!.mkdirs())
        song.writeBytes(ByteArray(10))
        assertTrue(File(real, "Music/a.flac").isFile)
        assertEquals("/storage/emulated/0/Music/a.flac", song.absolutePath)
        assertEquals("/storage/emulated/0/Music/a.flac", File(top, "x/../Music/a.flac").canonicalPath)
        assertEquals(listOf(song), song.parentFile!!.listFiles()!!.toList())
        assertEquals(listOf(song), top.walkTopDown().filter { it.isFile }.toList())
        val other = File(top, "Music/b.flac")
        assertTrue(song.renameTo(other))
        Files.move(other.toPath(), song.toPath(), StandardCopyOption.ATOMIC_MOVE)
        RandomAccessFile(song, "rw").use { it.setLength(3) }
        assertEquals(3L, File(real, "Music/a.flac").length())
        assertTrue(top.usableSpace > 0)
        assertTrue(song.setLastModified(1000))
        assertTrue(song.delete())
        assertFalse(File(real, "Music/a.flac").exists())
    }

    @Test
    fun randomAccessAndChannels() {
        val f = root.resolve("notes")
        RandomAccessFile(f, "rw").use {
            it.setLength(16)
            it.seek(4)
            it.writeInt(0x01020304)
            assertEquals(8L, it.filePointer)
            it.channel.write(ByteBuffer.wrap(byteArrayOf(9, 9)), 0L)
            assertEquals(8L, it.filePointer)
            it.seek(0)
            assertEquals(0x09090000, it.readInt())
            assertEquals(0x01020304, it.readInt())
            it.seek(15)
            assertFailsWith<java.io.EOFException> { it.readFully(ByteArray(2)) }
            assertEquals(-1, it.read())
        }
        assertFailsWith<FileNotFoundException> { RandomAccessFile(root.resolve("no"), "r") }
        FileOutputStream(f, true).use { it.write(7); it.flush(); it.fd.sync() }
        assertEquals(17L, f.length())
        f.inputStreamSkips()
        assertContentEquals(byteArrayOf(7), f.readBytes().copyOfRange(16, 17))
    }

    private fun File.inputStreamSkips() = java.io.FileInputStream(this).use {
        assertEquals(17, it.available())
        assertEquals(16L, it.skip(16))
        assertEquals(7, it.read())
        assertEquals(-1, it.read())
    }
}
