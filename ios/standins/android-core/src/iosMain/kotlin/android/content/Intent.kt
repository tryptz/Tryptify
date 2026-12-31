package android.content

import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import tf.tryptify.jvm.*

class ComponentName : Parcelable, Comparable<ComponentName> {
    val packageName: String
    val className: String

    constructor(pkg: String, cls: String) { packageName = pkg; className = cls }
    constructor(pkg: Context, cls: String) { packageName = pkg.packageName; className = cls }
    constructor(pkg: Context, cls: Class<*>) { packageName = pkg.packageName; className = cls.name }

    val shortClassName: String get() = className.removePrefix(packageName)
    fun flattenToString(): String = "$packageName/$className"
    override fun equals(other: Any?): Boolean =
        other is ComponentName && other.packageName == packageName && other.className == className

    override fun hashCode(): Int = packageName.hashCode() + className.hashCode()
    override fun toString(): String = "ComponentInfo{$packageName/$className}"
    override fun compareTo(other: ComponentName): Int = flattenToString().compareTo(other.flattenToString())
}

open class Intent : Parcelable {
    constructor()
    constructor(action: String?) { this.action = action }
    constructor(action: String?, uri: Uri?) { this.action = action; data = uri }
    constructor(packageContext: Context, cls: Class<*>) { component = ComponentName(packageContext, cls) }
    constructor(action: String?, uri: Uri?, packageContext: Context, cls: Class<*>) {
        this.action = action
        data = uri
        component = ComponentName(packageContext, cls)
    }

    constructor(o: Intent) {
        action = o.action
        dataUri = o.dataUri
        mimeType = o.mimeType
        flags = o.flags
        component = o.component
        `package` = o.`package`
        clipData = o.clipData
        names.addAll(o.names)
        o.held?.let { held = Bundle(it) }
    }

    var action: String? = null
    var component: ComponentName? = null
    var `package`: String? = null
    var flags: Int = 0
    var clipData: ClipData? = null

    private var dataUri: Uri? = null
    private var mimeType: String? = null
    private val names = LinkedHashSet<String>()
    private var held: Bundle? = null

    /** Setting one of data and type clears the other, as on Android; [setDataAndType] sets both. */
    var data: Uri?
        get() = dataUri
        set(value) { dataUri = value; mimeType = null }
    var type: String?
        get() = mimeType
        set(value) { mimeType = value; dataUri = null }

    val scheme: String? get() = dataUri?.scheme
    val dataString: String? get() = dataUri?.toString()
    val categories: Set<String>? get() = names.takeIf { it.isNotEmpty() }
    val extras: Bundle? get() = held?.let { Bundle(it) }

    fun setAction(action: String?): Intent = apply { this.action = action }
    fun setData(data: Uri?): Intent = apply { this.data = data }
    fun setType(type: String?): Intent = apply { this.type = type }
    fun setDataAndType(data: Uri?, type: String?): Intent = apply { dataUri = data; mimeType = type }
    fun setComponent(component: ComponentName?): Intent = apply { this.component = component }
    fun setClass(packageContext: Context, cls: Class<*>): Intent = apply { component = ComponentName(packageContext, cls) }
    fun setClassName(packageName: String, className: String): Intent = apply { component = ComponentName(packageName, className) }
    fun setPackage(packageName: String?): Intent = apply { `package` = packageName }
    fun setFlags(flags: Int): Intent = apply { this.flags = flags }
    fun addFlags(flags: Int): Intent = apply { this.flags = this.flags or flags }
    fun removeFlags(flags: Int) { this.flags = this.flags and flags.inv() }
    fun addCategory(category: String): Intent = apply { names += category }
    fun removeCategory(category: String) { names -= category }
    fun hasCategory(category: String): Boolean = category in names
    fun resolveActivity(pm: android.content.pm.PackageManager): ComponentName? = pm.resolveActivity(this)

