package tf.tryptify.media.decode

import androidx.media3.common.C
import androidx.media3.common.ParserException
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import platform.Foundation.NSURL

/** Some bytes at an address: all of it, or a range. */
internal data class Piece(val address: String, val from: Long = 0, val length: Long = -1)

/** How an HLS segment is locked: AES-128 in CBC, with the key at an address. */
internal data class Lock(val keyAddress: String, val iv: ByteArray?) {
    override fun equals(other: Any?): Boolean = other is Lock && keyAddress == other.keyAddress && iv.contentEquals(other.iv)
    override fun hashCode(): Int = keyAddress.hashCode() * 31 + iv.contentHashCode()
}

internal class Segment(
    val piece: Piece,
    val startUs: Long,
    val durationUs: Long,
    val init: Piece?,
    val lock: Lock?,
    /** HLS's media sequence number; a DASH one's place in the list. */
    val number: Long,
    /** The segments' own times, plus this, are the song's. Null: only [startUs] is known. */
    val offsetUs: Long?,
)

internal class SegmentPlan(
    val segments: List<Segment>,
    /** C.TIME_UNSET for a broadcast. */
    val durationUs: Long,
    val live: Boolean,
    /** How long a list of a broadcast stays good. */
    val refreshUs: Long,
    val bitrate: Int,
    /** Where it was read, after redirects and the choice of a variant. */
    val address: String,
)

/** A kind of manifest: read once, and again and again for a broadcast. */
internal fun interface ManifestKind {
    /** [fetch] gives an address's bytes and the address that answered. */
    fun read(address: String, fetch: (String) -> Pair<ByteArray, String>): SegmentPlan
}

internal fun resolve(base: String, address: String): String {
    if (address.isEmpty()) return base
    if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(address)) return address
    return NSURL.URLWithString(address, relativeToURL = NSURL.URLWithString(base))?.absoluteString ?: address
}

/** MPEG-DASH: on demand, the best sound in it. TIDAL's come as data: addresses. */
internal object DashManifest : ManifestKind {
    override fun read(address: String, fetch: (String) -> Pair<ByteArray, String>): SegmentPlan {
        val (bytes, at) = fetch(address)
        return parse(bytes, at)
    }

    private fun malformed(what: String, cause: Throwable? = null) = ParserException.createForMalformedManifest(what, cause)

    fun parse(bytes: ByteArray, address: String): SegmentPlan {
        val mpd = try {
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
        } catch (e: Exception) {
            throw malformed("A DASH manifest that is no XML", e)
        }
        if (mpd == null || mpd.tagName.substringAfter(':') != "MPD") throw malformed("Not a DASH manifest")
        if (mpd.getAttribute("type") == "dynamic") {
            throw ParserException.createForManifestWithUnsupportedFeature("A DASH broadcast", null)
        }
        val whole = duration(mpd.getAttribute("mediaPresentationDuration"))
        val base = baseOf(mpd, address)
        val periods = mpd.kids("Period")
        val segments = ArrayList<Segment>()
        var start = 0L
        var bitrate = 0
        for ((i, period) in periods.withIndex()) {
            duration(period.getAttribute("start"))?.let { start = it }
            val next = periods.getOrNull(i + 1)?.let { duration(it.getAttribute("start")) }
            val length = duration(period.getAttribute("duration")) ?: next?.minus(start) ?: whole?.minus(start)
            val periodBase = baseOf(period, base)
            val (set, representation) = best(period) ?: throw malformed("A DASH manifest with no sound in it")
            if (i == 0) bitrate = representation.getAttribute("bandwidth").toIntOrNull() ?: 0
            val from = baseOf(representation, baseOf(set, periodBase))
            // Each level may say a part of how the segments are found; the nearest wins.
            val levels = listOf(representation, set, period)
            val templates = levels.mapNotNull { it.kids("SegmentTemplate").firstOrNull() }
            val lists = levels.mapNotNull { it.kids("SegmentList").firstOrNull() }
            when {
                templates.isNotEmpty() -> template(templates, representation, from, start, length, segments)
                lists.isNotEmpty() -> list(lists, from, start, length, segments)
                periods.size == 1 -> throw Elsewhere(null, from)  // one whole file, with its own index
                else -> segments += Segment(Piece(from), start, length ?: 0, null, null, segments.size.toLong(), start)
            }
            start += length ?: 0
        }
        if (segments.isEmpty()) throw malformed("A DASH manifest with nothing in it")
        val end = segments.last().let { it.startUs + it.durationUs }
        return SegmentPlan(segments, whole ?: end, false, 0, bitrate, address)
    }

