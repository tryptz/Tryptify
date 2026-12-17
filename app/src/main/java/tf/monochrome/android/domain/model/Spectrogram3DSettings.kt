package tf.monochrome.android.domain.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

/**
 * The cover's third view: the music as a sheet of water (a spectrogram drawn
 * as a lit, rippled surface). Time runs sideways, the newest at the right edge; pitch
 * runs into the distance, bass at the front. Stored as one JSON blob and
 * synced like [SpectrumWaterfallSettings], clamped on the way in and out.
 *
 * [quality] and [preview] are the listener's own: a theme neither sets nor
 * shares them ([withPersonalFrom]).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Spectrogram3DSettings(
    /** Speed: how many seconds of music the front edge spans, right to left. */
    val secondsAcross: Float = 4f,
    /** How high the camera looks down: low is a near-flat horizon, high looks down on it. */
    val angleDeg: Float = 18f,
    /**
     * Bend: the sheet curved round in the floor's own plane, like half a
     * record seen from the front, in degrees across the whole field. 0 is
     * straight; 180 is half a record, its label at the front, the newest
     * sound at the right end and the oldest at the left.
     */
    val bendDeg: Float = 0f,
    /** How tall the peaks stand, 1 as shipped, up to [MAX_PEAK] (500%, the owner's asking, 2026-12-05). */
    val peakHeight: Float = 1f,
    /**
     * What colours the water by its loudness ([SpectrogramColors], by key):
     * the album's, as shipped, or a gradient from quiet to loud as FL
     * Studio's Wave Candy colours its spectrogram. A key, not an enum: a
     * palette a newer build or a theme names reads as the album's here,
     * where an unknown enum would throw the whole look away.
     */
    val colors: String = SpectrogramColors.ALBUM.key,
    /** The Custom palette's colours, quiet to loud, as 0xRRGGBB: [MIN_CUSTOM_COLORS] to [MAX_CUSTOM_COLORS]. */
    val customColors: List<Int> = DEFAULT_CUSTOM_COLORS,
    /** How shiny the surface is: 0 matte, 1 wet. */
    val gloss: Float = 0.6f,
    /** How much light glows through the ridges, in the album's second colour. */
    val subsurface: Float = 0.7f,
    /** 0 sharp, detailed ridges; 1 soft and rounded (a blur across pitch). */
    val smoothness: Float = 0.3f,
    /** How long the surface takes to rise to a new sound, in ms. 0 is at once. */
    val attackMs: Float = 12f,
    /** How long a sound stands as it dies away, in ms. 0 drops at once. */
    val releaseMs: Float = 160f,
    /**
     * The FFT's size, in samples at 44.1 and 48 kHz ([FFT_SIZES]): short
     * answers at once with fat notes, long is fine in pitch and late.
     */
    val fftSize: Int = 4096,
    /** How much each FFT window overlaps the one before, in percent: more is more spectra a second. */
    val overlapPct: Float = 96f,
    /** dB from the floor to a full peak: narrow stands everything up, wide keeps the quiet low. */
    val rangeDb: Float = 23f,
    /** The water's own small waves and the glints on them, 0 a still pool. */
    val ripples: Float = 0.6f,
    /** How dark the shadows the peaks cast are, 0 none. */
    val shadows: Float = 0.85f,
    /** How much the words being sung light the surface, in the Lyrics view. 0 leaves it to the sun. */
    val lyricLight: Float = 0.8f,
    /** How quickly the back fades into the cover. */
    val haze: Float = 0.55f,
    /**
     * Motion blur: how long the picture is exposed as it scrolls, 0 none and
     * 1 a twenty-fourth of a second, so the faster the speed, the longer the
     * streaks.
     */
    val motionBlur: Float = 0.5f,
    /**
     * Was the "Behind the player" switch. No longer read: the 3D spectrogram
     * is always behind the player (`spectrogramBehindPlayer`, 2026-12-09).
     * Kept so saved looks, synced settings and shared themes still read.
     */
    val background: Boolean = false,
    /** The lowest pitch shown, at the front, in Hz. */
    val minHz: Float = 30f,
    /** The highest pitch shown, at the back, in Hz. */
    val maxHz: Float = 5_000f,
    /** Mesh detail, [MIN_QUALITY]..[MAX_QUALITY]. Personal: older phones want fewer points. */
    val quality: Int = 2,
    /** The Settings preview is shown. Personal. */
    val preview: Boolean = true,
    /**
     * Which renderer the look was set for ([LOOK]). Always written, so a
     * saved look without it is known to be from before ([savedForAnOlderLook]).
     */
    @EncodeDefault val look: Int = LOOK,
) {
    /** Every value in its range; a value that is not a number takes the default. */
    fun clamped(): Spectrogram3DSettings {
        val d = DEFAULT
        fun Float.c(min: Float, max: Float, def: Float) = if (isFinite()) coerceIn(min, max) else def
        val low = minHz.c(MIN_HZ, MAX_LOW_HZ, d.minHz)
        // At least two octaves between the ends, so there is a landscape to draw.
        val high = maxHz.c(MIN_HIGH_HZ, MAX_HZ, d.maxHz).coerceAtLeast(low * MIN_RANGE_RATIO).coerceAtMost(MAX_HZ)
        return copy(
            secondsAcross = secondsAcross.c(MIN_SECONDS, MAX_SECONDS, d.secondsAcross),
            angleDeg = angleDeg.c(MIN_ANGLE_DEG, MAX_ANGLE_DEG, d.angleDeg),
            bendDeg = bendDeg.c(MIN_BEND_DEG, MAX_BEND_DEG, d.bendDeg),
            peakHeight = peakHeight.c(MIN_PEAK, MAX_PEAK, d.peakHeight),
            colors = SpectrogramColors.of(colors).key,
            customColors = customColorsClamped(customColors),
            gloss = gloss.c(0f, 1f, d.gloss),
            subsurface = subsurface.c(0f, 1f, d.subsurface),
            smoothness = smoothness.c(0f, 1f, d.smoothness),
            attackMs = attackMs.c(0f, MAX_ATTACK_MS, d.attackMs),
            releaseMs = releaseMs.c(0f, MAX_RELEASE_MS, d.releaseMs),
            fftSize = fftSizeNear(fftSize),
            overlapPct = overlapPct.c(MIN_OVERLAP_PCT, MAX_OVERLAP_PCT, d.overlapPct),
            rangeDb = rangeDb.c(MIN_RANGE_DB, MAX_RANGE_DB, d.rangeDb),
            ripples = ripples.c(0f, 1f, d.ripples),
            shadows = shadows.c(0f, 1f, d.shadows),
            lyricLight = lyricLight.c(0f, 1f, d.lyricLight),
            haze = haze.c(0f, 1f, d.haze),
            motionBlur = motionBlur.c(0f, 1f, d.motionBlur),
            minHz = low,
            maxHz = high,
            quality = quality.coerceIn(MIN_QUALITY, MAX_QUALITY),
            look = LOOK,
        )
    }

    /**
     * The gradient the water is coloured by, quiet to loud, as 0xRRGGBB; null
     * for the album's colours ([SpectrogramColors.ALBUM]).
     */
    fun gradient(): IntArray? {
        val palette = SpectrogramColors.of(colors)
        return when (palette) {
            SpectrogramColors.ALBUM -> null
            SpectrogramColors.CUSTOM -> customColorsClamped(customColors).toIntArray()
            else -> palette.stops
        }
    }

    /** This look with [other]'s personal settings: what a theme applied over [other] gives. */
    fun withPersonalFrom(other: Spectrogram3DSettings): Spectrogram3DSettings =
        copy(quality = other.quality, preview = other.preview)

    companion object {
        /**
         * The Custom palette before it is edited: black, through cyan, to
         * white. Before [DEFAULT]: a companion's values are made in order, and
         * the default settings read this one.
         */
        val DEFAULT_CUSTOM_COLORS = listOf(0x000000, 0x00B8D4, 0xFFFFFF)

        val DEFAULT = Spectrogram3DSettings()

        /**
         * The renderer the sliders are tuned for: 2 is the water lit per
         * pixel, with shadows. Values saved for the first one (each mesh
         * point lit) do not carry over: there Smoothness near 100% and Gloss
         * near 0 hid its blocks, and here they flatten the water and put its
         * light out. That is what the owner's phone showed against the demo
         * on 2026-11-26 ("it looks nothing like the demo").
         */
        const val LOOK = 2

        /** Whether [savedJson] was written before the look's version was: by the first renderer's builds. */
        fun savedForAnOlderLook(savedJson: String): Boolean = !savedJson.contains("\"look\"")

        /**
         * What a saved value means now: one from an older look gives the
         * look as shipped, with the listener's own quality and preview
         * switch kept.
         */
        fun fromSaved(savedJson: String, decoded: Spectrogram3DSettings): Spectrogram3DSettings =
            if (savedForAnOlderLook(savedJson)) DEFAULT.withPersonalFrom(decoded) else decoded

        /** The fastest: half a second until 2026-11-28, when the owner asked for a tenth. */
        const val MIN_SECONDS = 0.1f
        const val MAX_SECONDS = 20f

        /**
         * Where a speed stands on its slider, 0 the fastest and 1 the
         * slowest. Even by the ratio, not by the second: a tenth of a second
         * to one second is as much of the track as two seconds to twenty.
         * Laid out by the second, everything under half a second would be
         * the track's first fiftieth, which no thumb can set.
         */
        fun speedPosition(seconds: Float): Float =
            (ln(seconds.coerceIn(MIN_SECONDS, MAX_SECONDS) / MIN_SECONDS) / ln(MAX_SECONDS / MIN_SECONDS)).coerceIn(0f, 1f)

        /** The speed at [position] of its slider ([speedPosition] back again). */
        fun speedAt(position: Float): Float =
            (MIN_SECONDS * (MAX_SECONDS / MIN_SECONDS).pow(position.coerceIn(0f, 1f))).coerceIn(MIN_SECONDS, MAX_SECONDS)

        /** A speed as the slider shows it: hundredths under a second, where a tenth is a big step. */
        fun speedLabel(seconds: Float): String =
            String.format(Locale.US, if (seconds < 0.995f) "%.2f s" else "%.1f s", seconds)
        const val MIN_ANGLE_DEG = 5f
        /** Straight, as the sheet always was. */
        const val MIN_BEND_DEG = 0f
        /** Half a record: the field's two ends on one line at the front. Further, they would curl in toward the camera. */
        const val MAX_BEND_DEG = 180f
        const val MAX_ANGLE_DEG = 60f
        const val MIN_PEAK = 0.25f
        /** 500%: 200% until 2026-12-05, when the owner asked for more. Taller peaks are cut at the view's top edge. */
        const val MAX_PEAK = 5f

        const val MIN_CUSTOM_COLORS = 2
        const val MAX_CUSTOM_COLORS = 5


        /**
         * [colors] as a Custom palette can hold them: 0xRRGGBB each (alpha
         * dropped), the first [MAX_CUSTOM_COLORS], and at least
         * [MIN_CUSTOM_COLORS] (a lone colour runs to itself; none is the default).
         */
        fun customColorsClamped(colors: List<Int>): List<Int> {
            val rgb = colors.take(MAX_CUSTOM_COLORS).map { it and 0xFFFFFF }
            return when {
                rgb.isEmpty() -> DEFAULT_CUSTOM_COLORS
                rgb.size < MIN_CUSTOM_COLORS -> List(MIN_CUSTOM_COLORS) { rgb[0] }
                else -> rgb
            }
        }
        const val MIN_HZ = 20f
        const val MAX_LOW_HZ = 2_000f
        const val MIN_HIGH_HZ = 500f
        const val MAX_HZ = 20_000f
        const val MIN_RANGE_RATIO = 4f
        /** The FFT sizes on offer (the analyzer's own list, repeated here for the model: [Spectrogram3DSceneTest] holds them equal). */
        val FFT_SIZES = intArrayOf(256, 512, 1024, 2048, 4096, 8192, 16384)
        const val MIN_OVERLAP_PCT = 50f
        const val MAX_OVERLAP_PCT = 99f
        const val MIN_RANGE_DB = 12f
        const val MAX_RANGE_DB = 60f

        /** [size] as one of [FFT_SIZES]: the nearest, by the octave. */
        fun fftSizeNear(size: Int): Int {
            var best = FFT_SIZES[0]
            for (candidate in FFT_SIZES) {
                if (kotlin.math.abs(kotlin.math.ln(size.coerceAtLeast(1).toFloat() / candidate)) <
                    kotlin.math.abs(kotlin.math.ln(size.coerceAtLeast(1).toFloat() / best))
                ) {
                    best = candidate
                }
            }
            return best
        }

        const val MAX_ATTACK_MS = 200f
        const val MAX_RELEASE_MS = 1500f
        const val MIN_QUALITY = 1
        const val MAX_QUALITY = 4
    }
}