    fun hasExtra(name: String): Boolean = held?.containsKey(name) == true
    fun removeExtra(name: String) { held?.remove(name) }

    private fun put(name: String, value: Any?): Intent = apply { (held ?: Bundle().also { held = it }).putAny(name, value) }

    fun putExtra(name: String, value: String?): Intent = put(name, value)
    fun putExtra(name: String, value: CharSequence?): Intent = put(name, value)
    fun putExtra(name: String, value: Int): Intent = put(name, value)
    fun putExtra(name: String, value: Long): Intent = put(name, value)
    fun putExtra(name: String, value: Float): Intent = put(name, value)
    fun putExtra(name: String, value: Double): Intent = put(name, value)
    fun putExtra(name: String, value: Boolean): Intent = put(name, value)
    fun putExtra(name: String, value: Parcelable?): Intent = put(name, value)
    fun putExtra(name: String, value: Bundle?): Intent = put(name, value)
    fun putExtra(name: String, value: ByteArray?): Intent = put(name, value)
    fun putExtra(name: String, value: IntArray?): Intent = put(name, value)
    fun putExtra(name: String, value: LongArray?): Intent = put(name, value)
    fun putExtra(name: String, value: FloatArray?): Intent = put(name, value)
    fun putExtra(name: String, value: Array<String>?): Intent = put(name, value)
    fun putExtras(extras: Bundle): Intent = apply { (held ?: Bundle().also { held = it }).putAll(extras) }
    fun putExtras(src: Intent): Intent = apply { src.held?.let { putExtras(it) } }
    fun putStringArrayListExtra(name: String, value: ArrayList<String>?): Intent = put(name, value)
    fun putParcelableArrayListExtra(name: String, value: ArrayList<out Parcelable>?): Intent = put(name, value)
    fun replaceExtras(extras: Bundle?): Intent = apply { held = extras?.let { Bundle(it) } }

    fun getStringExtra(name: String): String? = held?.getString(name)
    fun getCharSequenceExtra(name: String): CharSequence? = held?.getCharSequence(name)
    fun getIntExtra(name: String, defaultValue: Int): Int = held?.getInt(name, defaultValue) ?: defaultValue
    fun getLongExtra(name: String, defaultValue: Long): Long = held?.getLong(name, defaultValue) ?: defaultValue
    fun getFloatExtra(name: String, defaultValue: Float): Float = held?.getFloat(name, defaultValue) ?: defaultValue
    fun getDoubleExtra(name: String, defaultValue: Double): Double = held?.getDouble(name, defaultValue) ?: defaultValue
    fun getBooleanExtra(name: String, defaultValue: Boolean): Boolean = held?.getBoolean(name, defaultValue) ?: defaultValue
    fun getByteArrayExtra(name: String): ByteArray? = held?.getByteArray(name)
    fun getIntArrayExtra(name: String): IntArray? = held?.getIntArray(name)
    fun getStringArrayExtra(name: String): Array<String>? = held?.getStringArray(name)
    fun getStringArrayListExtra(name: String): ArrayList<String>? = held?.getStringArrayList(name)
    fun getBundleExtra(name: String): Bundle? = held?.getBundle(name)

    @Suppress("UNCHECKED_CAST")
    fun <T : Parcelable> getParcelableExtra(name: String): T? = held?.get(name) as T?
    fun <T : Any> getParcelableExtra(name: String, clazz: Class<T>): T? = held?.getParcelable(name, clazz)

    override fun toString(): String = buildString {
        append("Intent {")
        action?.let { append(" act=").append(it) }
        dataUri?.let { append(" dat=").append(it.scheme).append(":...") }
        mimeType?.let { append(" typ=").append(it) }
        component?.let { append(" cmp=").append(it.flattenToString()) }
        append(" }")
    }