    /** The adaptation set and representation of sound with the most bits. */
    private fun best(period: Element): Pair<Element, Element>? =
        period.kids("AdaptationSet").flatMap { set -> set.kids("Representation").map { set to it } }
            .filter { (set, representation) ->
                val type = representation.getAttribute("mimeType").ifEmpty { set.getAttribute("mimeType") }
                val content = set.getAttribute("contentType")
                val codecs = representation.getAttribute("codecs").ifEmpty { set.getAttribute("codecs") }
                type.startsWith("audio/") || content == "audio" ||
                    (type.isEmpty() && content.isEmpty()) || (type == "application/mp4" && codecs.startsWith("mp4a"))
            }
            .maxByOrNull { (_, representation) -> representation.getAttribute("bandwidth").toLongOrNull() ?: 0 }

    private fun template(
        levels: List<Element>,
        representation: Element,
        base: String,
        periodStart: Long,
        periodLength: Long?,
        out: MutableList<Segment>,
    ) {
        fun said(name: String) = levels.firstNotNullOfOrNull { it.getAttribute(name).ifEmpty { null } }
        val timescale = said("timescale")?.toLongOrNull()?.takeIf { it > 0 } ?: 1
        val first = said("startNumber")?.toLongOrNull() ?: 1
        val shift = said("presentationTimeOffset")?.toLongOrNull() ?: 0
        val media = said("media") ?: throw malformed("A DASH template without a pattern")
        fun fill(pattern: String, number: Long, time: Long) = fill(
            pattern, representation.getAttribute("id"), representation.getAttribute("bandwidth"), number, time,
        )
        val init = said("initialization")?.let { Piece(resolve(base, fill(it, first, 0))) }
        val offset = periodStart - us(shift, timescale)
        fun add(number: Long, time: Long, length: Long) {
            out += Segment(Piece(resolve(base, fill(media, number, time))), periodStart + us(time - shift, timescale), us(length, timescale), init, null, out.size.toLong(), offset)
        }

        val timeline = levels.firstNotNullOfOrNull { it.kids("SegmentTimeline").firstOrNull() }
        if (timeline != null) {
            val runs = timeline.kids("S")
            var time = 0L
            var number = first
            for ((i, run) in runs.withIndex()) {
                run.getAttribute("t").toLongOrNull()?.let { time = it }
                val length = run.getAttribute("d").toLongOrNull()?.takeIf { it > 0 } ?: throw malformed("A DASH timeline with no length")
                val repeats = run.getAttribute("r").toLongOrNull() ?: 0
                val count = if (repeats >= 0) repeats + 1 else {
                    // As many as fit before the next run, or the end.
                    val end = runs.getOrNull(i + 1)?.getAttribute("t")?.toLongOrNull()
                        ?: periodLength?.let { units(it, timescale) + shift } ?: throw malformed("A DASH timeline with no end")
                    (end - time + length - 1) / length
                }
                if (out.size + count > MOST) throw malformed("A DASH manifest of too many segments")
                for (k in 0 until count) {
                    add(number++, time, length)
                    time += length
                }
            }
            return
        }
        val each = said("duration")?.toLongOrNull()?.takeIf { it > 0 } ?: throw malformed("A DASH template with no length")
        val length = periodLength ?: throw malformed("A DASH manifest with no length")
        val count = (units(length, timescale) + each - 1) / each
        if (count > MOST) throw malformed("A DASH manifest of too many segments")
        for (k in 0 until count) add(first + k, shift + k * each, each)
    }

