package tf.monochrome.android.audio.tempo

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** Worker-only mutations. Immutable snapshots by source-prefixed catalogue
 * ID. Cache only measurements. No raw audio, song names or listening times. */
internal object SoundIndex {
    private const val CAPACITY = 1500
    private var loaded = false
    @Volatile var snapshot: Map<String, TrackSound> = emptyMap()
        private set

    @Synchronized fun restore(directory: File) {
        if (loaded) return
        loaded = true
        runCatching {
            DataInputStream(File(directory, "ask-sound-v1").inputStream().buffered()).use { input ->
                snapshot = buildMap {
                    repeat(input.readInt().also { require(it in 0..CAPACITY) }) {
                        val id = input.readUTF()
                        val bpm = input.readFloat().takeIf { it in 60f..250f }
                        val kick = input.readFloat()
                        val energy = input.readFloat()
                        val vector = FloatArray(TrackSound.DIM) { input.readFloat() }
                        require(kick in 0f..1f && energy in 0f..1f && vector.all { it in 0f..1f })
                        put(id, TrackSound(bpm, kick, energy, vector))
                    }
                }
            }
        }
    }

    @Synchronized fun record(directory: File, id: String, sound: TrackSound) {
        val data = LinkedHashMap(snapshot)
        data[id] = sound
        if (data.size > CAPACITY) data.remove(data.keys.first())
        snapshot = data
        runCatching {
            val tmp = File(directory, "ask-sound-v1.tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(data.size)
                for ((key, s) in data) {
                    out.writeUTF(key)
                    out.writeFloat(s.bpm ?: 0f)
                    out.writeFloat(s.kick)
                    out.writeFloat(s.energy)
                    for (v in s.vector) out.writeFloat(v)
                }
            }
            tmp.renameTo(File(directory, "ask-sound-v1"))
        }
    }
}
