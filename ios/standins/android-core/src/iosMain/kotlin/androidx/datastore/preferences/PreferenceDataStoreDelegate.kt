package androidx.datastore.preferences

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import java.io.File
import kotlin.concurrent.AtomicReference
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import okio.Path.Companion.toPath
import tf.tryptify.jvm.FilePaths

/** `val Context.dataStore by preferencesDataStore("name")`: one store a file, for the life of the app. */
fun preferencesDataStore(
    name: String,
    corruptionHandler: ReplaceFileCorruptionHandler<Preferences>? = null,
    produceMigrations: (Context) -> List<DataMigration<Preferences>> = { emptyList() },
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
): ReadOnlyProperty<Context, DataStore<Preferences>> = object : ReadOnlyProperty<Context, DataStore<Preferences>> {
    private val gate = platform.Foundation.NSLock()
    private val made = AtomicReference<DataStore<Preferences>?>(null)

    override fun getValue(thisRef: Context, property: KProperty<*>): DataStore<Preferences> {
        made.value?.let { return it }
        // Two stores on one file would lose each other's changes.
        gate.lock()
        try {
            return made.value ?: run {
                val context = thisRef.applicationContext
                PreferenceDataStoreFactory.createWithPath(corruptionHandler, produceMigrations(context), scope) {
                    FilePaths.real(context.preferencesDataStoreFile(name).absolutePath).toPath()
                }.also { made.value = it }
            }
        } finally {
            gate.unlock()
        }
    }
}

fun Context.preferencesDataStoreFile(name: String): File = File(applicationContext.filesDir, "datastore/$name.preferences_pb")