    private fun list(levels: List<Element>, base: String, periodStart: Long, periodLength: Long?, out: MutableList<Segment>) {
        fun said(name: String) = levels.firstNotNullOfOrNull { it.getAttribute(name).ifEmpty { null } }
        val timescale = said("timescale")?.toLongOrNull()?.takeIf { it > 0 } ?: 1
        val shift = said("presentationTimeOffset")?.toLongOrNull() ?: 0
        val init = levels.firstNotNullOfOrNull { it.kids("Initialization").firstOrNull() }
            ?.let { ranged(resolve(base, it.getAttribute("sourceURL")), it.getAttribute("range")) }
        val urls = levels.firstNotNullOfOrNull { level -> level.kids("SegmentURL").takeIf { it.isNotEmpty() } }.orEmpty()
        val runs = levels.firstNotNullOfOrNull { it.kids("SegmentTimeline").firstOrNull() }?.kids("S")
            ?.flatMap { run -> List(((run.getAttribute("r").toIntOrNull() ?: 0) + 1).coerceIn(1, MOST)) { run.getAttribute("d").toLongOrNull() ?: 0 } }
        val each = said("duration")?.toLongOrNull()
        var time = 0L
        for ((i, url) in urls.withIndex()) {
            val length = runs?.getOrNull(i) ?: each ?: periodLength?.let { units(it, timescale) / urls.size } ?: 0
            out += Segment(
                ranged(resolve(base, url.getAttribute("media")), url.getAttribute("mediaRange")),
                periodStart + us(time, timescale), us(length, timescale), init, null, out.size.toLong(), periodStart - us(shift, timescale),
            )
            time += length
        }
    }

    private fun ranged(address: String, range: String): Piece {
        val from = range.substringBefore('-').toLongOrNull() ?: return Piece(address)
        val to = range.substringAfter('-', "").toLongOrNull() ?: return Piece(address, from)
        return Piece(address, from, to - from + 1)
    }

    /** $Number%05d$ and the others; $$ is a dollar. */
    internal fun fill(pattern: String, id: String, bandwidth: String, number: Long, time: Long): String =
        Regex("\\$(RepresentationID|Bandwidth|Number|Time)?(?:%0(\\d+)d)?\\$").replace(pattern) { m ->
            val value = when (m.groupValues[1]) {
                "" -> return@replace "$"
                "RepresentationID" -> return@replace id
                "Bandwidth" -> bandwidth
                "Number" -> number.toString()
                else -> time.toString()
            }
            value.padStart(m.groupValues[2].toIntOrNull() ?: 1, '0')
        }

    /** PT1H2M3.5S in microseconds; null when it is not said. */
    internal fun duration(text: String): Long? {
        val m = Regex("P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?)?").matchEntire(text.trim()) ?: return null
        val (days, hours, minutes, seconds) = m.destructured
        if (days.isEmpty() && hours.isEmpty() && minutes.isEmpty() && seconds.isEmpty()) return null
        val whole = ((days.toLongOrNull() ?: 0) * 24 + (hours.toLongOrNull() ?: 0)) * 60 + (minutes.toLongOrNull() ?: 0)
        return whole * 60_000_000 + kotlin.math.round((seconds.toDoubleOrNull() ?: 0.0) * 1e6).toLong()
    }

    private fun baseOf(element: Element, base: String): String =
        element.kids("BaseURL").firstOrNull()?.textContent?.trim()?.let { resolve(base, it) } ?: base

    private fun Element.kids(name: String): List<Element> {
        val nodes = childNodes
        return (0 until nodes.length).mapNotNull { (nodes.item(it) as? Element)?.takeIf { e -> e.tagName.substringAfter(':') == name } }
    }

    private fun us(units: Long, timescale: Long): Long = units / timescale * 1_000_000 + units % timescale * 1_000_000 / timescale
    private fun units(us: Long, timescale: Long): Long = us / 1_000_000 * timescale + us % 1_000_000 * timescale / 1_000_000

    private const val MOST = 200_000
}

/** HTTP Live Streaming: the best sound of a master playlist, and the list of its segments. */
internal object HlsPlaylists : ManifestKind {
    override fun read(address: String, fetch: (String) -> Pair<ByteArray, String>): SegmentPlan {
        val (bytes, at) = fetch(address)
        val text = bytes.decodeToString()
        if (!text.trimStart('\uFEFF').startsWith("#EXTM3U")) throw ParserException.createForMalformedManifest("Not an HLS playlist", null)
        val variant = choose(text, at) ?: return parse(text, at)
        val (inner, innerAt) = fetch(variant)
        return parse(inner.decodeToString(), innerAt)
    }

