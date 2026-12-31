package javax.crypto

import java.nio.checkBounds
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.Key
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import kotlin.native.ref.createCleaner
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCryptorCreateWithMode
import platform.CoreCrypto.CCCryptorFinal
import platform.CoreCrypto.CCCryptorGetOutputLength
import platform.CoreCrypto.CCCryptorRef
import platform.CoreCrypto.CCCryptorRefVar
import platform.CoreCrypto.CCCryptorRelease
import platform.CoreCrypto.CCCryptorUpdate
import platform.CoreCrypto.ccNoPadding
import platform.CoreCrypto.ccPKCS7Padding
import platform.CoreCrypto.kCCAlgorithm3DES
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCAlgorithmBlowfish
import platform.CoreCrypto.kCCAlgorithmDES
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCModeCBC
import platform.CoreCrypto.kCCModeCTR
import platform.CoreCrypto.kCCModeECB
import platform.CoreCrypto.kCCModeOptionCTR_BE
import platform.CoreCrypto.kCCSuccess
import platform.posix.size_tVar

class NoSuchPaddingException(message: String? = null) : GeneralSecurityException(message)
open class BadPaddingException(message: String? = null) : GeneralSecurityException(message)
class AEADBadTagException(message: String? = null) : BadPaddingException(message)
class IllegalBlockSizeException(message: String? = null) : GeneralSecurityException(message)
class ShortBufferException(message: String? = null) : GeneralSecurityException(message)

interface SecretKey : Key

private enum class Algorithm(val names: Set<String>, val number: UInt, val block: Int, val keys: (Int) -> Boolean) {
    AES(setOf("AES", "RIJNDAEL"), kCCAlgorithmAES.convert(), 16, { it == 16 || it == 24 || it == 32 }),
    BLOWFISH(setOf("BLOWFISH"), kCCAlgorithmBlowfish.convert(), 8, { it in 8..56 }),
    DES(setOf("DES"), kCCAlgorithmDES.convert(), 8, { it == 8 }),
    TRIPLE_DES(setOf("DESEDE", "TRIPLEDES"), kCCAlgorithm3DES.convert(), 8, { it == 24 }),
}

private enum class Mode { ECB, CBC, CTR, GCM }

/** One run of CommonCrypto: its reference is released at the end of the run, or when it is dropped. */
private class Run(encrypt: Boolean, algorithm: Algorithm, mode: Mode, padding: Boolean, key: ByteArray, iv: ByteArray?) {
    private var ref: CCCryptorRef? = null

    init {
        memScoped {
            val made = alloc<CCCryptorRefVar>()
            val code = key.usePinned { k ->
                val start = iv?.takeIf { it.isNotEmpty() } ?: ByteArray(16)
                start.usePinned { v ->
                    CCCryptorCreateWithMode(
                        (if (encrypt) kCCEncrypt else kCCDecrypt).convert(),
                        when (mode) { Mode.ECB -> kCCModeECB; Mode.CBC -> kCCModeCBC; else -> kCCModeCTR }.convert(),
                        algorithm.number.convert(),
                        (if (padding) ccPKCS7Padding else ccNoPadding).convert(),
                        if (mode == Mode.ECB) null else v.addressOf(0),
                        k.addressOf(0), key.size.convert(),
                        null, 0.convert(), 0,
                        (if (mode == Mode.CTR) kCCModeOptionCTR_BE else 0u).convert(),
                        made.ptr,
                    )
                }
            }
            if (code != kCCSuccess.toInt()) throw InvalidKeyException("the cipher would not start: $code")
            ref = made.value
        }
    }

    fun update(from: ByteArray, off: Int, len: Int, to: ByteArray, at: Int): Int {
        if (len == 0) return 0
        return memScoped {
            val moved = alloc<size_tVar>()
            // Room is never short by more than nothing to write: an address past the end is not used.
            val space = to.size - at
            val code = from.usePinned { f ->
                if (space == 0) {
                    CCCryptorUpdate(ref, f.addressOf(off), len.convert(), null, 0.convert(), moved.ptr)
                } else {
                    to.usePinned { t -> CCCryptorUpdate(ref, f.addressOf(off), len.convert(), t.addressOf(at), space.convert(), moved.ptr) }
                }
            }
            if (code != kCCSuccess.toInt()) throw ShortBufferException("the output buffer is too short: $code")
            moved.value.toInt()
        }
    }

