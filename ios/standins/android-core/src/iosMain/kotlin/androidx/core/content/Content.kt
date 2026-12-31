package androidx.core.content

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import java.io.File
import java.util.concurrent.Executor
import tf.tryptify.jvm.*

object ContextCompat {
    const val RECEIVER_VISIBLE_TO_INSTANT_APPS = 1
    const val RECEIVER_EXPORTED = 2
    const val RECEIVER_NOT_EXPORTED = 4

    fun checkSelfPermission(context: Context, permission: String): Int = context.checkSelfPermission(permission)
    fun startForegroundService(context: Context, intent: Intent) { context.startForegroundService(intent) }
    fun getMainExecutor(context: Context): Executor = context.mainExecutor
    fun getColor(context: Context, id: Int): Int = context.getColor(id)
    fun <T : Any> getSystemService(context: Context, serviceClass: Class<T>): T? = context.getSystemService(serviceClass)
    fun startActivity(context: Context, intent: Intent, options: android.os.Bundle?) = context.startActivity(intent, options)
    fun getString(context: Context, resId: Int): String = context.getString(resId)
    fun registerReceiver(context: Context, receiver: BroadcastReceiver?, filter: IntentFilter, flags: Int): Intent? =
        context.registerReceiver(receiver, filter, flags)
}

inline fun <reified T : Any> Context.getSystemService(): T? = getSystemService(T::class.java)

inline fun SharedPreferences.edit(commit: Boolean = false, action: SharedPreferences.Editor.() -> Unit) {
    val editor = edit()
    action(editor)
    if (commit) editor.commit() else editor.apply()
}

/**
 * Links to the app's own files, to give away. The link holds the whole path:
 * nothing outside the app is ever asked to open one on iOS.
 */
open class FileProvider {
    companion object {
        fun getUriForFile(context: Context, authority: String, file: File): Uri =
            Uri.Builder().scheme("content").authority(authority).appendPath("file").appendPath(file.absolutePath).build()

        fun getUriForFile(context: Context, authority: String, file: File, displayName: String): Uri =
            getUriForFile(context, authority, file).buildUpon().appendQueryParameter("displayName", displayName).build()

        internal fun fileOf(uri: Uri): File? {
            val parts = uri.pathSegments
            if (uri.authority?.endsWith(".fileprovider") != true || parts.size != 2 || parts[0] != "file") return null
            return File(parts[1])
        }
    }
}

object IntentCompat {
    fun <T : android.os.Parcelable> getParcelableExtra(intent: Intent, name: String?, clazz: Class<T>): T? =
        name?.let { intent.getParcelableExtra(it, clazz) }
}
