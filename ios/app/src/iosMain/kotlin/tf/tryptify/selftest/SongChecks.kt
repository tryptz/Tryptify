package tf.tryptify.selftest

import android.content.ComponentName
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tf.monochrome.android.data.local.repository.LocalMediaRepository
import tf.monochrome.android.data.local.tags.NativeTags
import tf.monochrome.android.domain.model.EqBand
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.player.PlaybackService
import tf.tryptify.android.AppContext
import tf.tryptify.android.StoragePaths
import tf.tryptify.jvm.*

/** A test song: one steady tone, by which the ear knows it. */
internal class Song(val file: String, val hertz: Int) {
    val name = file.substringBeforeLast('.')
    val path = "${StoragePaths.PRIMARY}/Music/Self-test/$file"
}

/** The two made here, long enough to seek in. */
private val WAV = Song("wav.wav", 440)
private val WAV24 = Song("wav24.wav", 550)

/** ios/shell/selftest/make-songs.sh, put in the app by build-ipa.sh --simulator. */
private val FLAC = Song("flac.flac", 500)
private val MP3 = Song("mp3.mp3", 600)
private val AAC = Song("aac.m4a", 700)
private val BROUGHT = listOf(FLAC, MP3, AAC, Song("alac.m4a", 800), Song("vorbis.ogg", 900), Song("opus.opus", 1000))
private val SONGS = listOf(WAV, WAV24) + BROUGHT

internal fun songChecks(): List<Check> = listOf(
    Check("songs", 30) {
        File(WAV.path).parentFile!!.mkdirs()
        File(WAV.path).writeBytes(wav(WAV.hertz, 44_100, 16))
        File(WAV24.path).writeBytes(wav(WAV24.hertz, 96_000, 24))
        for (song in BROUGHT) {
            SelfTest.at = song.file
            AppContext.current.assets.open("selftest/${song.file}").use { from ->
                File(song.path).outputStream().use { from.copyTo(it) }
            }
            check(File(song.path).length() > 1000) { "${song.file} is not there" }
        }
        null
    },
    Check("tags", 30) {
        for (song in BROUGHT) {
            SelfTest.at = song.file
            val read = checkNotNull(NativeTags.read(song.path, true, null, listOf("en"), null)) { "not read" }
            val title = read.first("TITLE")
            check(title == "Self-test ${song.name}" && read.first("ARTIST") == "Tryptify") { "reads ${read.fields}" }
            check(read.lengthMs in 3_900..4_200 && read.channels == 2) { "${read.lengthMs} ms, ${read.channels} channels" }
            if (song === FLAC) check((read.picture?.size ?: 0) > 1000) { "its cover is ${read.picture?.size} bytes" }
        }
        null
    },
    Check("scan", 90) {
        parts.preferences().addUserFolderRoot(StoragePaths.PRIMARY)
        parts.scans().runFullScan()
        val missing = SONGS.filter { parts.library().findByPath(it.path) == null }
        check(missing.isEmpty()) { "not found: ${missing.joinToString { it.file }}; the scan ended as ${parts.scans().scanProgress.value}" }
        for (song in BROUGHT) {
            val row = parts.library().findByPath(song.path)!!
            check(row.title == "Self-test ${song.name}" && row.album == "Self-test") { "${song.file} is ${row.title}, on ${row.album}" }
        }
        check(parts.library().getAlbumsOnce().any { it.title == "Self-test" }) { "no album was made of them" }
        "${parts.library().getTrackCount()} songs"
    },
) + SONGS.map { song ->
    Check("play-${song.name}", 40) {
        start(song)
        measure(song.hertz).toString()
    }
} + listOf(
    Check("seek", 40) {
        start(WAV)
        onMainThread { Screens.player.seekTo(15_000) }
        until(5, { "after seeking to 15 s: ${told()}" }) { deck().currentPosition in 15_000..17_500 }
        measure(WAV.hertz)
        null
    },
    Check("pause", 40) {
        start(WAV)
        onMainThread { Screens.player.togglePlayPause() }
        until(5, ::told) { !deck().isPlaying }
        delay(400)
        val at = onMainThread { deck().currentPosition }
        delay(700)
        val later = onMainThread { deck().currentPosition }
        check(abs(later - at) <= 50) { "paused, and went on from $at to $later ms" }
        onMainThread { Screens.player.togglePlayPause() }
        until(5, ::told) { deck().isPlaying && deck().currentPosition > later }
        measure(WAV.hertz)
        null
    },
    Check("next", 40) {
        start(WAV, then = FLAC)
        onMainThread { Screens.player.skipToNext() }
        until(15, ::told) { playing(track(FLAC)) }
        measure(FLAC.hertz)
        null
    },
    Check("next-by-itself", 50) {
        start(MP3, then = AAC)
        until(20, ::told) { playing(track(AAC)) }
        measure(AAC.hertz)
        null
    },
    Check("eq", 50) {
        val preferences = parts.preferences()
        start(WAV)
        val flat = measure(WAV.hertz).peak
        preferences.setParamEqBands(Json.encodeToString(listOf(EqBand(id = 0, freq = WAV.hertz.toFloat(), gain = -12f, q = 1f))))
        preferences.setParamEqEnabled(true)
        try {
            delay(2_500)
            val cut = measure(WAV.hertz).peak
            // Twelve decibels less is a quarter.
            check(cut / flat in 0.2f..0.32f) { "a cut of 12 dB took the peak from $flat to $cut" }
        } finally {
            preferences.setParamEqEnabled(false)
            preferences.setParamEqBands(null)
        }
        null
    },
    Check("play-http", 50) {
        val server = SelfTest.server ?: return@Check "no server was given"
        onMainThread {
            deck().setMediaItem(MediaItem.fromUri("$server/${FLAC.file}"))
            deck().prepare()
            deck().play()
        }
        until(20, ::told) { deck().isPlaying && deck().currentPosition in 200..3_000 }
        measure(FLAC.hertz)
        null
    },
)

