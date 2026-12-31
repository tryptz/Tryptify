package android.content

import android.net.Uri
import android.os.Parcelable

class ContentValues() : Parcelable {
    constructor(size: Int) : this()
    constructor(from: ContentValues) : this() { map.putAll(from.map) }

    private val map = LinkedHashMap<String, Any?>()

    fun put(key: String, value: String?) { map[key] = value }
    fun put(key: String, value: Int?) { map[key] = value }
    fun put(key: String, value: Long?) { map[key] = value }
    fun put(key: String, value: Short?) { map[key] = value }
    fun put(key: String, value: Byte?) { map[key] = value }
    fun put(key: String, value: Float?) { map[key] = value }
    fun put(key: String, value: Double?) { map[key] = value }
    fun put(key: String, value: Boolean?) { map[key] = value }
    fun put(key: String, value: ByteArray?) { map[key] = value }
    fun putNull(key: String) { map[key] = null }
    fun putAll(other: ContentValues) { map.putAll(other.map) }

    fun get(key: String): Any? = map[key]
    fun getAsString(key: String): String? = map[key]?.toString()
    fun getAsInteger(key: String): Int? = (map[key] as? Number)?.toInt() ?: (map[key] as? CharSequence)?.toString()?.toIntOrNull()
    fun getAsLong(key: String): Long? = (map[key] as? Number)?.toLong() ?: (map[key] as? CharSequence)?.toString()?.toLongOrNull()
    fun getAsBoolean(key: String): Boolean? = when (val value = map[key]) {
        is Boolean -> value
        is CharSequence -> value.toString().equals("true", ignoreCase = true) || value.toString() == "1"
        is Number -> value.toInt() != 0
        else -> null
    }

    fun containsKey(key: String): Boolean = key in map
    fun remove(key: String) { map.remove(key) }
    fun clear() = map.clear()
    fun size(): Int = map.size
    fun isEmpty(): Boolean = map.isEmpty()
    fun keySet(): Set<String> = map.keys
    fun valueSet(): Set<Map.Entry<String, Any?>> = map.entries
    override fun equals(other: Any?): Boolean = other is ContentValues && other.map == map
    override fun hashCode(): Int = map.hashCode()
    override fun toString(): String = map.entries.joinToString(" ") { "${it.key}=${it.value}" }
}

object ContentUris {
    fun withAppendedId(contentUri: Uri, id: Long): Uri = contentUri.buildUpon().appendEncodedPath(id.toString()).build()

    /** -1 for a link with no last part, as on Android; a last part that is no number throws. */
    fun parseId(contentUri: Uri): Long = contentUri.lastPathSegment?.toLong() ?: -1
}
