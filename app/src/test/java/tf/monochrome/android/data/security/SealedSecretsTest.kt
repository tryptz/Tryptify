package tf.monochrome.android.data.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.data.preferences.PreferencesManager
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The sign-ins on the phone are sealed ([SecretBox]): what is written holds
 * no plain token, what was written before still reads, and a value that no
 * longer opens is a sign-out, never a crash. The AES-GCM code here is the
 * phone's own ([AesGcmSecretCipher]); only the key is a software one, since
 * Android's keystore is not on the JVM.
 */
class SealedSecretsTest {

    private fun softwareKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val failures = mutableListOf<String>()
    private fun box(key: SecretKey = softwareKey()) =
        SecretBox(AesGcmSecretCipher { key }) { message, _ -> failures += message }

    private val token = "mfa.discord-token-0123456789abcdef"

    @Test
    fun `a sealed value opens to what was sealed, and holds none of it`() {
        val box = box()
        val stored = box.seal(token)
        assertTrue(stored.startsWith(SecretBox.PREFIX))
        assertFalse(stored.contains(token))
        assertFalse(stored.contains("discord"))
        assertEquals(token, box.open(stored))
        assertTrue(failures.isEmpty())
    }

    @Test
    fun `the same value sealed twice reads differently`() {
        val box = box()
        assertNotEquals(box.seal(token), box.seal(token))
    }

    @Test
    fun `text in any language survives the round trip`() {
        val box = box()
        val server = """{"url":"https://music.example","user":"ゆう","token":"ä€😀"}"""
        assertEquals(server, box.open(box.seal(server)))
    }

    @Test
    fun `a value an older build wrote reads as it is`() {
        val box = box()
        assertEquals(token, box.open(token))
        assertFalse(box.isSealed(token))
        assertNull(box.open(null))
    }

    @Test
    fun `a value sealed with another key reads as signed out`() {
        val stored = box().seal(token)
        assertNull(box().open(stored))
        assertEquals(1, failures.size)
    }

    @Test
    fun `a sealed value changed by one character reads as signed out`() {
        val box = box()
        val stored = box.seal(token)
        // A character in the middle: every one of its six bits is the ciphertext's.
        val at = SecretBox.PREFIX.length + 20
        val changed = stored.substring(0, at) + (if (stored[at] == 'A') 'B' else 'A') + stored.substring(at + 1)
        assertNull(box.open(changed))
        assertNull(box.open(SecretBox.PREFIX))
        assertNull(box.open(SecretBox.PREFIX + "not base64 !"))
    }

    @Test
    fun `a phone that cannot seal keeps the value as written, and says so`() {
        val broken = SecretBox(object : SecretCipher {
            override fun encrypt(plain: ByteArray): ByteArray = throw IllegalStateException("keystore")
            override fun decrypt(sealed: ByteArray): ByteArray = throw IllegalStateException("keystore")
        }) { message, _ -> failures += message }
        assertEquals(token, broken.seal(token))
        assertEquals(token, broken.open(token))
        assertEquals(1, failures.size)
    }

    @Test
    fun `every sign-in in the settings is sealed`() {
        val sealed = PreferencesManager.SEALED_KEYS.map { it.name }.toSet()
        assertFalse("discord_token" in sealed)
        for (name in listOf(
            "subsonic_server", "api_server_passwords",
            "listenbrainz_token", "lastfm_session_key", "lastfm_api_secret",
            "spotify_sync_refresh_token", "spotify_sync_access_token", "spotify_pending_verifier",
        )) {
            assertTrue("$name is not sealed", name in sealed)
        }
    }

    @Test
    fun `no sealed sign-in is synced, since it opens on this phone only`() {
        val synced = PreferencesManager.SETTINGS_SYNC_KEYS.map { it.name }.toSet()
        for (key in PreferencesManager.SEALED_KEYS) {
            assertFalse("${key.name} is synced", key.name in synced)
        }
    }
}
