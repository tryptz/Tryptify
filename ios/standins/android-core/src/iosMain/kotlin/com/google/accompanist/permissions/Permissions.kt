package com.google.accompanist.permissions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import tf.tryptify.android.Notices
import tf.tryptify.android.Permissions

@RequiresOptIn(message = "Accompanist Permissions is experimental. The API may be changed in the future.")
@Retention(AnnotationRetention.BINARY)
annotation class ExperimentalPermissionsApi

@Stable
sealed interface PermissionStatus {
    object Granted : PermissionStatus
    data class Denied(val shouldShowRationale: Boolean) : PermissionStatus
}

val PermissionStatus.isGranted: Boolean get() = this == PermissionStatus.Granted
val PermissionStatus.shouldShowRationale: Boolean get() = (this as? PermissionStatus.Denied)?.shouldShowRationale ?: false

@ExperimentalPermissionsApi
@Stable
interface PermissionState {
    val permission: String
    val status: PermissionStatus
    fun launchPermissionRequest()
}

@ExperimentalPermissionsApi
@Stable
interface MultiplePermissionsState {
    val permissions: List<PermissionState>
    val revokedPermissions: List<PermissionState>
    val allPermissionsGranted: Boolean
    val shouldShowRationale: Boolean
    fun launchMultiplePermissionRequest()
}

private fun statusOf(permission: String): PermissionStatus =
    if (Permissions.granted(permission)) PermissionStatus.Granted else PermissionStatus.Denied(Permissions.canAskAgain(permission))

@OptIn(ExperimentalPermissionsApi::class)
private class One(override val permission: String, private val answered: (Boolean) -> Unit) : PermissionState {
    override var status: PermissionStatus by mutableStateOf(statusOf(permission))
        private set

    fun look() { status = statusOf(permission) }
    override fun launchPermissionRequest() = Permissions.request(listOf(permission)) {
        look()
        answered(status.isGranted)
    }
}

@OptIn(ExperimentalPermissionsApi::class)
private class Many(override val permissions: List<One>, private val answered: (Map<String, Boolean>) -> Unit) : MultiplePermissionsState {
    override val revokedPermissions: List<PermissionState> get() = permissions.filter { !it.status.isGranted }
    override val allPermissionsGranted: Boolean get() = revokedPermissions.isEmpty()
    override val shouldShowRationale: Boolean get() = permissions.any { it.status.shouldShowRationale }
    fun look() = permissions.forEach { it.look() }
    override fun launchMultiplePermissionRequest() = Permissions.request(permissions.map { it.permission }) {
        look()
        answered(it)
    }
}

@ExperimentalPermissionsApi
@Composable
fun rememberPermissionState(permission: String, onPermissionResult: (Boolean) -> Unit = {}): PermissionState {
    val answered by rememberUpdatedState(onPermissionResult)
    val state = remember(permission) { One(permission) { answered(it) } }
    LookAgain { state.look() }
    return state
}

@ExperimentalPermissionsApi
@Composable
fun rememberMultiplePermissionsState(permissions: List<String>, onPermissionsResult: (Map<String, Boolean>) -> Unit = {}): MultiplePermissionsState {
    val answered by rememberUpdatedState(onPermissionsResult)
    val state = remember(permissions) { Many(permissions.map { One(it) {} }) { answered(it) } }
    LookAgain { state.look() }
    return state
}

/** Back from iOS's Settings a permission may be another. iOS answers late, so the look waits for it. */
@Composable
private fun LookAgain(look: () -> Unit) {
    val run by rememberUpdatedState(look)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) Notices.refresh { run() } }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}
