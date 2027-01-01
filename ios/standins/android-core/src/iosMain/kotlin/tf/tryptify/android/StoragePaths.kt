package tf.tryptify.android

import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSLock
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSUUID
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.posix.QOS_CLASS_UTILITY
import tf.tryptify.jvm.FilePaths
import kotlin.concurrent.Volatile

/**
 * The names the app's code has for places, and where they are on this iPhone.
 *
 * On Android a picked folder is a document id ("primary:Music", or
 * "1A2B-3C4D:Songs" on a card), which the app turns into a path
 * ("/storage/emulated/0/Music", "/storage/1A2B-3C4D/Songs") and keeps. Here:
 *
 *   /storage/emulated/0        the app's Documents folder (seen in Files)
 *   /storage/XXXX-XXXX/<name>  a folder or file picked in Files; iOS lets the
 *                              app back in by a bookmark, kept with the id
 *
 *   /data/user/0/<app>         the app's own files and, under cache, its cache
 *
 * An update gives the app's container a new number, so the app is never told
 * a real path of its own: it stores them (a cover, a font, a chosen HRTF),
 * and looks for them later by comparing the text. A real one that got into
 * the store all the same is found again in today's container.
 */
object StoragePaths {
    const val PRIMARY = "/storage/emulated/0"
    const val DATA = "/data/user/0/tf.monotrypt.android"
    const val CACHE = "$DATA/cache"

    val documents: String by lazy { folder(NSDocumentDirectory) }
    val applicationSupport: String by lazy { folder(NSApplicationSupportDirectory) }

    /** A folder of the app's own in there: "Clear cache" deletes the whole of it, and iOS keeps things beside it. */
    val caches: String by lazy { folder(NSCachesDirectory) + "/app" }

    /** A place picked in Files. [real] is null while iOS does not let the app in. */
    class Place(
        val volume: String,
        val name: String,
        val isFolder: Boolean,
        val bookmark: NSData?,
        val real: String?,
        /** The links the app asked to keep ([android.content.ContentResolver.takePersistableUriPermission]). */
        val kept: Set<String>,
    ) {
        val virtual: String get() = "/storage/$volume/$name"
        internal fun with(kept: Set<String>) = Place(volume, name, isFolder, bookmark, real, kept)
    }

    private val lock = NSLock()

    @Volatile
    private var places: Map<String, Place> = emptyMap()

    @Volatile
    private var installed = false

    private const val STORE = "tf.tryptify.places"
    private const val CONTAINERS = "/Containers/Data/Application/"

    /** This run's container, as ".../Application/<number>"; empty on a host with none (a test). */
    private val container: String by lazy { containerOf(documents) ?: "" }

    /** Before the app's own code runs: every path goes through here from now on. */
    fun install() {
        lock.lock()
        try {
            if (installed) return
            installed = true
            places = load()
            if (renewed) save()
        } finally {
            lock.unlock()
        }
        // Where Android keeps music and downloads; made so that Files shows them from the first start.
        for (name in listOf("Music", "Download")) {
            NSFileManager.defaultManager.createDirectoryAtPath("$documents/$name", true, null, null)
        }
        FilePaths.translate = ::real
    }

    /** Where [path] is today. Its own self for a path that is not one of the names above. */
    fun real(path: String): String = translate(path, documents, container, applicationSupport, caches) { places[it]?.let { p -> p.name to p.real } }

    /** [real]'s rules, on given places, for tests. */
    internal inline fun translate(
        path: String, documents: String, container: String, support: String, caches: String, place: (String) -> Pair<String, String?>?,
    ): String {
        if (path.startsWith(CACHE) && (path.length == CACHE.length || path[CACHE.length] == '/')) return caches + path.substring(CACHE.length)
        if (path.startsWith(DATA) && (path.length == DATA.length || path[DATA.length] == '/')) return support + path.substring(DATA.length)
        if (path.startsWith("/storage/")) {
            if (path.startsWith(PRIMARY) && (path.length == PRIMARY.length || path[PRIMARY.length] == '/')) {
                return documents + path.substring(PRIMARY.length)
            }
            val volume = path.substring(9).substringBefore('/')
            val (name, real) = place(volume) ?: return path
            if (real == null) return path
            val rest = path.substring(9 + volume.length)
            if (rest == "/$name") return real
            return if (rest.startsWith("/$name/")) real + rest.substring(name.length + 1) else path
        }
        if (container.isNotEmpty() && !path.startsWith(container)) {
            val old = containerOf(path) ?: return path
            return container + path.substring(old.length)
        }
        return path
    }

