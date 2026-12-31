import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Arrays
import java.util.Base64
import java.util.Collections
import java.util.Date
import java.util.IdentityHashMap
import java.util.Locale
import java.util.PriorityQueue
import java.util.Random
import java.util.TreeMap
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tf.tryptify.jvm.*

/** Numbers and orders marked "JDK" were printed by a JDK 21. */
class JavaUtilTest {
    private fun drawn(seed: Long): List<Any> = Random(seed).run {
        listOf(
            nextInt(), nextInt(10), nextInt(16), nextInt((1 shl 30) or 1), nextLong(), nextFloat(), nextDouble(), nextBoolean(),
            nextGaussian(), nextGaussian(),
        )
    }

    @Test
    fun randomIsTheJdks() {
        assertEquals(
            listOf<Any>(
                -1155484576, 8, 3, 663681053, -8292973307042192125L, 0.59754527f, 0.7815346320453048, false,
                -0.027290262907887285, 0.11524570286202315,
            ),
            drawn(0L),
        )
        assertEquals(
            listOf<Any>(
                -1153945581, 4, 8, 863217336, 6571242089915010401L, 0.42131686f, 0.9495640712485132, false,
                0.1999923013317122, -0.6056304241706608,
            ),
            drawn(28L),
        )
        assertEquals(
            listOf<Any>(
                1155869324, 7, 10, 314447087, -2732364192705608872L, 0.08574462f, 0.1981272169983338, true,
                1.9413977414569221, 1.5109304069804204,
            ),
            drawn(-7L),
        )
        assertContentEquals(byteArrayOf(-65, 89, 3, -69, 88, -53, 53), ByteArray(7).also { Random(5).nextBytes(it) })
    }

    @Test
    fun shuffleIsTheJdks() {
        assertEquals(listOf(6, 8, 3, 1, 5, 0, 2, 4, 9, 7), (0..9).shuffled(Random(28)))
    }

