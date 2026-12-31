package javax.crypto.spec

import java.nio.checkBounds
import java.security.spec.AlgorithmParameterSpec
import java.security.spec.KeySpec
import javax.crypto.SecretKey

class IvParameterSpec(iv: ByteArray, offset: Int, len: Int) : AlgorithmParameterSpec {
    constructor(iv: ByteArray) : this(iv, 0, iv.size)
    init { checkBounds(offset, len, iv.size) }
    private val bytes = iv.copyOfRange(offset, offset + len)
    val iv: ByteArray get() = bytes.copyOf()
}

/** [tLen] is the tag's length in bits. */
class GCMParameterSpec(val tLen: Int, src: ByteArray, offset: Int, len: Int) : AlgorithmParameterSpec {
    constructor(tLen: Int, src: ByteArray) : this(tLen, src, 0, src.size)
    init {
        require(tLen >= 0) { "Length argument is negative" }
        checkBounds(offset, len, src.size)
    }
    private val bytes = src.copyOfRange(offset, offset + len)
    val iv: ByteArray get() = bytes.copyOf()
}

class SecretKeySpec(key: ByteArray, offset: Int, len: Int, override val algorithm: String) : SecretKey, KeySpec {
    constructor(key: ByteArray, algorithm: String) : this(key, 0, key.size, algorithm)
    init {
        require(key.isNotEmpty() && len > 0) { "Empty key" }
        checkBounds(offset, len, key.size)
    }
    private val bytes = key.copyOfRange(offset, offset + len)
    override val format: String get() = "RAW"
    override val encoded: ByteArray get() = bytes.copyOf()
    override fun equals(other: Any?): Boolean =
        other is SecretKey && other.algorithm.equals(algorithm, ignoreCase = true) && other.encoded?.contentEquals(bytes) == true
    override fun hashCode(): Int = bytes.contentHashCode() xor algorithm.lowercase().hashCode()
}

class PBEKeySpec(password: CharArray, salt: ByteArray? = null, val iterationCount: Int = 0, val keyLength: Int = 0) : KeySpec {
    private val chars = password.copyOf()
    val password: CharArray get() = chars.copyOf()
    val salt: ByteArray? = salt?.copyOf()
    fun clearPassword() = chars.fill(' ')
}
