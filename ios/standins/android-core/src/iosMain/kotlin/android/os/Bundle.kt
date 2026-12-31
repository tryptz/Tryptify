package android.os

import tf.tryptify.jvm.*

/** Something Android could send to another process. There is no other here: it is passed as it is. */
interface Parcelable {
    fun describeContents(): Int = 0

    companion object {
        const val PARCELABLE_WRITE_RETURN_VALUE = 1
    }
}

open class BaseBundle internal constructor() {
    internal val map = LinkedHashMap<String, Any?>()

    val isEmpty: Boolean get() = map.isEmpty()
    fun size(): Int = map.size
    fun keySet(): Set<String> = map.keys
    fun containsKey(key: String?): Boolean = map.containsKey(key ?: return false)
    fun remove(key: String?) { map.remove(key ?: return) }
    fun clear() = map.clear()

    fun get(key: String?): Any? = map[key ?: return null]
    internal fun putAny(key: String, value: Any?) { map[key] = value }

    /** A value of another kind than asked gives the default, as on Android. */
    internal inline fun <reified T> typed(key: String?): T? = get(key) as? T

    fun putString(key: String?, value: String?) { map[key ?: return] = value }
    fun putInt(key: String?, value: Int) { map[key ?: return] = value }
    fun putLong(key: String?, value: Long) { map[key ?: return] = value }
    fun putDouble(key: String?, value: Double) { map[key ?: return] = value }
    fun putBoolean(key: String?, value: Boolean) { map[key ?: return] = value }
    fun putStringArray(key: String?, value: Array<String>?) { map[key ?: return] = value }
    fun putIntArray(key: String?, value: IntArray?) { map[key ?: return] = value }
    fun putLongArray(key: String?, value: LongArray?) { map[key ?: return] = value }

    fun getString(key: String?): String? = typed(key)
    fun getString(key: String?, defaultValue: String): String = typed(key) ?: defaultValue
    fun getInt(key: String?): Int = getInt(key, 0)
    fun getInt(key: String?, defaultValue: Int): Int = typed(key) ?: defaultValue
    fun getLong(key: String?): Long = getLong(key, 0L)
    fun getLong(key: String?, defaultValue: Long): Long = typed(key) ?: defaultValue
    fun getDouble(key: String?): Double = getDouble(key, 0.0)
    fun getDouble(key: String?, defaultValue: Double): Double = typed(key) ?: defaultValue
    fun getBoolean(key: String?): Boolean = getBoolean(key, false)
    fun getBoolean(key: String?, defaultValue: Boolean): Boolean = typed(key) ?: defaultValue
    @Suppress("UNCHECKED_CAST")
    fun getStringArray(key: String?): Array<String>? = get(key) as? Array<String>
    fun getIntArray(key: String?): IntArray? = typed(key)
    fun getLongArray(key: String?): LongArray? = typed(key)
}

class Bundle() : BaseBundle(), Parcelable {
    constructor(capacity: Int) : this()
    constructor(b: Bundle?) : this() { b?.let { map.putAll(it.map) } }

    fun putAll(bundle: Bundle) { map.putAll(bundle.map) }
    fun deepCopy(): Bundle = Bundle(this)

    fun putFloat(key: String?, value: Float) { map[key ?: return] = value }
    fun putShort(key: String?, value: Short) { map[key ?: return] = value }
    fun putByte(key: String?, value: Byte) { map[key ?: return] = value }
    fun putChar(key: String?, value: Char) { map[key ?: return] = value }
    fun putCharSequence(key: String?, value: CharSequence?) { map[key ?: return] = value }
    fun putBundle(key: String?, value: Bundle?) { map[key ?: return] = value }
    fun putBinder(key: String?, value: IBinder?) { map[key ?: return] = value }
    fun putParcelable(key: String?, value: Parcelable?) { map[key ?: return] = value }
    fun putParcelableArrayList(key: String?, value: ArrayList<out Parcelable>?) { map[key ?: return] = value }
    fun putStringArrayList(key: String?, value: ArrayList<String>?) { map[key ?: return] = value }
    fun putIntegerArrayList(key: String?, value: ArrayList<Int>?) { map[key ?: return] = value }
    fun putByteArray(key: String?, value: ByteArray?) { map[key ?: return] = value }
    fun putFloatArray(key: String?, value: FloatArray?) { map[key ?: return] = value }

    fun getFloat(key: String?): Float = getFloat(key, 0f)
    fun getFloat(key: String?, defaultValue: Float): Float = typed(key) ?: defaultValue
    fun getShort(key: String?): Short = typed(key) ?: 0
    fun getByte(key: String?): Byte = typed(key) ?: 0
    fun getCharSequence(key: String?): CharSequence? = typed(key)
    fun getCharSequence(key: String?, defaultValue: CharSequence): CharSequence = typed(key) ?: defaultValue
    fun getBundle(key: String?): Bundle? = typed(key)
    fun getBinder(key: String?): IBinder? = typed(key)
    fun getByteArray(key: String?): ByteArray? = typed(key)
    fun getFloatArray(key: String?): FloatArray? = typed(key)

    @Suppress("UNCHECKED_CAST")
    fun <T : Parcelable> getParcelable(key: String?): T? = get(key) as T?

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> getParcelable(key: String?, clazz: Class<T>): T? = get(key) as T?

    @Suppress("UNCHECKED_CAST")
    fun <T : Parcelable> getParcelableArrayList(key: String?): ArrayList<T>? = get(key) as? ArrayList<T>

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> getParcelableArrayList(key: String?, clazz: Class<out T>): ArrayList<T>? = get(key) as? ArrayList<T>

    @Suppress("UNCHECKED_CAST")
    fun getStringArrayList(key: String?): ArrayList<String>? = get(key) as? ArrayList<String>

    @Suppress("UNCHECKED_CAST")
    fun getIntegerArrayList(key: String?): ArrayList<Int>? = get(key) as? ArrayList<Int>

    override fun toString(): String = "Bundle[$map]"

    companion object {
        val EMPTY: Bundle = Bundle()
    }
}

interface IBinder {
    fun pingBinder(): Boolean = true
    val isBinderAlive: Boolean get() = true
}

open class Binder : IBinder {
    companion object {
        fun getCallingPid(): Int = Process.myPid()
        fun getCallingUid(): Int = Process.myUid()
        inline fun <T> withCleanCallingIdentity(action: () -> T): T = action()
    }
}

interface IInterface {
    fun asBinder(): IBinder
}

open class RemoteException(message: String? = null) : Exception(message)
class DeadObjectException(message: String? = null) : RemoteException(message)
