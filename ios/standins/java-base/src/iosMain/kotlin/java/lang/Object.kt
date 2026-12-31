package java.lang

/** A lock that can be waited on: java.lang.Object, for the code that makes one to call wait and notifyAll. */
open class Object {
    fun wait() = tf.tryptify.jvm.waitOn(this, 0L)
    fun wait(timeoutMillis: kotlin.Long) = tf.tryptify.jvm.waitOn(this, timeoutMillis)
    fun notify() = tf.tryptify.jvm.notifyOne(this)
    fun notifyAll() = tf.tryptify.jvm.notifyEveryone(this)
}