/** The test's own hand on the player, as a headset or the lock screen has one. */
private var controller: MediaController? = null

internal suspend fun deck(): MediaController = onMainThread {
    controller ?: run {
        val context = AppContext.current
        val asked = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        while (!asked.isDone()) delay(20)
        asked.get().also { controller = it }
    }
}

internal suspend fun told(): String {
    val deck = deck()
    val heard = Ear.heard()
    return "\"${deck.mediaMetadata.title}\", state ${deck.playbackState}, play ${deck.playWhenReady}, held back ${deck.playbackSuppressionReason}, " +
        "at ${deck.currentPosition} of ${deck.duration} ms, error ${deck.playerError}; the output was given $heard"
}

private suspend fun track(song: Song): UnifiedTrack {
    val row = checkNotNull(parts.library().findByPath(song.path)) { "${song.file} is not in the library" }
    return with(LocalMediaRepository) { row.toUnifiedTrack() }
}

private suspend fun playing(track: UnifiedTrack): Boolean =
    deck().isPlaying && deck().mediaMetadata.title?.toString() == track.title && deck().currentPosition in 200..3_000

/** Plays [song] as a tap on it in the library does. */
private suspend fun start(song: Song, then: Song? = null) {
    val list = listOfNotNull(song, then).map { track(it) }
    deck()
    Ear.reset()
    onMainThread { Screens.player.playUnifiedTrack(list[0], list) }
    until(20, ::told) { playing(list[0]) }
}

/** For the screens that show a song. */
internal suspend fun playSomething() {
    if (parts.library().findByPath(WAV.path) != null) start(WAV)
}

/** A second of what plays now: that it moves at its own speed, and that it is the tone it should be. */
internal suspend fun measure(hertz: Int): Ear.Heard {
    Ear.reset()
    val began = TimeSource.Monotonic.markNow()
    val from = onMainThread { deck().currentPosition }
    delay(1_200)
    val moved = onMainThread { deck().currentPosition } - from
    val took = began.elapsedNow().inWholeMilliseconds
    val heard = Ear.heard()
    check(heard.frames > 0) { "no sound was given to the output: ${told()}" }
    check(heard.peak > 0.03f) { "silence was given to the output: $heard" }
    check(abs(heard.hertz - hertz) < hertz * 0.02f) { "a tone of $hertz Hz came out as $heard" }
    check(moved in took / 2..took * 3 / 2) { "the position moved $moved ms in $took: ${told()}" }
    return heard
}

/** Half a minute of a tone, in stereo. */
private fun wav(hertz: Int, rate: Int, bits: Int): ByteArray {
    val frames = rate * 30
    val each = bits / 8
    val data = frames * 2 * each
    val out = ByteArray(44 + data)
    var at = 0
    fun word(text: String) = text.forEach { out[at++] = it.code.toByte() }
    fun number(value: Int, bytes: Int) = repeat(bytes) { out[at++] = (value shr (8 * it)).toByte() }
    word("RIFF"); number(36 + data, 4); word("WAVEfmt "); number(16, 4)
    number(1, 2); number(2, 2); number(rate, 4); number(rate * 2 * each, 4); number(2 * each, 2); number(bits, 2)
    word("data"); number(data, 4)
    val loud = 0.25 * ((1 shl (bits - 1)) - 1)
    for (i in 0 until frames) {
        val v = (loud * sin(2 * PI * hertz * (i % rate) / rate)).toInt()
        number(v, each)
        number(v, each)
    }
    return out
}