    /** The media playlist of a master, or null when [text] is one already. */
    internal fun choose(text: String, address: String): String? {
        val lines = text.lines().map { it.trim() }
        val groups = HashMap<String, String>()
        for (line in lines) if (line.startsWith("#EXT-X-MEDIA:")) {
            val a = attributes(line)
            val uri = a["URI"] ?: continue
            val group = a["GROUP-ID"] ?: continue
            if (a["TYPE"] == "AUDIO" && (group !in groups || a["DEFAULT"] == "YES")) groups[group] = uri
        }
        var best: String? = null
        var bestRank = -1L
        for ((i, line) in lines.withIndex()) {
            if (!line.startsWith("#EXT-X-STREAM-INF:")) continue
            val a = attributes(line)
            val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val sound = a["AUDIO"]?.let { groups[it] }
            val codecs = a["CODECS"].orEmpty()
            val picture = Regex("avc|hvc|hev|vp0|av01|dvh").containsMatchIn(codecs) || "RESOLUTION" in a
            // Sound alone before sound with a picture; then the most bits.
            val rank = (a["BANDWIDTH"]?.toLongOrNull() ?: 0) + if (sound != null || !picture) 1L shl 40 else 0
            if (rank > bestRank) {
                bestRank = rank
                best = sound ?: uri
            }
        }
        return (best ?: groups.values.firstOrNull())?.let { resolve(address, it) }
    }

    internal fun parse(text: String, address: String): SegmentPlan {
        val segments = ArrayList<Segment>()
        var number = 0L
        var target = 10.0
        var ended = false
        var onDemand = false
        var seconds = 0.0
        var time = 0L
        var range: Pair<Long, Long?>? = null
        var rangeEnd = 0L
        var init: Piece? = null
        var lock: Lock? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:") -> seconds = line.substring(8).substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                line.startsWith("#EXT-X-TARGETDURATION:") -> target = line.substringAfter(':').trim().toDoubleOrNull() ?: target
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> number = line.substringAfter(':').trim().toLongOrNull() ?: 0
                line.startsWith("#EXT-X-PLAYLIST-TYPE:") -> onDemand = line.substringAfter(':').trim() == "VOD"
                line == "#EXT-X-ENDLIST" -> ended = true
                line.startsWith("#EXT-X-BYTERANGE:") -> {
                    val value = line.substringAfter(':').trim()
                    value.substringBefore('@').toLongOrNull()?.let { range = it to value.substringAfter('@', "").toLongOrNull() }
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    val a = attributes(line)
                    val bytes = a["BYTERANGE"]
                    init = a["URI"]?.let { uri ->
                        val at = resolve(address, uri)
                        if (bytes == null) Piece(at) else Piece(at, bytes.substringAfter('@', "0").toLongOrNull() ?: 0, bytes.substringBefore('@').toLongOrNull() ?: -1)
                    }
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val a = attributes(line)
                    lock = when (a["METHOD"]) {
                        null, "NONE" -> null
                        "AES-128" -> Lock(resolve(address, a["URI"] ?: throw ParserException.createForMalformedManifest("A key with no address", null)), a["IV"]?.let(::hex))
                        else -> throw ParserException.createForManifestWithUnsupportedFeature("A stream locked with ${a["METHOD"]}", null)
                    }
                }
                line.isEmpty() || line.startsWith("#") -> {}
                else -> {
                    val at = resolve(address, line)
                    val piece = range?.let { (length, from) ->
                        val start = from ?: rangeEnd
                        rangeEnd = start + length
                        Piece(at, start, length)
                    } ?: Piece(at)
                    val length = kotlin.math.round(seconds * 1e6).toLong()
                    val key = lock?.let { if (it.iv != null) it else Lock(it.keyAddress, numberIv(number)) }
                    segments += Segment(piece, time, length, init, key, number, null)
                    time += length
                    number++
                    range = null
                    seconds = 0.0
                }
            }
        }
        if (segments.isEmpty() && (ended || onDemand)) throw ParserException.createForMalformedManifest("An HLS playlist with nothing in it", null)
        val live = !ended && !onDemand
        return SegmentPlan(segments, if (live) C.TIME_UNSET else time, live, (target * 1e6).toLong(), 0, address)
    }

    /** NAME=value,NAME="value, with commas" */
    internal fun attributes(line: String): Map<String, String> =
        Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].removeSurrounding("\"") }

    private fun numberIv(number: Long): ByteArray = ByteArray(16) { i -> if (i < 8) 0 else (number shr (8 * (15 - i))).toByte() }

    private fun hex(text: String): ByteArray? {
        val digits = text.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        if (digits.length != 32) return null
        return ByteArray(16) { i -> digits.substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: return null }
    }
}
