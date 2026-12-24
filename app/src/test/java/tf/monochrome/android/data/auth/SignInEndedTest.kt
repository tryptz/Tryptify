package tf.monochrome.android.data.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInEndedTest {
    private val rule = SignInEnded()

    @Test
    fun `a launch with nobody signed in says nothing`() {
        assertFalse(rule.sessionGone())
    }

    @Test
    fun `a sign-in the server ended is said once`() {
        rule.sessionHeld()
        assertTrue(rule.sessionGone())
        assertFalse(rule.sessionGone())
    }

    @Test
    fun `the listener's own sign-out says nothing, however late the status arrives`() {
        rule.sessionHeld()
        rule.signOutStarted()
        assertFalse(rule.sessionGone())
        rule.signOutFinished()
        assertFalse(rule.sessionGone())
    }

    @Test
    fun `signing in again after either is watched again`() {
        rule.sessionHeld()
        rule.signOutStarted()
        rule.signOutFinished()
        rule.sessionHeld()
        assertTrue(rule.sessionGone())
        rule.sessionHeld()
        assertTrue(rule.sessionGone())
    }
}
