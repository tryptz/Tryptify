package javax.crypto

import java.security.InvalidKeyException
import java.security.Key
import java.security.NoSuchAlgorithmException
import java.security.NoSuchProviderException
import java.security.ProviderException
import java.security.SecureRandom
import java.security.spec.AlgorithmParameterSpec
import java.security.spec.InvalidKeySpecException
import java.security.spec.KeySpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.CCKeyDerivationPBKDF
import platform.CoreCrypto.kCCHmacAlgMD5
import platform.CoreCrypto.kCCHmacAlgSHA1
import platform.CoreCrypto.kCCHmacAlgSHA256
import platform.CoreCrypto.kCCHmacAlgSHA384
import platform.CoreCrypto.kCCHmacAlgSHA512
import platform.CoreCrypto.kCCPBKDF2
import platform.CoreCrypto.kCCPRFHmacAlgSHA1
import platform.CoreCrypto.kCCPRFHmacAlgSHA256
import platform.CoreCrypto.kCCPRFHmacAlgSHA512
import platform.CoreCrypto.kCCSuccess
import tf.tryptify.jvm.SecretKeys
import tf.tryptify.jvm.VaultKeySpec

class Mac private constructor(val algorithm: String, private val number: UInt, private val size: Int) {
    private var key: ByteArray? = null
    private val data = java.io.ByteArrayOutputStream()

    val macLength: Int get() = size
    fun init(key: Key) {
        this.key = key.material() ?: throw InvalidKeyException("the key cannot be read")
        data.reset()
    }
    fun update(input: Byte) = data.write(input.toInt())
    fun update(input: ByteArray) = data.write(input)
    fun update(input: ByteArray, offset: Int, len: Int) = data.write(input, offset, len)
    fun reset() = data.reset()

    fun doFinal(): ByteArray {
        val k = key ?: throw IllegalStateException("MAC not initialized")
        val bytes = data.toByteArray()
        data.reset()
        val out = ByteArray(size)
        // An empty array has no address; CommonCrypto reads none of the one byte in its place.
        (if (k.isEmpty()) ByteArray(1) else k).usePinned { kp ->
            (if (bytes.isEmpty()) ByteArray(1) else bytes).usePinned { bp ->
                out.usePinned { CCHmac(number.convert(), kp.addressOf(0), k.size.convert(), bp.addressOf(0), bytes.size.convert(), it.addressOf(0)) }
            }
        }
        return out
    }
    fun doFinal(input: ByteArray): ByteArray { update(input); return doFinal() }

    companion object {
        fun getInstance(algorithm: String): Mac = when (algorithm.uppercase()) {
            "HMACMD5" -> Mac(algorithm, kCCHmacAlgMD5.convert(), 16)
            "HMACSHA1" -> Mac(algorithm, kCCHmacAlgSHA1.convert(), 20)
            "HMACSHA256" -> Mac(algorithm, kCCHmacAlgSHA256.convert(), 32)
            "HMACSHA384" -> Mac(algorithm, kCCHmacAlgSHA384.convert(), 48)
            "HMACSHA512" -> Mac(algorithm, kCCHmacAlgSHA512.convert(), 64)
            else -> throw NoSuchAlgorithmException("Algorithm $algorithm not available")
        }
    }
}

/** A key kept in iOS's keychain. It can be used here but not read, as one in Android's keystore. */
class KeychainKey internal constructor(override val algorithm: String, internal val bytes: ByteArray) : SecretKey {
    override val format: String? get() = null
    override val encoded: ByteArray? get() = null
}

class KeyGenerator private constructor(val algorithm: String, private val inKeystore: Boolean) {
    private var bits = 256
    private var alias: String? = null

    fun init(keysize: Int) = init(keysize, null)
    fun init(keysize: Int, random: SecureRandom?) {
        require(algorithm != "AES" || keysize in setOf(128, 192, 256)) { "Wrong keysize: must be equal to 128, 192 or 256" }
        bits = keysize
    }
    fun init(params: AlgorithmParameterSpec) = init(params, null)
    fun init(params: AlgorithmParameterSpec, random: SecureRandom?) {
        val spec = params as? VaultKeySpec
            ?: throw java.security.InvalidAlgorithmParameterException("the parameters name no key of the keystore")
        alias = spec.alias
        if (spec.bits > 0) init(spec.bits)
    }

    fun generateKey(): SecretKey {
        if (!inKeystore) return SecretKeySpec(SecureRandom().generateSeed(bits / 8), algorithm)
        val name = alias ?: throw IllegalStateException("Not initialized")
        val vault = SecretKeys.vault ?: throw ProviderException("this app keeps no keys: no vault was set at start")
        return KeychainKey(algorithm, vault.create(name, bits))
    }

    companion object {
        fun getInstance(algorithm: String): KeyGenerator = KeyGenerator(known(algorithm), false)
        fun getInstance(algorithm: String, provider: String): KeyGenerator {
            if (provider != "AndroidKeyStore") throw NoSuchProviderException("no such provider: $provider")
            return KeyGenerator(known(algorithm), true)
        }
        private fun known(algorithm: String): String {
            val name = algorithm.uppercase()
            if (name != "AES" && !name.startsWith("HMACSHA")) throw NoSuchAlgorithmException("$algorithm KeyGenerator not available")
            return if (name == "AES") name else algorithm
        }
    }
}

class SecretKeyFactory private constructor(val algorithm: String, private val prf: UInt) {
    fun generateSecret(spec: KeySpec): SecretKey {
        val pbe = spec as? PBEKeySpec ?: throw InvalidKeySpecException("Invalid key spec")
        val salt = pbe.salt?.takeIf { it.isNotEmpty() } ?: throw InvalidKeySpecException("Salt not found")
        if (pbe.iterationCount <= 0 || pbe.keyLength <= 0) throw InvalidKeySpecException("Invalid iteration count or key length")
        val password = pbe.password.concatToString()
        val out = ByteArray(pbe.keyLength / 8)
        val code = out.usePinned { o ->
            salt.usePinned { s ->
                CCKeyDerivationPBKDF(
                    kCCPBKDF2, password, password.encodeToByteArray().size.convert(), s.addressOf(0).reinterpret(), salt.size.convert(),
                    prf.convert(), pbe.iterationCount.convert(), o.addressOf(0).reinterpret(), out.size.convert(),
                )
            }
        }
        if (code != kCCSuccess.toInt()) throw InvalidKeySpecException("the key could not be derived: $code")
        return SecretKeySpec(out, algorithm)
    }

    companion object {
        fun getInstance(algorithm: String): SecretKeyFactory = when (algorithm.uppercase()) {
            "PBKDF2WITHHMACSHA1" -> SecretKeyFactory(algorithm, kCCPRFHmacAlgSHA1.convert())
            "PBKDF2WITHHMACSHA256" -> SecretKeyFactory(algorithm, kCCPRFHmacAlgSHA256.convert())
            "PBKDF2WITHHMACSHA512" -> SecretKeyFactory(algorithm, kCCPRFHmacAlgSHA512.convert())
            else -> throw NoSuchAlgorithmException("$algorithm SecretKeyFactory not available")
        }
    }
}