    /** ".../Containers/Data/Application/<number>" of a path in an app's container. */
    internal fun containerOf(path: String): String? {
        val at = path.indexOf(CONTAINERS)
        if (at < 0) return null
        val end = path.indexOf('/', at + CONTAINERS.length)
        return if (end < 0) path else path.substring(0, end)
    }

    /** The app's name for a real path: "/storage/..." for Documents and picked places, itself for the rest. */
    fun virtual(realPath: String): String {
        val path = plain(realPath)
        under(path, plain(documents))?.let { return PRIMARY + it }
        for (place in places.values) {
            val real = place.real ?: continue
            under(path, plain(real))?.let { return place.virtual + it }
        }
        return realPath
    }

    /** The app's name for a real path of its own files, for one that C++ hands back. */
    fun ownName(realPath: String): String {
        val path = plain(realPath)
        under(path, plain(caches))?.let { return CACHE + it }
        under(path, plain(applicationSupport))?.let { return DATA + it }
        return realPath
    }

    /** /private/var and /var are one place. */
    private fun plain(path: String) = path.removePrefix("/private").trimEnd('/').ifEmpty { "/" }

    private fun under(path: String, root: String): String? = when {
        path == root -> ""
        path.startsWith("$root/") -> path.substring(root.length)
        else -> null
    }

    /** "primary:Music/a.flac" for "/storage/emulated/0/Music/a.flac"; null for a path that is no document. */
    fun documentId(virtualPath: String): String? {
        val path = virtualPath.trimEnd('/')
        if (path == PRIMARY) return "primary:"
        if (path.startsWith("$PRIMARY/")) return "primary:" + path.substring(PRIMARY.length + 1)
        if (!path.startsWith("/storage/")) return null
        val rest = path.substring(9)
        val volume = rest.substringBefore('/')
        return if (volume.isEmpty() || '/' !in rest) null else volume + ":" + rest.substringAfter('/')
    }

    /** The path of a document id, the reverse of [documentId]. */
    fun pathOf(documentId: String): String {
        val volume = documentId.substringBefore(':')
        val rest = documentId.substringAfter(':', "").trim('/')
        val root = if (volume == "primary") PRIMARY else "/storage/$volume"
        return if (rest.isEmpty()) root else "$root/$rest"
    }

    /** Whether the volume of [virtualPath] can be reached now, as Android says a card is in or out. */
    fun isMounted(virtualPath: String): Boolean {
        if (virtualPath == PRIMARY || virtualPath.startsWith("$PRIMARY/")) return true
        if (!virtualPath.startsWith("/storage/")) return true
        return places[virtualPath.substring(9).substringBefore('/')]?.real != null
    }

    /**
     * Takes in what the listener picked, and gives the app's name for it. The
     * way in stays open while the app runs. A folder is remembered at once; a
     * file only when the app asks to keep it ([keep]).
     */
    fun adopt(url: NSURL, isFolder: Boolean): String {
        url.startAccessingSecurityScopedResource()
        val path = url.path ?: return ""
        val known = virtual(path)
        if (known != path) return known
        val name = url.lastPathComponent ?: "file"
        lock.lock()
        try {
            val place = Place(newVolume(), name, isFolder, bookmarkOf(url), path, emptySet())
            places = places + (place.volume to place)
            if (isFolder) save()
            return place.virtual
        } finally {
            lock.unlock()
        }
    }

    /** [uri] (the app's link to a picked place at [virtualPath]) must work after a restart. False: it cannot. */
    fun keep(uri: String, virtualPath: String): Boolean = change(virtualPath) { it.with(it.kept + uri) }

    fun letGo(uri: String, virtualPath: String) {
        change(virtualPath) { it.with(it.kept - uri) }
    }

    /** Every link kept for a picked place. */
    fun kept(): Set<String> = places.values.flatMapTo(LinkedHashSet()) { it.kept }