/**
 * The 3D spectrogram's palettes: how the water is coloured by its loudness,
 * quiet to loud. [ALBUM] is the look as shipped (the album's colour, pale on
 * the swells, its second colour on the tops); every other is a gradient the
 * water runs through from its troughs to its loudest tops, as FL Studio's
 * Wave Candy colours a spectrogram. [CUSTOM] is the listener's own
 * ([Spectrogram3DSettings.customColors]).
 */
enum class SpectrogramColors(val key: String, val stops: IntArray) {
    ALBUM("album", intArrayOf()),
    /** Wave Candy's own look: black, indigo, purple, red, orange, yellow, white. */
    HEAT("heat", intArrayOf(0x000000, 0x2A0A5E, 0x8B1A8F, 0xE0302A, 0xFF8C1A, 0xFFE34D, 0xFFFFFF)),
    FIRE("fire", intArrayOf(0x000000, 0x3D0000, 0xA50F00, 0xFF4E00, 0xFFB300, 0xFFF5C0)),
    ICE("ice", intArrayOf(0x000814, 0x03256C, 0x1768AC, 0x06BEE1, 0xA6F0FF, 0xFFFFFF)),
    NEON("neon", intArrayOf(0x05010F, 0x3A0CA3, 0xB5179E, 0xF72585, 0x4CC9F0, 0xE8FFFF)),
    RAINBOW("rainbow", intArrayOf(0x14002E, 0x3B0A8F, 0x1F4FFF, 0x00C2D8, 0x1BD14A, 0xF2E205, 0xFF7A00, 0xFF1E2D)),
    MONO("mono", intArrayOf(0x050505, 0xFFFFFF)),
    CUSTOM("custom", intArrayOf());

