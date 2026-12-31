package org.junit.rules

import java.io.File
import java.io.IOException
import tf.tryptify.jvm.deleteRecursively

/**
 * JUnit's folder for one test. There are no rules here to make it and take it
 * away: it is made when first asked for, and deleted when the next one is.
 */
class TemporaryFolder {
    val root: File by lazy {
        last?.deleteRecursively()
        File.createTempFile("junit", "").also { it.delete(); it.mkdir(); last = it }
    }

    fun newFile(): File = File.createTempFile("junit", null, root)
    fun newFile(fileName: String): File = File(root, fileName).also {
        if (!it.createNewFile()) throw IOException("a file with the name '$fileName' already exists in the test folder")
    }
    fun newFolder(): File = File.createTempFile("junit", "", root).also { it.delete(); it.mkdir() }
    fun newFolder(vararg paths: String): File = paths.fold(root) { at, name -> File(at, name) }.also {
        if (!it.mkdirs()) throw IOException("a folder with the path '${paths.joinToString("/")}' already exists")
    }

    private companion object {
        var last: File? = null
    }
}
