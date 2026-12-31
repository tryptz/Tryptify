package tf.tryptify.net

import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tf.tryptify.android.IosHost

/**
 * iOS stops the app when it is out of sight, and the library's wait for the
 * next refresh stops with it: back after an hour, the app would hold an ended
 * token and give it to Tryptify's servers. So each time the app comes back
 * the wait is reckoned anew from the clock, or the token fetched at once. The
 * session stays signed in meanwhile, which the library's own way
 * (enableLifecycleCallbacks) does not do.
 */
suspend fun refreshOnReturn(auth: Auth) = withContext(Dispatchers.Main) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    IosHost.onForeground {
        scope.launch {
            if (auth.sessionStatus.value is SessionStatus.Authenticated) runCatching { auth.startAutoRefreshForCurrentSession() }
        }
    }
}
