package kotlinx.coroutines.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.internal.MainDispatcherFactory
import kotlinx.coroutines.swing.Swing

/**
 * `Dispatchers.Main` for this build: Swing's event thread, under the name
 * kotlinx.coroutines looks for on Android.
 *
 * It has to carry that name. kotlinx.coroutines decides it is on Android by
 * finding a class called `android.os.Build`, and this build has one: the
 * stand-in the phone's shared code compiles against (`android/os/Build.kt`).
 * Believing itself on Android, it does not search for a main dispatcher as
 * it does on a desktop; it loads this class by name, and with none
 * `Dispatchers.Main` is "missing" however many dispatcher modules are on
 * the class path. Found on 2026-12-03 when the phone's lyric view, which
 * collects the place in the song through androidx.lifecycle and so through
 * `Dispatchers.Main`, lost its whole composition to "Module with the Main
 * dispatcher is missing" (`DesktopMainDispatcherTest`).
 */
@OptIn(InternalCoroutinesApi::class)
class AndroidDispatcherFactory : MainDispatcherFactory {
    override val loadPriority: Int get() = Int.MAX_VALUE / 2

    override fun createDispatcher(allFactories: List<MainDispatcherFactory>): MainCoroutineDispatcher = Dispatchers.Swing

    override fun hintOnError(): String = "Tryptify for Windows: Dispatchers.Main is Swing's, from kotlinx-coroutines-swing"
}