    fun outputSize(len: Int, final: Boolean): Int = CCCryptorGetOutputLength(ref, len.convert(), final).toInt()

    /** What the padding holds back. */
    fun finish(to: ByteArray, at: Int, encrypt: Boolean): Int = memScoped {
        val moved = alloc<size_tVar>()
        val space = to.size - at
        val code = if (space == 0) CCCryptorFinal(ref, null, 0.convert(), moved.ptr)
        else to.usePinned { CCCryptorFinal(ref, it.addressOf(at), space.convert(), moved.ptr) }
        if (code != kCCSuccess.toInt()) {
            if (encrypt) throw IllegalBlockSizeException("the data is not whole blocks: $code")
            throw BadPaddingException("Given final block not properly padded. Such issues can arise if a bad key is used during decryption.")
        }
        moved.value.toInt()
    }

    fun release() {
        ref?.let { CCCryptorRelease(it) }
        ref = null
    }
}

/**
 * AES, Blowfish, DES and triple DES in ECB, CBC and CTR through CommonCrypto,
 * and AES in GCM ([GcmMessage]). A cipher keeps its key until it is given
 * another; GCM will not seal twice with one IV.
 */
class Cipher private constructor(
    private val transformation: String,
    private val kind: Algorithm,
    private val mode: Mode,
    private val padding: Boolean,
) {
    private var opmode = 0
    private var key = ByteArray(0)
    private var usedIv: ByteArray? = null

    /** What the running one is in, so that it is released when this cipher is dropped halfway. */
    private class Holder { var run: Run? = null }
    private val holder = Holder()
    @Suppress("unused")
    private val cleaner = createCleaner(holder) { it.run?.release() }

    /** Bytes given to the run since it began: without padding they must be whole blocks. */
    private var fed = 0L

    // GCM keeps all it is given: nothing opened may be shown before the tag is checked.
    private var tagSize = 16
    private val waiting = java.io.ByteArrayOutputStream(0)
    private val aad = java.io.ByteArrayOutputStream(0)
    private var spent = false

    val algorithm: String get() = transformation
    val blockSize: Int get() = kind.block

    /**
     * The IV in use, made up at random when none was given. The JDK gives null
     * for a mode without one, by a type Kotlin takes as never null; so this
     * throws where the JDK's caller would have.
     */
    val iv: ByteArray get() = usedIv?.copyOf() ?: throw IllegalStateException("no IV: $transformation")
    fun getIV(): ByteArray? = usedIv?.copyOf()

    fun init(opmode: Int, key: Key) = init(opmode, key, null as AlgorithmParameterSpec?)
    fun init(opmode: Int, key: Key, random: SecureRandom?) = init(opmode, key, null as AlgorithmParameterSpec?)
    fun init(opmode: Int, key: Key, params: AlgorithmParameterSpec?, random: SecureRandom?) = init(opmode, key, params)

    fun init(opmode: Int, key: Key, params: AlgorithmParameterSpec?) {
        if (opmode != ENCRYPT_MODE && opmode != DECRYPT_MODE) throw UnsupportedOperationException("only ENCRYPT_MODE and DECRYPT_MODE")
        val bytes = key.material() ?: throw InvalidKeyException("the key cannot be read")
        if (!kind.keys(bytes.size)) throw InvalidKeyException("Invalid ${kind.name} key length: ${bytes.size} bytes")
        val given = when (params) {
            null -> null
            is IvParameterSpec -> if (mode == Mode.GCM) throw InvalidAlgorithmParameterException("Unsupported parameter: GCM wants a GCMParameterSpec") else params.iv
            is GCMParameterSpec -> {
                if (mode != Mode.GCM) throw InvalidAlgorithmParameterException("Wrong parameter type: IV expected")
                if (params.tLen !in setOf(96, 104, 112, 120, 128)) throw InvalidAlgorithmParameterException("Unsupported TLen value: ${params.tLen}")
                params.iv
            }
            else -> throw InvalidAlgorithmParameterException("Unsupported parameter")
        }
        val size = if (mode == Mode.GCM) 12 else kind.block
        when {
            mode == Mode.ECB -> if (given != null) throw InvalidAlgorithmParameterException("ECB mode cannot use IV")
            given == null -> if (opmode == DECRYPT_MODE) throw InvalidKeyException("Parameters missing")
            mode == Mode.GCM -> if (given.isEmpty()) throw InvalidAlgorithmParameterException("IV must not be empty")
            given.size != size -> throw InvalidAlgorithmParameterException("Wrong IV length: must be $size bytes long")
        }
        stop()
        this.opmode = opmode
        this.key = bytes
        usedIv = if (mode == Mode.ECB) null else given ?: ByteArray(size).also { SecureRandom().nextBytes(it) }
        tagSize = ((params as? GCMParameterSpec)?.tLen ?: 128) / 8
        waiting.reset()
        aad.reset()
        spent = false
    }

    private fun stop() {
        holder.run?.release()
        holder.run = null
        fed = 0
    }

    private fun running(): Run {
        if (opmode == 0) throw IllegalStateException("Cipher not initialized")
        return holder.run ?: Run(opmode == ENCRYPT_MODE, kind, mode, padding, key, usedIv).also { holder.run = it }
    }

    fun updateAAD(src: ByteArray) = updateAAD(src, 0, src.size)
    fun updateAAD(src: ByteArray, offset: Int, len: Int) {
        if (mode != Mode.GCM) throw IllegalStateException("Cipher is not in an AEAD mode")
        if (waiting.size() > 0) throw IllegalStateException("AAD must be supplied before the data")
        aad.write(src, offset, len)
    }

    fun update(input: ByteArray): ByteArray? = update(input, 0, input.size)
    fun update(input: ByteArray, inputOffset: Int, inputLen: Int): ByteArray? {
        checkBounds(inputOffset, inputLen, input.size)
        if (mode == Mode.GCM) {
            seal { waiting.write(input, inputOffset, inputLen) }
            return null
        }
        val out = ByteArray(running().outputSize(inputLen, false))
        val n = feed(input, inputOffset, inputLen, out, 0)
        return if (n == 0) null else if (n == out.size) out else out.copyOf(n)
    }
    fun update(input: ByteArray, inputOffset: Int, inputLen: Int, output: ByteArray, outputOffset: Int = 0): Int {
        val out = update(input, inputOffset, inputLen) ?: return 0
        return give(out, output, outputOffset)
    }

    private fun feed(input: ByteArray, off: Int, len: Int, out: ByteArray, at: Int): Int {
        fed += len
        return running().update(input, off, len, out, at)
    }

    private inline fun seal(block: () -> Unit) {
        if (opmode == 0) throw IllegalStateException("Cipher not initialized")
        if (spent) throw IllegalStateException("Cannot reuse iv for GCM encryption")
        block()
    }

    private fun give(from: ByteArray, to: ByteArray, at: Int): Int {
        if (to.size - at < from.size) throw ShortBufferException("Output buffer must be (at least) ${from.size} bytes long")
        from.copyInto(to, at)
        return from.size
    }

    fun doFinal(): ByteArray = doFinal(ByteArray(0), 0, 0)
    fun doFinal(input: ByteArray): ByteArray = doFinal(input, 0, input.size)
    fun doFinal(input: ByteArray, inputOffset: Int, inputLen: Int): ByteArray {
        checkBounds(inputOffset, inputLen, input.size)
        if (mode == Mode.GCM) return finishGcm(input, inputOffset, inputLen)
        val encrypt = opmode == ENCRYPT_MODE
        val run = running()
        try {
            whole(inputLen, encrypt)
            val out = ByteArray(run.outputSize(inputLen, true))
            var n = feed(input, inputOffset, inputLen, out, 0)
            if (padding) n += run.finish(out, n, encrypt)
            return if (n == out.size) out else out.copyOf(n)
        } finally {
            stop()
        }
    }
    fun doFinal(input: ByteArray, inputOffset: Int, inputLen: Int, output: ByteArray, outputOffset: Int = 0): Int {
        checkBounds(inputOffset, inputLen, input.size)
        // Whole blocks without padding come out as many as they went in: straight into place, which may be where they were.
        if (mode != Mode.GCM && !padding && output.size - outputOffset >= inputLen && fed == 0L) {
            try {
                running()
                whole(inputLen, opmode == ENCRYPT_MODE)
                return feed(input, inputOffset, inputLen, output, outputOffset)
            } finally {
                stop()
            }
        }
        return give(doFinal(input, inputOffset, inputLen), output, outputOffset)
    }

    private fun whole(more: Int, encrypt: Boolean) {
        if (mode == Mode.CTR || padding && encrypt) return
        if ((fed + more) % kind.block != 0L) {
            throw IllegalBlockSizeException(
                if (padding) "Input length must be multiple of ${kind.block} when decrypting with padded cipher"
                else "Input length not multiple of ${kind.block} bytes",
            )
        }
    }

    private fun finishGcm(input: ByteArray, off: Int, len: Int): ByteArray {
        var out = ByteArray(0)
        seal {
            val data: ByteArray
            val from: Int
            val size: Int
            if (waiting.size() == 0) {
                data = input; from = off; size = len
            } else {
                waiting.write(input, off, len)
                data = waiting.toByteArray(); from = 0; size = data.size
            }
            val ecb = Run(true, Algorithm.AES, Mode.ECB, false, key, null)
            try {
                val message = GcmMessage({ blocks -> ByteArray(blocks.size).also { ecb.update(blocks, 0, blocks.size, it, 0) } }, usedIv!!, aad.toByteArray())
                if (opmode == ENCRYPT_MODE) {
                    val sealed = message.crypt(data, from, size)
                    out = sealed + message.tag(sealed, 0, sealed.size, tagSize)
                    spent = true
                } else {
                    if (size < tagSize) throw AEADBadTagException("Input data too short to contain an expected tag length of $tagSize bytes")
                    val body = size - tagSize
                    val tag = data.copyOfRange(from + body, from + size)
                    if (!MessageDigest.isEqual(tag, message.tag(data, from, body, tagSize))) throw AEADBadTagException("Tag mismatch")
                    out = message.crypt(data, from, body)
                }
            } finally {
                ecb.release()
                waiting.reset()
                aad.reset()
            }
        }
        return out
    }

    fun getOutputSize(inputLen: Int): Int = when {
        mode == Mode.GCM -> waiting.size() + inputLen + (if (opmode == ENCRYPT_MODE) tagSize else 0)
        padding -> (((fed % kind.block) + inputLen) / kind.block * kind.block + kind.block).toInt()
        else -> ((fed % kind.block) + inputLen).toInt()
    }

    companion object {
        const val ENCRYPT_MODE = 1
        const val DECRYPT_MODE = 2
        const val WRAP_MODE = 3
        const val UNWRAP_MODE = 4

        /** "AES/CBC/PKCS5Padding", or "AES" alone, which is ECB with padding as in the JDK. */
        fun getInstance(transformation: String): Cipher {
            val parts = transformation.split('/').map { it.trim().uppercase() }
            fun none(): Nothing = throw NoSuchAlgorithmException("Cannot find any provider supporting $transformation")
            if (parts.size != 1 && parts.size != 3) none()
            val kind = Algorithm.entries.firstOrNull { parts[0] in it.names } ?: none()
            val mode = if (parts.size == 1) Mode.ECB else Mode.entries.firstOrNull { it.name == parts[1] } ?: none()
            if (mode == Mode.GCM && kind != Algorithm.AES) none()
            val padding = when (parts.getOrElse(2) { "PKCS5PADDING" }) {
                "NOPADDING" -> false
                "PKCS5PADDING", "PKCS7PADDING" -> mode == Mode.ECB || mode == Mode.CBC
                else -> throw NoSuchPaddingException("Padding ${parts[2]} not implemented")
            }
            return Cipher(transformation, kind, mode, padding)
        }
        fun getInstance(transformation: String, provider: String): Cipher = getInstance(transformation)
    }
}

/** The key's bytes for a cipher here: a keystore's key keeps them from anyone who asks by `encoded`. */
internal fun Key.material(): ByteArray? = (this as? KeychainKey)?.bytes ?: encoded
