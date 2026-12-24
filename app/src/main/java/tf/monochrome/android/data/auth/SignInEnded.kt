package tf.monochrome.android.data.auth

/**
 * When a sign-in ended without the listener ending it here: the server refused
 * to renew it, because the account was signed out everywhere from another
 * device or the website. The library then clears the session by itself, and
 * the app has to be told, or it goes on showing the account while every sync
 * is refused (2026-12-23: 39 settings pushes and 9 plays in one evening).
 */
internal class SignInEnded {
    @Volatile private var signedIn = false
    @Volatile private var signingOut = false

    /** A session was read back at launch, made by a sign-in, or renewed. */
    fun sessionHeld() {
        signedIn = true
    }

    /** The listener tapped Sign out: what follows is their doing. */
    fun signOutStarted() {
        signingOut = true
    }

    fun signOutFinished() {
        signedIn = false
        signingOut = false
    }

    /**
     * There is no session now. True once for each sign-in the server ended.
     * A launch with nobody signed in, and the listener's own sign-out, are
     * not that. No network is never reported here: the session is kept then.
     */
    fun sessionGone(): Boolean {
        if (!signedIn || signingOut) return false
        signedIn = false
        return true
    }
}
