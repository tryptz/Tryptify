package tf.tryptify.jvm

import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer

/** Java's getOutput(), read as Kotlin does on the phone. An extension, so that a class with an `output` of its own keeps it. */
val AudioProcessor.output: ByteBuffer get() = getOutput()