    private fun change(virtualPath: String, to: (Place) -> Place): Boolean {
        if (virtualPath == PRIMARY || virtualPath.startsWith("$PRIMARY/")) return true
        if (!virtualPath.startsWith("/storage/")) return false
        lock.lock()
        try {
            val volume = virtualPath.substring(9).substringBefore('/')
            val place = places[volume] ?: return false
            places = places + (volume to to(place))
            save()
            return true
        } finally {
            lock.unlock()
        }
    }

    private fun newVolume(): String {
        while (true) {
            val id = NSUUID().UUIDString.take(8)
            val volume = id.take(4) + "-" + id.drop(4)
            if (volume !in places) return volume
        }
    }

    private fun bookmarkOf(url: NSURL): NSData? = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        url.bookmarkDataWithOptions(0u, null, null, error.ptr)
    }

    private fun save() {
        val rows = places.values.filter { it.bookmark != null && (it.isFolder || it.kept.isNotEmpty()) }.map {
            mapOf<Any?, Any?>(
                "volume" to it.volume, "name" to it.name, "folder" to it.isFolder,
                "bookmark" to it.bookmark, "kept" to it.kept.toList(),
            )
        }
        NSUserDefaults.standardUserDefaults.setObject(rows, STORE)
    }

    private fun load(): Map<String, Place> {
        val rows = NSUserDefaults.standardUserDefaults.arrayForKey(STORE) ?: return emptyMap()
        val out = LinkedHashMap<String, Place>()
        for (row in rows) {
            val map = row as? Map<*, *> ?: continue
            val volume = map["volume"] as? String ?: continue
            val name = map["name"] as? String ?: continue
            val bookmark = map["bookmark"] as? NSData ?: continue
            val kept = (map["kept"] as? List<*>).orEmpty().filterIsInstance<String>().toSet()
            val folder = map["folder"] as? Boolean ?: true
            // Not found just now (iCloud away, the folder moved): the place
            // keeps its name, and its songs count as offline, not deleted,
            // until lookAgain finds it.
            out[volume] = find(Place(volume, name, folder, bookmark, null, kept))
        }
        return out
    }

    /** A bookmark iOS called old was made anew: to be saved. */
    private var renewed = false

    /** [place] where iOS says it is now, its way in opened; as it was when iOS cannot say. Under the lock. */
    private fun find(place: Place): Place = memScoped {
        val bookmark = place.bookmark ?: return place
        val stale = alloc<BooleanVar>()
        val error = alloc<ObjCObjectVar<NSError?>>()
        val url = NSURL.URLByResolvingBookmarkData(bookmark, 0u, null, stale.ptr, error.ptr) ?: return place
        url.startAccessingSecurityScopedResource()
        val fresh = if (stale.value) bookmarkOf(url) else null
        if (fresh != null) renewed = true
        Place(place.volume, place.name, place.isFolder, fresh ?: bookmark, url.path, place.kept)
    }

    /** A drive plugged in, or iCloud come back, since the app started. iOS may take its time: not on the main thread. */
    internal fun lookAgain() {
        if (places.values.none { it.real == null && it.bookmark != null }) return
        dispatch_async(dispatch_get_global_queue(QOS_CLASS_UTILITY.convert(), 0u)) {
            lock.lock()
            try {
                renewed = false
                places = places.mapValues { (_, place) -> if (place.real == null) find(place) else place }
                if (renewed) save()
            } finally {
                lock.unlock()
            }
        }
    }

    private fun folder(which: ULong): String {
        val path = NSSearchPathForDirectoriesInDomains(which, NSUserDomainMask, true).firstOrNull() as? String ?: "/tmp"
        NSFileManager.defaultManager.createDirectoryAtPath(path, true, null, null)
        return path
    }

    /** A folder under Application Support, made if missing. [backedUp] false: iCloud leaves it out. */
    internal fun appFolder(name: String, backedUp: Boolean = true): String {
        val path = "$applicationSupport/$name"
        NSFileManager.defaultManager.createDirectoryAtPath(path, true, null, null)
        if (!backedUp) {
            NSURL.fileURLWithPath(path, true).setResourceValue(true, NSURLIsExcludedFromBackupKey, null)
        }
        return path
    }
}
