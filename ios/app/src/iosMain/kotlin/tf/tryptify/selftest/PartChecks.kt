package tf.tryptify.selftest

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.currentRoute
import platform.AVFAudio.outputNumberOfChannels
import platform.AVFAudio.sampleRate
import platform.Foundation.NSThread
import platform.UIKit.UIDevice
import tf.monochrome.android.R
import tf.monochrome.android.audio.eq.LoudnessNative
import tf.monochrome.android.data.db.entity.CachedLyricsEntity
import tf.monochrome.android.data.security.SecretBox
import tf.monochrome.android.locale.AppLanguage
import tf.tryptify.di.Graph
import tf.tryptify.res.Res

/** What everything else stands on. */
internal fun partChecks(): List<Check> = listOf(
    Check("start", 60) {
        parts.preferences().setOnboardingComplete(true)
        until(40, { "no screen of the app's own" }) { Screens.up }
        onMainThread {
            val session = AVAudioSession.sharedInstance()
            val outputs = session.currentRoute.outputs.joinToString { (it as AVAudioSessionPortDescription).portName }
            Report.line("note: iOS ${UIDevice.currentDevice.systemVersion}; sound at ${session.sampleRate} Hz, ${session.outputNumberOfChannels} channels, to ${outputs.ifEmpty { "nothing" }}")
        }
        null
    },
    Check("main", 10) {
        val on = onMainThread {
            delay(20)
            NSThread.isMainThread
        }
        check(on) { "Dispatchers.Main is another thread" }
        check(!NSThread.isMainThread) { "back on the main thread" }
        null
    },
    Check("graph", 90) {
        val all = Graph.current.singletons()
        val broken = ArrayList<String>()
        for ((name, make) in all) {
            SelfTest.at = name
            runCatching { onMainThread { checkNotNull(make()) } }.onFailure {
                broken += "$name: ${it.orCancel()}"
                Report.aside(it.stackTraceToString())
            }
        }
        SelfTest.at = ""
        check(broken.isEmpty()) { "${broken.size} of ${all.size} cannot be made: " + broken.joinToString("; ") }
        "${all.size} made"
    },
    Check("strings", 20) {
        val words = listOf("Discover", "发现", "見つける", "Découvrir", "Descubrir", "Keşfet", "Entdecken", "Scopri")
        val read = onMainThread {
            val before = Res.languageTag
            try {
                AppLanguage.OPTIONS.map { Res.languageTag = it.tag; Res.string(R.string.tab_discover) }
            } finally {
                Res.languageTag = before
            }
        }
        check(read == words) { "read $read" }
        null
    },
    Check("preferences", 20) {
        val preferences = parts.preferences()
        val before = preferences.eqPreamp.first()
        preferences.setEqPreamp(-3.25)
        val read = preferences.eqPreamp.first()
        preferences.setEqPreamp(before)
        check(read == -3.25) { "read $read back" }
        null
    },
    Check("database", 30) {
        val words = "words, 言葉 and 🎵"
        val lyrics = parts.lyrics()
        lyrics.put(CachedLyricsEntity(NOBODY, words, true, 1))
        val read = lyrics.get(NOBODY)
        lyrics.delete(NOBODY)
        check(read?.lyricsJson == words && read.isSynced && read.cachedAt == 1L) { "read $read back" }
        check(lyrics.get(NOBODY) == null) { "deleted, and still there" }
        "${parts.library().countTracks().first()} songs"
    },
    Check("secrets", 20) {
        val sealed = SecretBox.device.seal("a secret, 秘密")
        check(SecretBox.device.isSealed(sealed)) { "not sealed: the key could not be had" }
        val opened = SecretBox.device.open(sealed)
        check(opened == "a secret, 秘密") { "opened as $opened" }
        null
    },
    Check("dsp", 20) {
        // EBU Tech 3341: this tone in both channels reads its own level.
        val rate = 48_000
        val level = 10f.pow(-20f / 20f)
        val block = FloatArray(4_800 * 2)
        LoudnessNative.reset()
        for (part in 0 until 40) {
            for (i in 0 until 4_800) {
                val v = level * sin(2 * PI * 1_000 * (part * 4_800 + i) / rate).toFloat()
                block[2 * i] = v
                block[2 * i + 1] = v
            }
            LoudnessNative.nativePush(block, 4_800, 2, rate)
        }
        val read = LoudnessNative.read()
        LoudnessNative.reset()
        val loudness = read?.integrated
        val peak = read?.truePeak
        check(loudness != null && peak != null && abs(loudness + 20f) < 0.3f && abs(peak + 20f) < 0.3f) { "a tone at -20 dB reads $read" }
        "$loudness LUFS"
    },
    Check("http", 40) {
        val server = SelfTest.server ?: return@Check "no server was given"
        val text = parts.http().get("$server/hello").bodyAsText()
        check(text == "hello from the self-test") { "it said \"${text.take(80)}\"" }
        null
    },
    Check("https", 40) {
        val answer = parts.http().get("https://example.com/")
        check(answer.status.value == 200 && "Example Domain" in answer.bodyAsText()) { "it answered ${answer.status}" }
        null
    },
)

private const val NOBODY = -424_242L