    /**
     * This palette as it is drawn: its colours at the nine places the shader
     * takes ([ramp]), worked out once. Not to be written to. A palette of 6,
     * 7 or 8 colours does not fall on those nine places, so a colour named
     * above comes out mixed with its neighbours (a third of it theirs for
     * Heat's seven, two fifths for Rainbow's eight); Settings shows these
     * nine, not the named ones, so the swatch is the picture.
     */
    val drawn: FloatArray by lazy { ramp(stops) }

    companion object {
        /** The palette under [key]; the album's for a key this build does not know. */
        fun of(key: String?): SpectrogramColors = entries.firstOrNull { it.key == key } ?: ALBUM

        /**
         * How many evenly spaced colours the shader takes: a gradient of 2,
         * 3, 5 or 9 colours is drawn exactly, and any other is drawn as these
         * nine of it, straight between each two ([ramp]).
         */
        const val RAMP_STOPS = 9

        /**
         * [gradient] (evenly spaced colours, quiet to loud, 0xRRGGBB) at
         * [RAMP_STOPS] evenly spaced places, each 0..1 red, green, blue: what
         * the shader and the plain drawing both interpolate between.
         */
        fun ramp(gradient: IntArray): FloatArray {
            val out = FloatArray(RAMP_STOPS * 3)
            if (gradient.isEmpty()) return out
            for (i in 0 until RAMP_STOPS) {
                val c = at(gradient, i / (RAMP_STOPS - 1f))
                out[i * 3] = c[0]; out[i * 3 + 1] = c[1]; out[i * 3 + 2] = c[2]
            }
            return out
        }

        /** [gradient] at [t] (0 quiet, 1 loud), as 0..1 red, green, blue: straight between its neighbours. */
        fun at(gradient: IntArray, t: Float): FloatArray {
            if (gradient.isEmpty()) return floatArrayOf(0f, 0f, 0f)
            if (gradient.size == 1) return channels(gradient[0])
            val x = t.coerceIn(0f, 1f) * (gradient.size - 1)
            val i = x.toInt().coerceAtMost(gradient.size - 2)
            val f = x - i
            val a = channels(gradient[i])
            val b = channels(gradient[i + 1])
            return floatArrayOf(a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f)
        }

        private fun channels(rgb: Int) = floatArrayOf(
            ((rgb shr 16) and 0xFF) / 255f, ((rgb shr 8) and 0xFF) / 255f, (rgb and 0xFF) / 255f,
        )
    }
}
