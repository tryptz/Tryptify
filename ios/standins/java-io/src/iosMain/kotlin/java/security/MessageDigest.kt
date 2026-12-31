package java.security

import java.nio.ByteBuffer
import java.nio.checkBounds
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_MD5_CTX
import platform.CoreCrypto.CC_MD5_Final
import platform.CoreCrypto.CC_MD5_Init
import platform.CoreCrypto.CC_MD5_Update
import platform.CoreCrypto.CC_SHA1_CTX
import platform.CoreCrypto.CC_SHA1_Final
import platform.CoreCrypto.CC_SHA1_Init
import platform.CoreCrypto.CC_SHA1_Update
import platform.CoreCrypto.CC_SHA256_CTX
import platform.CoreCrypto.CC_SHA256_Final
import platform.CoreCrypto.CC_SHA256_Init
import platform.CoreCrypto.CC_SHA256_Update
import platform.CoreCrypto.CC_SHA384_Final
import platform.CoreCrypto.CC_SHA384_Init
import platform.CoreCrypto.CC_SHA512_CTX
import platform.CoreCrypto.CC_SHA512_Final
import platform.CoreCrypto.CC_SHA512_Init
import platform.CoreCrypto.CC_SHA512_Update

/** CommonCrypto's digests. The state is in a Kotlin array, so there is nothing to free. */
class MessageDigest private constructor(val algorithm: String, private val kind: Kind) {
    private enum class Kind(val size: Int) { MD5(16), SHA1(20), SHA256(32), SHA384(48), SHA512(64) }

    /** Room for the largest state there is (SHA-512's, 208 bytes), aligned as it asks. */
    private val state = LongArray(32)

    init { reset() }

    val digestLength: Int get() = kind.size
    fun getDigestLength(): Int = kind.size

    fun reset() {
        state.usePinned {
            val p = it.addressOf(0)
            when (kind) {
                Kind.MD5 -> CC_MD5_Init(p.reinterpret<CC_MD5_CTX>())
                Kind.SHA1 -> CC_SHA1_Init(p.reinterpret<CC_SHA1_CTX>())
                Kind.SHA256 -> CC_SHA256_Init(p.reinterpret<CC_SHA256_CTX>())
                Kind.SHA384 -> CC_SHA384_Init(p.reinterpret<CC_SHA512_CTX>())
                Kind.SHA512 -> CC_SHA512_Init(p.reinterpret<CC_SHA512_CTX>())
            }
        }
    }

    private fun update(from: CPointer<ByteVar>, length: Int) {
        state.usePinned {
            val p = it.addressOf(0)
            when (kind) {
                Kind.MD5 -> CC_MD5_Update(p.reinterpret<CC_MD5_CTX>(), from, length.convert())
                Kind.SHA1 -> CC_SHA1_Update(p.reinterpret<CC_SHA1_CTX>(), from, length.convert())
                Kind.SHA256 -> CC_SHA256_Update(p.reinterpret<CC_SHA256_CTX>(), from, length.convert())
                Kind.SHA384, Kind.SHA512 -> CC_SHA512_Update(p.reinterpret<CC_SHA512_CTX>(), from, length.convert())
            }
        }
    }

    fun update(input: Byte) = update(byteArrayOf(input), 0, 1)
    fun update(input: ByteArray) = update(input, 0, input.size)
    fun update(input: ByteArray, offset: Int, len: Int) {
        checkBounds(offset, len, input.size)
        if (len > 0) input.usePinned { update(it.addressOf(offset), len) }
    }
    fun update(input: ByteBuffer) {
        val n = input.remaining()
        if (n > 0) update((input.base + input.position())!!, n)
        input.position(input.limit())
    }

    /** The digest of all that was given, and a fresh start. */
    fun digest(): ByteArray {
        val out = ByteArray(kind.size)
        state.usePinned { s ->
            val p = s.addressOf(0)
            out.usePinned {
                val to = it.addressOf(0).reinterpret<kotlinx.cinterop.UByteVar>()
                when (kind) {
                    Kind.MD5 -> CC_MD5_Final(to, p.reinterpret<CC_MD5_CTX>())
                    Kind.SHA1 -> CC_SHA1_Final(to, p.reinterpret<CC_SHA1_CTX>())
                    Kind.SHA256 -> CC_SHA256_Final(to, p.reinterpret<CC_SHA256_CTX>())
                    Kind.SHA384 -> CC_SHA384_Final(to, p.reinterpret<CC_SHA512_CTX>())
                    Kind.SHA512 -> CC_SHA512_Final(to, p.reinterpret<CC_SHA512_CTX>())
                }
            }
        }
        reset()
        return out
    }
    fun digest(input: ByteArray): ByteArray { update(input); return digest() }

    override fun toString(): String = "$algorithm Message Digest"

    companion object {
        fun getInstance(algorithm: String): MessageDigest {
            val kind = when (algorithm.uppercase()) {
                "MD5" -> Kind.MD5
                "SHA-1", "SHA1", "SHA" -> Kind.SHA1
                "SHA-256", "SHA256" -> Kind.SHA256
                "SHA-384", "SHA384" -> Kind.SHA384
                "SHA-512", "SHA512" -> Kind.SHA512
                else -> throw NoSuchAlgorithmException("$algorithm MessageDigest not available")
            }
            return MessageDigest(algorithm, kind)
        }

        /** Takes as long whatever the difference is. */
        fun isEqual(a: ByteArray?, b: ByteArray?): Boolean {
            if (a === b) return true
            if (a == null || b == null || a.size != b.size) return false
            var difference = 0
            for (i in a.indices) difference = difference or (a[i].toInt() xor b[i].toInt())
            return difference == 0
        }
    }
}
