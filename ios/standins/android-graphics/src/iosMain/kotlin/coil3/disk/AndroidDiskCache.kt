package coil3.disk

import java.io.File
import okio.Path.Companion.toPath
import tf.tryptify.jvm.FilePaths

fun DiskCache.Builder.directory(directory: File): DiskCache.Builder = directory(FilePaths.real(directory.path).toPath())
