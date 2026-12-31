package tf.tryptify.media.player

import tf.tryptify.media.AudioOutput
import tf.tryptify.media.PcmSource
import tf.tryptify.media.decode.PcmSources
import tf.tryptify.media.output.AudioOutputs

/** What the player is built on. Tests put their own in. */
internal object Parts {
    var pcmSource: () -> PcmSource = { PcmSources.create() }
    var audioOutput: () -> AudioOutput = { AudioOutputs.create() }
    var keepAwake: (ms: Int) -> Unit = { AudioOutputs.keepAwake(it) }
}
