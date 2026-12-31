package tf.tryptify.jvm

import java.io.File
import java.io.InputStream
import java.lang.Class as JavaClass
import java.net.URL
import kotlin.reflect.KClass

// What the phone's tests ask of the JVM and the app never does. There is no
// reflection here, so a class's fields are read from its source: the tests run
// on the machine that built them (tf.tryptify.tests.Where).

/** Finds the tests' resources in the checkout. */
class ClassLoader internal constructor(private val root: String) {
    fun getResource(name: String): URL? = File(root, name).takeIf { it.exists() }?.toURI()?.toURL()
    fun getResourceAsStream(name: String): InputStream? = getResource(name)?.openStream()
}

val JavaClass<*>.classLoader: ClassLoader? get() = ClassLoader(tf.tryptify.tests.PHONE_APP + "/src/test/resources")

val <T : Any> KClass<T>.javaPrimitiveType: JavaClass<T>? get() = java

class Field internal constructor(val name: String, val type: JavaClass<*>, private val constant: Int?) {
    fun getInt(@Suppress("UNUSED_PARAMETER") of: Any?): Int = constant ?: throw IllegalArgumentException("$name has no constant")
}

/** The constants of a part of R, such as R.string. */
val JavaClass<*>.fields: List<Field>
    get() {
        check(name.startsWith("tf.monochrome.android.R.")) { "$name is not part of R" }
        val r = File(tf.tryptify.tests.PHONE_APP + "/../ios/standins/resources/build/generated/resources/tf/monochrome/android/R.kt")
        return r.readLines()
            .dropWhile { it.trim() != "object $simpleName {" }.drop(1)
            .takeWhile { it.trim() != "}" }
            .mapNotNull { Regex("""const val `(\w+)`: Int = 0x([0-9A-F]+)""").find(it) }
            .map { Field(it.groupValues[1], Int::class.java, it.groupValues[2].toLong(16).toInt()) }
            .also { check(it.isNotEmpty()) { "no $name in $r" } }
    }

/** The Float properties a data class of the phone's is made of. */
val JavaClass<*>.declaredFields: List<Field>
    get() {
        val folder = File(tf.tryptify.tests.PHONE_APP + "/src/main/java/" + name.substringBeforeLast('.').replace('.', '/'))
        val start = "class $simpleName("
        val source = folder.listFiles().orEmpty().filter { it.name.endsWith(".kt") }.map { it.readText() }.single { start in it }
        return source.substringAfter(start).substringBefore("\n)").lines()
            .mapNotNull { Regex("""^\s*val (\w+): Float\b""").find(it) }
            .map { Field(it.groupValues[1], Float::class.java, null) }
            .also { check(it.isNotEmpty()) { "no Float in $name" } }
    }
