package java.security

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

open class GeneralSecurityException(message: String? = null, cause: Throwable? = null) : Exception(message, cause)
class NoSuchAlgorithmException(message: String? = null, cause: Throwable? = null) : GeneralSecurityException(message, cause)
class NoSuchProviderException(message: String? = null) : GeneralSecurityException(message)
open class KeyException(message: String? = null, cause: Throwable? = null) : GeneralSecurityException(message, cause)
open class InvalidKeyException(message: String? = null, cause: Throwable? = null) : KeyException(message, cause)
class InvalidAlgorithmParameterException(message: String? = null, cause: Throwable? = null) : GeneralSecurityException(message, cause)
class DigestException(message: String? = null) : GeneralSecurityException(message)
class KeyStoreException(message: String? = null, cause: Throwable? = null) : GeneralSecurityException(message, cause)
class UnrecoverableKeyException(message: String? = null) : GeneralSecurityException(message)
class ProviderException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause)

interface Key {
    val algorithm: String
    val format: String?
    /** Null for a key that may be used but not taken out. */
    val encoded: ByteArray?
}

/** iOS's own source of randomness: it needs no seed and takes none. */
class SecureRandom : java.util.Random(0L) {
    override fun setSeed(seed: Long) {}

    override fun next(bits: Int): Int {
        val b = ByteArray(4)
        nextBytes(b)
        val v = (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8) or ((b[2].toInt() and 0xFF) shl 16) or (b[3].toInt() shl 24)
        return v ushr (32 - bits)
    }

    override fun nextBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val code = bytes.usePinned { SecRandomCopyBytes(kSecRandomDefault, bytes.size.convert(), it.addressOf(0)) }
        if (code != errSecSuccess) throw ProviderException("no random bytes: $code")
    }

    fun generateSeed(numBytes: Int): ByteArray = ByteArray(numBytes).also { nextBytes(it) }
}
