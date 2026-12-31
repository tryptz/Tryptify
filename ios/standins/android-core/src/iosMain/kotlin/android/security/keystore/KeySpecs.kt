package android.security.keystore

import java.security.spec.AlgorithmParameterSpec
import tf.tryptify.jvm.VaultKeySpec

object KeyProperties {
    const val KEY_ALGORITHM_AES = "AES"
    const val PURPOSE_ENCRYPT = 1
    const val PURPOSE_DECRYPT = 2
    const val BLOCK_MODE_GCM = "GCM"
    const val BLOCK_MODE_CBC = "CBC"
    const val ENCRYPTION_PADDING_NONE = "NoPadding"
    const val ENCRYPTION_PADDING_PKCS7 = "PKCS7Padding"
}

/** The key to make: its name and its size. The Keychain, where it goes, sets no limits on its use. */
class KeyGenParameterSpec private constructor(val keystoreAlias: String, val purposes: Int, val keySize: Int) :
    AlgorithmParameterSpec, VaultKeySpec {
    override val alias: String get() = keystoreAlias
    override val bits: Int get() = keySize

    class Builder(private val keystoreAlias: String, private val purposes: Int) {
        private var size = 256
        fun setBlockModes(vararg blockModes: String): Builder = this
        fun setEncryptionPaddings(vararg paddings: String): Builder = this
        fun setRandomizedEncryptionRequired(required: Boolean): Builder = this
        fun setUserAuthenticationRequired(required: Boolean): Builder = this
        fun setKeySize(keySize: Int): Builder = apply { size = keySize }
        fun build(): KeyGenParameterSpec = KeyGenParameterSpec(keystoreAlias, purposes, size)
    }
}
