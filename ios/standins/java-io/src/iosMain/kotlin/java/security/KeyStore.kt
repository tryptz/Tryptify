package java.security

import java.io.InputStream
import javax.crypto.KeychainKey
import tf.tryptify.jvm.SecretKeyVault
import tf.tryptify.jvm.SecretKeys

/** "AndroidKeyStore": the app's keys in iOS's keychain, on this phone only and in no backup. */
class KeyStore private constructor(val type: String) {
    private var loaded = false

    fun load(stream: InputStream?, password: CharArray?) {
        if (stream != null) throw java.io.IOException("a keystore from a file is not supported")
        loaded = true
    }
    fun load(param: Any?) = load(null, null)

    private fun vault(): SecretKeyVault {
        if (!loaded) throw KeyStoreException("Uninitialized keystore")
        return SecretKeys.vault ?: throw KeyStoreException("this app keeps no keys: no vault was set at start")
    }

    fun getKey(alias: String, password: CharArray?): Key? = vault().get(alias)?.let { KeychainKey("AES", it) }
    fun containsAlias(alias: String): Boolean = vault().get(alias) != null
    fun deleteEntry(alias: String) = vault().delete(alias)

    companion object {
        fun getInstance(type: String): KeyStore {
            if (type != "AndroidKeyStore") throw KeyStoreException("$type not found")
            return KeyStore(type)
        }
        fun getDefaultType(): String = "AndroidKeyStore"
    }
}
