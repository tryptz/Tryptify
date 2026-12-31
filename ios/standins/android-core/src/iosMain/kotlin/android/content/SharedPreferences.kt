package android.content

import android.util.Log
import java.io.File
import platform.Foundation.NSRecursiveLock
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_sync
import tf.tryptify.android.StoragePaths
import tf.tryptify.android.onMain
import tf.tryptify.jvm.readBytes
import tf.tryptify.jvm.writeBytes
import kotlin.concurrent.Volatile

interface SharedPreferences {
    val all: Map<String, *>
    fun getString(key: String, defValue: String?): String?
    fun getStringSet(key: String, defValues: Set<String>?): Set<String>?
    fun getInt(key: String, defValue: Int): Int
    fun getLong(key: String, defValue: Long): Long
    fun getFloat(key: String, defValue: Float): Float
    fun getBoolean(key: String, defValue: Boolean): Boolean
    operator fun contains(key: String): Boolean
    fun edit(): Editor
    fun registerOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener)
    fun unregisterOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener)

    fun interface OnSharedPreferenceChangeListener {
        fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?)
    }

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putStringSet(key: String, values: Set<String>?): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putFloat(key: String, value: Float): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun commit(): Boolean
        fun apply()
    }
}

/** One file a name, under Application Support/shared_prefs, held whole in memory as Android holds its XML. */
internal object PreferenceFiles {
    private val lock = NSRecursiveLock()
    private val open = HashMap<String, FilePreferences>()

    /** Writes go one after another, off the callers' threads. */
    val writer = dispatch_queue_create("tf.tryptify.preferences", null)

    private fun fileOf(name: String): File {
        require('/' !in name) { "File $name contains a path separator" }
        return File(StoragePaths.appFolder("shared_prefs"), "$name.prefs")
    }

    fun open(name: String): SharedPreferences = locked { open.getOrPut(name) { FilePreferences(fileOf(name)) } }

    fun delete(name: String): Boolean = locked {
        open.remove(name)?.forget()
        val file = fileOf(name)
        // After any write still on its way, or that write would bring the file back.
        dispatch_sync(writer) { file.delete() }
        !file.exists()
    }

    /** Waits for what apply() left to write. Called as the app goes to the background. */
    fun flush() = dispatch_sync(writer) { }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}

internal class FilePreferences(private val file: File) : SharedPreferences {
    private val lock = NSRecursiveLock()

    /** Never changed, only replaced: a reader needs no lock. */
    @Volatile
    private var values: Map<String, Any> = read()
    private var listeners: List<SharedPreferences.OnSharedPreferenceChangeListener> = emptyList()

    /** Counts edits, so that a queued write that a later one covers is skipped. */
    @Volatile
    private var edits = 0L

    @Volatile
    private var gone = false

    private fun read(): Map<String, Any> = try {
        if (file.exists()) PreferenceText.parse(file.readBytes().decodeToString()) else emptyMap()
    } catch (e: Exception) {
        Log.e("SharedPreferences", "${file.name} could not be read", e)
        emptyMap()
    }

    fun forget() { gone = true }

    override val all: Map<String, *> get() = HashMap(values)
    override fun getString(key: String, defValue: String?): String? = get(key) ?: defValue
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = get<Set<String>>(key) ?: defValues
    override fun getInt(key: String, defValue: Int): Int = get(key) ?: defValue
    override fun getLong(key: String, defValue: Long): Long = get(key) ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = get(key) ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = get(key) ?: defValue
    override fun contains(key: String): Boolean = key in values

    /** A value of another kind than asked throws ClassCastException, as on Android. */
    private inline fun <reified T : Any> get(key: String): T? = values[key]?.let { it as T }