    companion object {
        const val ACTION_MAIN = "android.intent.action.MAIN"
        const val ACTION_VIEW = "android.intent.action.VIEW"
        const val ACTION_SEND = "android.intent.action.SEND"
        const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"
        const val ACTION_SENDTO = "android.intent.action.SENDTO"
        const val ACTION_CHOOSER = "android.intent.action.CHOOSER"
        const val ACTION_OPEN_DOCUMENT = "android.intent.action.OPEN_DOCUMENT"
        const val ACTION_OPEN_DOCUMENT_TREE = "android.intent.action.OPEN_DOCUMENT_TREE"
        const val ACTION_CREATE_DOCUMENT = "android.intent.action.CREATE_DOCUMENT"
        const val ACTION_GET_CONTENT = "android.intent.action.GET_CONTENT"
        const val ACTION_PICK = "android.intent.action.PICK"
        const val ACTION_MEDIA_BUTTON = "android.intent.action.MEDIA_BUTTON"
        const val ACTION_SCREEN_ON = "android.intent.action.SCREEN_ON"
        const val ACTION_SCREEN_OFF = "android.intent.action.SCREEN_OFF"

        const val CATEGORY_DEFAULT = "android.intent.category.DEFAULT"
        const val CATEGORY_LAUNCHER = "android.intent.category.LAUNCHER"
        const val CATEGORY_BROWSABLE = "android.intent.category.BROWSABLE"
        const val CATEGORY_OPENABLE = "android.intent.category.OPENABLE"

        const val EXTRA_TEXT = "android.intent.extra.TEXT"
        const val EXTRA_SUBJECT = "android.intent.extra.SUBJECT"
        const val EXTRA_STREAM = "android.intent.extra.STREAM"
        const val EXTRA_TITLE = "android.intent.extra.TITLE"
        const val EXTRA_INTENT = "android.intent.extra.INTENT"
        const val EXTRA_EMAIL = "android.intent.extra.EMAIL"
        const val EXTRA_MIME_TYPES = "android.intent.extra.MIME_TYPES"
        const val EXTRA_KEY_EVENT = "android.intent.extra.KEY_EVENT"

        const val FLAG_GRANT_READ_URI_PERMISSION = 0x00000001
        const val FLAG_GRANT_WRITE_URI_PERMISSION = 0x00000002
        const val FLAG_GRANT_PERSISTABLE_URI_PERMISSION = 0x00000040
        const val FLAG_GRANT_PREFIX_URI_PERMISSION = 0x00000080
        const val FLAG_ACTIVITY_NO_HISTORY = 0x40000000
        const val FLAG_ACTIVITY_SINGLE_TOP = 0x20000000
        const val FLAG_ACTIVITY_NEW_TASK = 0x10000000
        const val FLAG_ACTIVITY_MULTIPLE_TASK = 0x08000000
        const val FLAG_ACTIVITY_CLEAR_TOP = 0x04000000
        const val FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY = 0x00100000
        const val FLAG_ACTIVITY_REORDER_TO_FRONT = 0x00020000
        const val FLAG_ACTIVITY_CLEAR_TASK = 0x00008000

        fun createChooser(target: Intent, title: CharSequence?): Intent = Intent(ACTION_CHOOSER).apply {
            putExtra(EXTRA_INTENT, target)
            if (title != null) putExtra(EXTRA_TITLE, title)
            addFlags(target.flags and (FLAG_GRANT_READ_URI_PERMISSION or FLAG_GRANT_WRITE_URI_PERMISSION))
        }
    }
}

class IntentFilter() : Parcelable {
    constructor(action: String) : this() { addAction(action) }

    private val actions = LinkedHashSet<String>()
    var priority: Int = 0

    fun addAction(action: String) { actions += action }
    fun hasAction(action: String?): Boolean = action in actions
    fun countActions(): Int = actions.size
    fun getAction(index: Int): String = actions.elementAt(index)
    fun addCategory(category: String) = Unit
    fun addDataScheme(scheme: String) = Unit
}
