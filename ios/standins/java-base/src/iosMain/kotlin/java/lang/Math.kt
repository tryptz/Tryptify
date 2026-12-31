package java.lang

object Math {
    const val PI: kotlin.Double = kotlin.math.PI
    const val E: kotlin.Double = kotlin.math.E

    fun abs(a: Int): Int = kotlin.math.abs(a)
    fun abs(a: kotlin.Long): kotlin.Long = kotlin.math.abs(a)
    fun abs(a: kotlin.Float): kotlin.Float = kotlin.math.abs(a)
    fun abs(a: kotlin.Double): kotlin.Double = kotlin.math.abs(a)
    fun min(a: Int, b: Int): Int = minOf(a, b)
    fun min(a: kotlin.Long, b: kotlin.Long): kotlin.Long = minOf(a, b)
    fun min(a: kotlin.Float, b: kotlin.Float): kotlin.Float = minOf(a, b)
    fun min(a: kotlin.Double, b: kotlin.Double): kotlin.Double = minOf(a, b)
    fun max(a: Int, b: Int): Int = maxOf(a, b)
    fun max(a: kotlin.Long, b: kotlin.Long): kotlin.Long = maxOf(a, b)
    fun max(a: kotlin.Float, b: kotlin.Float): kotlin.Float = maxOf(a, b)
    fun max(a: kotlin.Double, b: kotlin.Double): kotlin.Double = maxOf(a, b)

    fun floor(a: kotlin.Double): kotlin.Double = kotlin.math.floor(a)
    fun ceil(a: kotlin.Double): kotlin.Double = kotlin.math.ceil(a)
    fun rint(a: kotlin.Double): kotlin.Double = kotlin.math.round(a)

    /** Half goes up, so -2.5 is -2. NaN is 0, and what does not fit is the nearest that does. */
    fun round(a: kotlin.Double): kotlin.Long {
        val down = kotlin.math.floor(a)
        return (if (a - down >= 0.5) down + 1.0 else down).toLong()
    }

    fun round(a: kotlin.Float): Int {
        val down = kotlin.math.floor(a)
        return (if (a - down >= 0.5f) down + 1f else down).toInt()
    }

    fun pow(a: kotlin.Double, b: kotlin.Double): kotlin.Double {
        // Java: 1 to the power of NaN or infinity is NaN; C says 1.
        if (b.isNaN() || (b.isInfinite() && kotlin.math.abs(a) == 1.0)) return kotlin.Double.NaN
        return platform.posix.pow(a, b)
    }
    fun sqrt(a: kotlin.Double): kotlin.Double = kotlin.math.sqrt(a)
    fun cbrt(a: kotlin.Double): kotlin.Double = platform.posix.cbrt(a)
    fun hypot(x: kotlin.Double, y: kotlin.Double): kotlin.Double = kotlin.math.hypot(x, y)
    fun exp(a: kotlin.Double): kotlin.Double = kotlin.math.exp(a)
    fun expm1(a: kotlin.Double): kotlin.Double = kotlin.math.expm1(a)
    fun log(a: kotlin.Double): kotlin.Double = kotlin.math.ln(a)
    fun log10(a: kotlin.Double): kotlin.Double = kotlin.math.log10(a)
    fun log1p(a: kotlin.Double): kotlin.Double = kotlin.math.ln1p(a)
    fun sin(a: kotlin.Double): kotlin.Double = kotlin.math.sin(a)
    fun cos(a: kotlin.Double): kotlin.Double = kotlin.math.cos(a)
    fun tan(a: kotlin.Double): kotlin.Double = kotlin.math.tan(a)
    fun asin(a: kotlin.Double): kotlin.Double = kotlin.math.asin(a)
    fun acos(a: kotlin.Double): kotlin.Double = kotlin.math.acos(a)
    fun atan(a: kotlin.Double): kotlin.Double = kotlin.math.atan(a)
    fun atan2(y: kotlin.Double, x: kotlin.Double): kotlin.Double = kotlin.math.atan2(y, x)
    fun sinh(x: kotlin.Double): kotlin.Double = kotlin.math.sinh(x)
    fun cosh(x: kotlin.Double): kotlin.Double = kotlin.math.cosh(x)
    fun tanh(x: kotlin.Double): kotlin.Double = kotlin.math.tanh(x)
    fun signum(d: kotlin.Double): kotlin.Double = kotlin.math.sign(d)
    fun signum(f: kotlin.Float): kotlin.Float = kotlin.math.sign(f)

    // The constants the JDK multiplies by, so the last bit is the same.
    fun toRadians(angdeg: kotlin.Double): kotlin.Double = angdeg * 0.017453292519943295
    fun toDegrees(angrad: kotlin.Double): kotlin.Double = angrad * 57.29577951308232

    fun floorMod(x: Int, y: Int): Int = x.mod(y)
    fun floorMod(x: kotlin.Long, y: kotlin.Long): kotlin.Long = x.mod(y)
    fun floorMod(x: kotlin.Long, y: Int): Int = x.mod(y)
    fun floorDiv(x: Int, y: Int): Int = x.floorDiv(y)
    fun floorDiv(x: kotlin.Long, y: kotlin.Long): kotlin.Long = x.floorDiv(y)

    fun addExact(x: Int, y: Int): Int = toIntExact(x.toLong() + y)
    fun subtractExact(x: Int, y: Int): Int = toIntExact(x.toLong() - y)
    fun multiplyExact(x: Int, y: Int): Int = toIntExact(x.toLong() * y)
    fun toIntExact(value: kotlin.Long): Int {
        if (value != value.toInt().toLong()) throw ArithmeticException("integer overflow")
        return value.toInt()
    }

    fun random(): kotlin.Double = kotlin.random.Random.nextDouble()
}

typealias StrictMath = Math