    override fun edit(): SharedPreferences.Editor = Edit()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        locked { if (listeners.none { it === listener }) listeners = listeners + listener }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        locked { listeners = listeners.filterNot { it === listener } }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun write(what: Map<String, Any>): Boolean {
        if (gone) return false
        // Beside it, then in its place: a crash midway leaves the old file.
        val next = File(file.path + ".new")
        return try {
            next.writeBytes(PreferenceText.write(what).encodeToByteArray())
            next.renameTo(file)
        } catch (e: Exception) {
            Log.e("SharedPreferences", "${file.name} could not be written", e)
            false
        }
    }

    private inner class Edit : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private var clears = false

        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, values: Set<String>?) = put(key, values?.toSet())
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun remove(key: String) = put(key, null)
        private fun put(key: String, value: Any?): SharedPreferences.Editor = locked { changes[key] = value; this }
        override fun clear(): SharedPreferences.Editor = locked { clears = true; this }

        override fun commit(): Boolean {
            var done = false
            val now = take() ?: return true
            dispatch_sync(PreferenceFiles.writer) { done = write(now) }
            return done
        }

        override fun apply() {
            take() ?: return
            val mine = edits
            // The last of a burst writes for all of them.
            dispatch_async(PreferenceFiles.writer) { if (mine == edits) write(values) }
        }

        /** Makes the change in memory. Null when nothing is different. */
        private fun take(): Map<String, Any>? {
            val changed = LinkedHashSet<String>()
            val told: List<SharedPreferences.OnSharedPreferenceChangeListener>
            val next: LinkedHashMap<String, Any>
            lock.lock()
            try {
                next = LinkedHashMap(values)
                // The clear comes first, whatever the order they were called in.
                if (clears) {
                    changed += next.keys
                    next.clear()
                    clears = false
                }
                for ((key, value) in changes) {
                    if (value == null) {
                        if (next.remove(key) == null) continue
                    } else {
                        if (next[key] == value) continue
                        next[key] = value
                    }
                    changed += key
                }
                changes.clear()
                if (changed.isEmpty()) return null
                values = next
                edits++
                told = listeners
            } finally {
                lock.unlock()
            }
            if (told.isNotEmpty()) onMain {
                for (key in changed) told.forEach { it.onSharedPreferenceChanged(this@FilePreferences, key) }
            }
            return next
        }
    }
}

/** A line a value: its kind, its name, its text. */
internal object PreferenceText {
    fun write(values: Map<String, Any>): String = buildString {
        for ((key, value) in values) {
            when (value) {
                is String -> append('S').append(escape(key)).append('\t').append(escape(value))
                is Int -> append('I').append(escape(key)).append('\t').append(value)
                is Long -> append('L').append(escape(key)).append('\t').append(value)
                // Its bits: no digits are lost, whatever the value.
                is Float -> append('F').append(escape(key)).append('\t').append(value.toRawBits())
                is Boolean -> append('B').append(escape(key)).append('\t').append(value)
                is Set<*> -> {
                    append('T').append(escape(key))
                    value.forEach { append('\t').append(escape(it as String)) }
                }
                else -> continue
            }
            append('\n')
        }
    }

    fun parse(text: String): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for (line in text.split('\n')) {
            if (line.isEmpty()) continue
            val parts = line.substring(1).split('\t')
            val key = unescape(parts[0])
            val value = parts.getOrNull(1)
            out[key] = when (line[0]) {
                'S' -> unescape(value ?: continue)
                'I' -> value?.toIntOrNull() ?: continue
                'L' -> value?.toLongOrNull() ?: continue
                'F' -> Float.fromBits(value?.toIntOrNull() ?: continue)
                'B' -> value == "true"
                'T' -> parts.drop(1).mapTo(LinkedHashSet()) { unescape(it) }
                else -> continue
            }
        }
        return out
    }

    private fun escape(s: String): String =
        if (s.none { it == '\\' || it == '\t' || it == '\n' || it == '\r' }) s
        else s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c != '\\' || i == s.length) {
                out.append(c)
                continue
            }
            when (val e = s[i++]) {
                't' -> out.append('\t')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                else -> out.append(e)
            }
        }
        return out.toString()
    }
}
