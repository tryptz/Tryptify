package tf.tryptify.selftest

import kotlin.math.abs
import kotlinx.coroutines.delay
import tf.monochrome.android.data.api.ApiServer
import tf.monochrome.android.data.api.ApiService
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.tryptify.jvm.*

/**
 * Songs streamed from a TrypT HiFi server: the one of ios/shell/selftest/server.py,
 * where every number is a song on TIDAL and on Qobuz, another tone on each. So
 * the ear knows not only that the wrong song plays but which one it is.
 */
internal fun streamChecks(): List<Check> = listOf(
    Check("stream-search", 60) {
        val server = SelfTest.server ?: return@Check "no server was given"
        parts.preferences().setApiServers(listOf(ApiServer(server, setOf(ApiService.TIDAL, ApiService.QOBUZ), checkedAt = 1)))
        tidal = parts.music().searchTracks("tones").getOrThrow()
        qobuz = parts.music().searchQobuz("tones").getOrThrow().tracks
        check(tidal.map { it.id } == (5001L..5006L).toList()) { "TIDAL's songs are ${tidal.map { it.id }}" }
        check(qobuz.map { it.id } == (6001L..6004L).toList()) { "Qobuz's songs are ${qobuz.map { it.id }}" }
        null
    },
    streamed("stream-tidal", 120) { for (at in listOf(0, 2, 1)) tap(tidal, at) },
    streamed("stream-tidal-dash", 90) { for (at in listOf(4, 5)) tap(tidal, at) },
    streamed("stream-qobuz", 120) { for (at in listOf(0, 2, 1)) tap(qobuz, at) },
    streamed("stream-skip", 150) {
        tap(tidal, 0)
        for (at in 1..3) {
            onMainThread { Screens.player.skipToNext() }
            hears(tidal[at])
        }
        tap(qobuz, 0)
        for (at in 1..3) {
            onMainThread { Screens.player.skipToNext() }
            hears(qobuz[at])
        }
    },
    // The first is still being fetched when the next is tapped.
    streamed("stream-quick-taps", 120) {
        for (list in listOf(tidal, qobuz)) {
            for (at in listOf(0, 3, 1)) {
                onMainThread { Screens.player.playTrack(list[at], list) }
                delay(250)
            }
            hears(list[1])
        }
    },
    streamed("stream-from-one-to-the-other", 120) {
        tap(tidal, 3)
        tap(qobuz, 3)
        tap(tidal, 1)
        tap(qobuz, 1)
    },
    // Both services in one list, as a playlist has them; and by itself, at a song's end.
    streamed("stream-mixed-list", 180) {
        val mixed = listOf(tidal[2], qobuz[2], tidal[4], qobuz[0])
        tap(mixed, 0)
        for (at in 1..2) {
            onMainThread { deck().seekTo(deck().duration - 4_000) }
            hears(mixed[at])
        }
    },
    // Each station hangs up after 8 seconds of sound, one that says it is radio and one that does not.
    Check("radio", 120) {
        val server = SelfTest.server ?: return@Check "no server was given"
        val stations = listOf("icy", "plain").map { radio(it, "$server/radio/$it") }
        onMainThread { Screens.player.playRadioStations(stations, 0) }
        staysOn(stations[0])
        onMainThread { Screens.player.skipToNext() }
        staysOn(stations[1])
        null
    },
    Check("stream-end", 20) {
        parts.preferences().setApiServers(emptyList())
        null
    },
)

private var tidal: List<Track> = emptyList()
private var qobuz: List<Track> = emptyList()

private fun streamed(name: String, seconds: Int, step: suspend () -> Unit) = Check(name, seconds) {
    if (SelfTest.server == null) return@Check "no server was given"
    check(tidal.isNotEmpty() && qobuz.isNotEmpty()) { "there is nothing to play: the search failed" }
    step()
    null
}

/** Hertz, by server.py's own rule. */
private fun tone(service: String, number: Long): Int = (if (service == "tidal") 300 else 1000) + 50 * (number % 100).toInt()

private suspend fun tap(list: List<Track>, at: Int) {
    onMainThread { Screens.player.playTrack(list[at], list) }
    hears(list[at])
}

private fun radio(name: String, url: String) = UnifiedTrack(
    id = "radio_self-test-$name", title = "Station $name", durationSeconds = 0, artistName = "Self-test",
    source = PlaybackSource.RadioStream(stationUuid = "self-test-$name", url = url), sourceType = SourceType.LIVE_RADIO,
)

/** More sound than one connection gives, all of it the station's own tone. */
private suspend fun staysOn(station: UnifiedTrack) {
    SelfTest.at = station.title
    until(20, ::told) { deck().isPlaying && deck().mediaMetadata.title?.toString() == station.title }
    delay(700)
    Ear.reset()
    until(35, ::told) { Ear.heard().let { it.rate > 0 && it.frames / it.rate >= 14 } }
    val heard = Ear.heard()
    check(deck().mediaMetadata.title?.toString() == station.title) { "moved on: ${told()}" }
    check(abs(heard.hertz - 600) < 12) { "\"${station.title}\" sounds as $heard" }
}

/** Waits until the player shows [song] and it moves, then listens to which song it really is. */
private suspend fun hears(song: Track) {
    SelfTest.at = song.title
    until(30, ::told) {
        deck().isPlaying && deck().mediaMetadata.title?.toString() == song.title && deck().currentPosition in 300..15_000
    }
    // What the last song left in the output is past by now.
    delay(700)
    Ear.reset()
    delay(1_000)
    val heard = Ear.heard()
    val all = (5001L..5006L).map { "tidal" to it } + (6001L..6004L).map { "qobuz" to it } +
        (5001L..5006L).map { "qobuz" to it } + (6001L..6004L).map { "tidal" to it }
    val names = all.filter { (service, number) -> abs(heard.hertz - tone(service, number)) < 12 }.map { "${it.first} ${it.second}" }
    val service = if (song.id < 6000) "tidal" else "qobuz"
    check("$service ${song.id}" in names) { "\"${song.title}\" is shown, and what is heard is ${names.ifEmpty { listOf("no song of the server's") }} ($heard)" }
}
