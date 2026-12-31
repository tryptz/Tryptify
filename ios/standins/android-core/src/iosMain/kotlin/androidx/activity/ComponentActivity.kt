package androidx.activity

import android.app.Activity
import android.content.res.Resources
import android.os.Bundle
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.Launcher
import androidx.activity.result.contract.ActivityResultContract
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import tf.tryptify.android.IosHost

/** The activity the app is, with the lifecycle, the view models and the saved state its screens hang on. */
open class ComponentActivity : Activity(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner,
    HasDefaultViewModelProviderFactory, ActivityResultCaller {

    private val registry = LifecycleRegistry(this)
    private val savedStates = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val viewModelStore: ViewModelStore = ViewModelStore()
    override val savedStateRegistry: SavedStateRegistry get() = savedStates.savedStateRegistry
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory by lazy { SavedStateViewModelFactory() }
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras().also {
            it[SAVED_STATE_REGISTRY_OWNER_KEY] = this
            it[VIEW_MODEL_STORE_OWNER_KEY] = this
        }

    override fun create(savedInstanceState: Bundle?) {
        savedStates.performAttach()
        enableSavedStateHandles()
        // iOS keeps an app's screens in memory or starts it afresh: there is nothing saved to bring back.
        savedStates.performRestore(null)
        super.create(savedInstanceState)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun moveToStarted() {
        super.moveToStarted()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    }

    override fun moveToResumed() {
        super.moveToResumed()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun moveToPaused() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        super.moveToPaused()
    }

    override fun moveToStopped() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.moveToStopped()
    }

    override fun <I, O> registerForActivityResult(contract: ActivityResultContract<I, O>, callback: ActivityResultCallback<O>): ActivityResultLauncher<I> =
        Launcher(contract) { callback.onActivityResult(it) }

    /** Called for each link or file the app is opened with, after onNewIntent. */
    private val newIntents = ArrayList<(android.content.Intent) -> Unit>()
    fun addOnNewIntentListener(listener: (android.content.Intent) -> Unit) { newIntents += listener }
    fun removeOnNewIntentListener(listener: (android.content.Intent) -> Unit) { newIntents -= listener }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        newIntents.toList().forEach { it(intent) }
    }
}

/** Dark or light icons in the status bar. iOS draws no colour of its own behind it. */
class SystemBarStyle private constructor(private val dark: (Resources) -> Boolean) {
    /** The bar lies on something dark. */
    internal fun onDark(resources: Resources) = dark(resources)

    companion object {
        fun auto(
            lightScrim: Int,
            darkScrim: Int,
            detectDarkMode: (Resources) -> Boolean = { it.configuration.isNightModeActive },
        ): SystemBarStyle = SystemBarStyle(detectDarkMode)

        fun dark(scrim: Int): SystemBarStyle = SystemBarStyle { true }
        fun light(scrim: Int, darkScrim: Int): SystemBarStyle = SystemBarStyle { false }
    }
}

/** An iPhone app is always edge to edge: only the icons' colour is left to set. */
fun ComponentActivity.enableEdgeToEdge(
    statusBarStyle: SystemBarStyle = SystemBarStyle.auto(0, 0),
    navigationBarStyle: SystemBarStyle = SystemBarStyle.auto(0, 0),
) {
    IosHost.statusBarDark = !statusBarStyle.onDark(resources)
}