    @Test
    fun linkedHashMapKeepsWhatWasUsedLast() {
        val cache = object : LinkedHashMap<String, Int>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>) = size > 3
        }
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3
        assertEquals(1, cache["a"])
        cache["d"] = 4
        assertEquals(listOf("c", "a", "d"), cache.keys.toList())
        assertNull(cache["b"])
        assertEquals(null, cache.putIfAbsent("e", 5))
        assertEquals(listOf("a", "d", "e"), cache.keys.toList())
    }

    @Test
    fun linkedHashMapAsksEitherOverride() {
        val cache = object : LinkedHashMap<Int, Int>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Int>?): Boolean = size > 2
        }
        for (i in 0 until 5) cache[i] = i
        assertEquals(listOf(3, 4), cache.keys.toList())
        cache[3] = 9
        assertEquals(listOf(3 to 9, 4 to 4), cache.toList())
    }

    @Test
    fun linkedHashMapIteratorRemovesAndNotices() {
        val map = LinkedHashMap<Int, String>()
        for (i in 0 until 6) map[i] = "$i"
        map.entries.removeAll { it.key % 2 == 0 }
        assertEquals("{1=1, 3=3, 5=5}", map.toString())
        assertFailsWith<ConcurrentModificationException> { for (key in map.keys) map.remove(key) }
        assertEquals(mapOf(1 to "a"), LinkedHashMap(mapOf(1 to "a")))
    }

    @Test
    fun treeMapIsSorted() {
        val map = TreeMap<String, Int>()
        for (word in listOf("b", "d", "a", "b", "c", "b")) map.merge(word, 1, Int::plus)
        assertEquals("{a=1, b=3, c=1, d=1}", map.toString())
        assertEquals("a", map.firstKey())
        assertEquals("d", map.lastKey())
        assertEquals("b", map.floorKey("bb"))
        assertEquals("c", map.ceilingKey("bb"))
        assertNull(map.lowerKey("a"))
        assertNull(map.higherKey("d"))
        map.remove("b")
        assertEquals(listOf("a", "c", "d"), map.keys.toList())
        assertFailsWith<NoSuchElementException> { TreeMap<String, Int>().firstKey() }
        assertEquals(listOf("C", "b", "A"), mapOf("A" to 1, "b" to 2, "C" to 3).toSortedMap(compareByDescending { it.lowercase() }).keys.toList())
    }

    @Test
    fun priorityQueue() {
        val queue = PriorityQueue<Int>(4, compareByDescending { it })
        for (n in listOf(3, 9, 1, 7, 5, 8)) queue.offer(n)
        queue.remove(7)
        assertEquals(listOf(9, 8, 5, 3, 1), generateSequence { queue.poll() }.toList())
        assertNull(queue.peek())
    }

    @Test
    fun identityAndSetsFromMaps() {
        val a = "x1".toCharArray().concatToString()
        val b = "x1".toCharArray().concatToString()
        val map = IdentityHashMap<String, Int>()
        map[a] = 1
        assertNull(map[b])
        map[b] = 2
        assertEquals(2, map.size)
        val set: MutableSet<String> = Collections.newSetFromMap(IdentityHashMap())
        assertTrue(set.add(a))
        assertFalse(set.add(a))
        assertTrue(set.add(b))
    }

    @Test
    fun mapsDefaultMethods() {
        val map = hashMapOf("a" to 1)
        assertEquals(1, map.putIfAbsent("a", 5))
        assertEquals(7, map.getOrDefault("z", 7))
        assertEquals(3, map.merge("a", 2, Int::plus))
        assertNull(map.merge("a", 2) { _, _ -> null })
        assertFalse("a" in map)
    }

    @Test
    fun arraysAndSystem() {
        val a = floatArrayOf(1f, 2f, 3f, 4f, 5f)
        System.arraycopy(a, 0, a, 1, 4)
        assertContentEquals(floatArrayOf(1f, 1f, 2f, 3f, 4f), a)
        System.arraycopy(a, 1, a, 0, 4)
        assertContentEquals(floatArrayOf(1f, 2f, 3f, 4f, 4f), a)
        assertFailsWith<IndexOutOfBoundsException> { System.arraycopy(a, 3, a, 0, 4) }
        Arrays.fill(a, 1, 3, 0f)
        assertContentEquals(floatArrayOf(1f, 0f, 0f, 4f, 4f), a)
        val held = arrayOf<String?>("a", "b")
        Arrays.fill(held, null)
        assertContentEquals(arrayOfNulls<String>(2), held)
    }

    @Test
    fun base64IsAsStrictAsTheJdks() {
        assertContentEquals(byteArrayOf(104, 105), Base64.getDecoder().decode("aGk="))
        assertContentEquals(byteArrayOf(104, 105), Base64.getDecoder().decode("aGk"))
        assertContentEquals(byteArrayOf(104), Base64.getDecoder().decode("aA=="))
        assertContentEquals(byteArrayOf(), Base64.getDecoder().decode(""))
        for (bad in listOf("aGk==", "aG k", "aA=", "a", "aGl!")) {
            assertFailsWith<IllegalArgumentException>(bad) { Base64.getDecoder().decode(bad) }
        }
        val bytes = ByteArray(256) { it.toByte() }
        assertContentEquals(bytes, Base64.getDecoder().decode(Base64.getEncoder().encodeToString(bytes)))
        assertEquals("-_8", Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(-5, -1)))
        assertContentEquals(byteArrayOf(104, 105, 33), Base64.getMimeDecoder().decode("aG\r\nkh"))
    }

    @Test
    fun uuid() {
        val text = "f47ac10b-58cc-4372-a567-0e02b2c3d479"
        val id = UUID.fromString(text)
        assertEquals(text, id.toString())
        assertEquals(-1156425726, id.hashCode())
        assertEquals("00000000-0000-0001-0000-000000000002", UUID(1L, 2L).toString())
        assertNotEquals(UUID.randomUUID(), UUID.randomUUID())
        assertEquals(4, UUID.randomUUID().version())
        assertFailsWith<IllegalArgumentException> { UUID.fromString("not one") }
    }

    @Test
    fun bigDecimalIsExact() {
        assertEquals("0.100000001490116119384765625", BigDecimal(0.1f.toDouble()).toPlainString())
        fun seven(f: Float) = BigDecimal(f.toDouble()).round(MathContext(7)).stripTrailingZeros().toPlainString()
        assertEquals("0.1", seven(0.1f))
        assertEquals("100", seven(100f))
        assertEquals("12345680", seven(1.2345678E7f))
        assertEquals("340282300000000000000000000000000000000", seven(Float.MAX_VALUE))
        assertEquals("0.0000000001", seven(1e-10f))
        assertEquals("-2.5", seven(-2.5f))
        assertEquals("33.33333", seven(33.333332f))
        assertEquals("10.0", BigDecimal("9.99").setScale(1, RoundingMode.HALF_UP).toPlainString())
        assertEquals("0", BigDecimal("-0.04").setScale(0, RoundingMode.HALF_UP).toPlainString())
        assertEquals(0, BigDecimal("2.00").compareTo(BigDecimal("2")))
        assertTrue(BigDecimal("-3") < BigDecimal("2"))
        assertEquals("1E+3", BigDecimal("1000").stripTrailingZeros().toString())
    }

    @Test
    fun mathRoundsAsJavaDoes() {
        assertEquals(-2L, Math.round(-2.5))
        assertEquals(-1L, Math.round(-1.5))
        assertEquals(0L, Math.round(0.49999999999999994))
        assertEquals(1L, Math.round(0.5))
        assertEquals(3, Math.round(2.5f))
        assertEquals(0L, Math.round(Double.NaN))
        assertEquals(Long.MAX_VALUE, Math.round(1e300))
        assertEquals(4, Math.floorMod(-1, 5))
        assertEquals(2, Math.floorMod(-3L, 5))
        assertEquals(0x04030201, Integer.reverseBytes(0x01020304))
        assertEquals(0x0201.toShort(), java.lang.Short.reverseBytes(0x0102.toShort()))
        assertEquals("ffffffff", Integer.toHexString(-1))
    }

    @Test
    fun locales() {
        val chinese = Locale.forLanguageTag("zh-hant-tw")
        assertEquals("zh", chinese.language)
        assertEquals("Hant", chinese.script)
        assertEquals("TW", chinese.country)
        assertEquals("zh-Hant-TW", chinese.toLanguageTag())
        assertEquals("en_US", Locale.US.toString())
        assertEquals(Locale.ROOT, Locale.forLanguageTag(""))
        assertEquals("und", Locale.ROOT.toLanguageTag())
        assertEquals("Germany", Locale("", "DE").getDisplayCountry(Locale.ENGLISH))
        assertEquals("Deutschland", Locale.Builder().setRegion("de").build().getDisplayCountry(Locale.GERMAN))
        assertEquals("French", Locale.forLanguageTag("fr").getDisplayLanguage(Locale.ENGLISH))
        assertTrue(Locale.getDefault().language.isNotEmpty())
        assertTrue(Locale.getDefault().country.isNotEmpty())
    }

    @Test
    fun timeAndDates() {
        assertEquals(86_400_000L, TimeUnit.HOURS.toMillis(24))
        assertEquals(Long.MAX_VALUE, TimeUnit.DAYS.toNanos(Long.MAX_VALUE))
        assertEquals(-1L, TimeUnit.MILLISECONDS.toSeconds(-1999))
        assertTrue(Date(1L).before(Date(2L)))
        assertTrue(System.currentTimeMillis() > 1_700_000_000_000L)
        val before = System.nanoTime()
        Thread.sleep(5)
        assertTrue(System.nanoTime() - before >= 5_000_000L)
    }
}
