package tf.tryptify.jvm

import kotlin.concurrent.Volatile

/**
 * The keys behind java.security.KeyStore's "AndroidKeyStore". android-core
 * puts a vault here at start that keeps them in the iPhone's Keychain.
 */
interface SecretKeyVault {
    /** The key's bytes, or null when there is none by that name. */
    fun get(alias: String): ByteArray?

    /** Makes a new key, replacing one of the same name, and keeps it. */
    fun create(alias: String, bits: Int): ByteArray

    fun delete(alias: String)
}

object SecretKeys {
    @Volatile
    var vault: SecretKeyVault? = null
}

/** What android.security.keystore.KeyGenParameterSpec says to KeyGenerator. */
interface VaultKeySpec {
    val alias: String
    val bits: Int
}
