package java.util

import kotlin.concurrent.atomics.AtomicLong

/**
 * java.util.Random, number for number: charts, stars and the ghost's misses
 * are made from a seed, and must come out as on the phone.
 */
open class Random(seed: Long) {
    constructor() : this(uniquifier.addAndFetch(-0x61c8864680b583ebL) xor System.nanoTime())

    private val seed = AtomicLong((seed xor MULTIPLIER) and MASK)
    private var spareGaussian = 0.0
    private var hasSpareGaussian = false

    open fun setSeed(seed: Long) {
        this.seed.store((seed xor MULTIPLIER) and MASK)
        hasSpareGaussian = false
    }

    protected open fun next(bits: Int): Int {
        while (true) {
            val old = seed.load()
            val new = (old * MULTIPLIER + 0xBL) and MASK
            if (seed.compareAndSet(old, new)) return (new ushr (48 - bits)).toInt()
        }
    }

    open fun nextInt(): Int = next(32)

    open fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive" }
        var r = next(31)
        val m = bound - 1
        if (bound and m == 0) return ((bound * r.toLong()) shr 31).toInt()
        var u = r
        while (true) {
            r = u % bound
            if (u - r + m >= 0) return r
            u = next(31)
        }
    }

    open fun nextLong(): Long = (next(32).toLong() shl 32) + next(32)
    open fun nextBoolean(): Boolean = next(1) != 0
    open fun nextFloat(): Float = next(24) / (1 shl 24).toFloat()
    open fun nextDouble(): Double = ((next(26).toLong() shl 27) + next(27)) * (1.0 / (1L shl 53))

    open fun nextBytes(bytes: ByteArray) {
        var i = 0
        while (i < bytes.size) {
            var random = nextInt()
            repeat(minOf(bytes.size - i, 4)) {
                bytes[i++] = random.toByte()
                random = random shr 8
            }
        }
    }

    open fun nextGaussian(): Double {
        if (hasSpareGaussian) {
            hasSpareGaussian = false
            return spareGaussian
        }
        while (true) {
            val v1 = 2 * nextDouble() - 1
            val v2 = 2 * nextDouble() - 1
            val s = v1 * v1 + v2 * v2
            if (s >= 1 || s == 0.0) continue
            val multiplier = kotlin.math.sqrt(-2 * kotlin.math.ln(s) / s)
            spareGaussian = v2 * multiplier
            hasSpareGaussian = true
            return v1 * multiplier
        }
    }

    private companion object {
        const val MULTIPLIER = 0x5DEECE66DL
        const val MASK = (1L shl 48) - 1
        val uniquifier = AtomicLong(8682522807148012L)
    }
}

private typealias System = java.lang.System
