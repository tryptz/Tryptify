package java.lang

// Names of java.lang whose class is Kotlin's own, or is in tf.tryptify.jvm
// because the phone's files reach a class nested in it (a nested class cannot
// be reached through an alias).

typealias Runnable = kotlinx.coroutines.Runnable
typealias AutoCloseable = kotlin.AutoCloseable
typealias CharSequence = kotlin.CharSequence
typealias Comparable<T> = kotlin.Comparable<T>
typealias Iterable<T> = kotlin.collections.Iterable<T>
typealias Appendable = kotlin.text.Appendable
typealias StringBuilder = kotlin.text.StringBuilder
typealias StringBuffer = kotlin.text.StringBuilder
typealias Thread = tf.tryptify.jvm.Thread
typealias Character = tf.tryptify.jvm.Character
