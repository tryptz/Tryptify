package tf.tryptify.io

import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import tf.tryptify.jvm.SecretKeyVault
import tf.tryptify.jvm.SecretKeys
import tf.tryptify.jvm.VaultKeySpec

class CryptoTest {
    private val message = "Tryptify on an iPhone, sealed.".encodeToByteArray()
    private val aes = SecretKeySpec(ByteArray(16) { it.toByte() }, "AES")
    private val iv = IvParameterSpec(ByteArray(16) { (100 + it).toByte() })

    @Test
    fun digests() {
        val abc = "abc".encodeToByteArray()
        val known = mapOf(
            "MD5" to "900150983cd24fb0d6963f7d28e17f72",
            "SHA-1" to "a9993e364706816aba3e25717850c26c9cd0d89d",
            "SHA-256" to "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            "SHA-384" to "cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7",
            "SHA-512" to "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
        )
        for ((name, want) in known) {
            val digest = MessageDigest.getInstance(name)
            assertEquals(want, digest.digest(abc).hex(), name)
            // Finished is started again, and pieces are the same as the whole.
            digest.update(abc, 0, 1)
            digest.update(abc, 1, 2)
            assertEquals(want, digest.digest().hex(), name)
        }
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", MessageDigest.getInstance("MD5").digest(ByteArray(0)).hex())
    }

    @Test
    fun blockModes() {
        fun check(name: String, spec: AlgorithmParameterSpec?, want: String) {
            val c = Cipher.getInstance(name)
            c.init(Cipher.ENCRYPT_MODE, aes, spec)
            assertEquals(want, c.doFinal(message).hex(), name)
            // The same again: a finished cipher is where it began. In two pieces this time.
            val first = c.update(message, 0, 20) ?: ByteArray(0)
            assertEquals(want, (first + c.doFinal(message, 20, message.size - 20)).hex(), name)
            c.init(Cipher.DECRYPT_MODE, aes, spec)
            assertContentEquals(message, c.doFinal(hex(want)), name)
        }
        check("AES/CBC/PKCS5Padding", iv, "fe246340005e1fa99b233100cc9ba5cd3ea9f27e8cd9acdc482ad8a85cd0e7c3")
        check("AES/ECB/PKCS5Padding", null, "caf7d725cfb6b27d9fd8b3bcc3418888879d931af448075b1275b8b8512f3172")
        check("AES/CTR/NoPadding", iv, "cacd17ecc97588012d687ba8f08ba4f23ce70fa93b0cc0aa4ed0586d04d7")
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, aes, iv)
        assertFailsWith<javax.crypto.IllegalBlockSizeException> { c.doFinal(ByteArray(15)) }
    }

    /** Deezer's stripes: in place, over and over with one cipher. */
    @Test
    fun blowfishInPlace() {
        val key = SecretKeySpec("0123456789abcdef".encodeToByteArray(), "Blowfish")
        val c = Cipher.getInstance("Blowfish/CBC/NoPadding")
        repeat(3) {
            val block = hex("f71350b9d36cbd7573d074777aa4bd3576b7a69cb5e6bdbc2dc4325d8ee3fd41")
            c.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(ByteArray(8) { it.toByte() }))
            assertEquals(32, c.doFinal(block, 0, 32, block, 0))
            assertContentEquals(ByteArray(32) { it.toByte() }, block)
        }
    }

    /** NIST's cases 1, 2, 4 and 5 for GCM. */
    @Test
    fun gcmAgainstItsVectors() {
        fun seal(key: String, iv: String, aad: String, plain: String): String {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(128, hex(iv))
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(hex(key), "AES"), spec)
            if (aad.isNotEmpty()) c.updateAAD(hex(aad))
            val sealed = c.doFinal(hex(plain))
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(hex(key), "AES"), spec)
            if (aad.isNotEmpty()) c.updateAAD(hex(aad))
            assertEquals(plain, c.doFinal(sealed).hex())
            sealed[0] = (sealed[0] + 1).toByte()
            if (aad.isNotEmpty()) c.updateAAD(hex(aad))
            assertFailsWith<AEADBadTagException> { c.doFinal(sealed) }
            sealed[0] = (sealed[0] - 1).toByte()
            return sealed.hex()
        }
        val zero = "0".repeat(32)
        assertEquals("58e2fccefa7e3061367f1d57a4e7455a", seal(zero, "0".repeat(24), "", ""))
        assertEquals("0388dace60b6a392f328c2b971b2fe78ab6e47d42cec13bdf53a67b21257bddf", seal(zero, "0".repeat(24), "", zero))
        val key = "feffe9928665731c6d6a8f9467308308"
        val aad = "feedfacedeadbeeffeedfacedeadbeefabaddad2"
        val plain = "d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a721c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b39"
        assertEquals(
            "42831ec2217774244b7221b784d0d49ce3aa212f2c02a4e035c17e2329aca12e21d514b25466931c7d8f6a5aac84aa051ba30b396a0aac973d58e091" +
                "5bc94fbc3221a5db94fae95ae7121a47",
            seal(key, "cafebabefacedbaddecaf888", aad, plain),
        )
        assertEquals(
            "61353b4c2806934a777ff51fa22a4755699b2a714fcdc6f83766e5f97b6c742373806900e49f24b22b097544d4896b424989b5e1ebac0f07c23f4598" +
                "3612d2e79e3b0785561be14aaca2fccb",
            seal(key, "cafebabefacedbad", aad, plain),
        )
    }

    @Test
    fun gcmMakesItsOwnIvAndUsesItOnce() {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, aes)
        val iv = c.iv
        assertEquals(12, iv.size)
        val sealed = c.doFinal(message)
        assertEquals(message.size + 16, sealed.size)
        assertFailsWith<IllegalStateException> { c.doFinal(message) }
        c.init(Cipher.ENCRYPT_MODE, aes)
        assertFalse(iv.contentEquals(c.iv))
        c.init(Cipher.DECRYPT_MODE, aes, GCMParameterSpec(128, byteArrayOf(12) + iv, 1, 12))
        assertContentEquals(message, c.doFinal(sealed))
        assertFailsWith<AEADBadTagException> { c.doFinal(ByteArray(3)) }
    }

    @Test
    fun macsAndPasswords() {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec("key".encodeToByteArray(), "HmacSHA256"))
        assertEquals(
            "f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8",
            mac.doFinal("The quick brown fox jumps over the lazy dog".encodeToByteArray()).hex(),
        )
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec("password".toCharArray(), "salt".encodeToByteArray(), 4096, 256))
        assertEquals("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a", key.encoded!!.hex())
    }

    /** What data/security/SecretBox.kt does, with a vault in memory. */
    @Test
    fun aKeyInTheKeystoreIsUsedAndNotRead() {
        val kept = HashMap<String, ByteArray>()
        val before = SecretKeys.vault
        SecretKeys.vault = object : SecretKeyVault {
            override fun get(alias: String) = kept[alias]
            override fun create(alias: String, bits: Int) = SecureRandom().generateSeed(bits / 8).also { kept[alias] = it }
            override fun delete(alias: String) { kept.remove(alias) }
        }
        try {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            assertNull(store.getKey("k", null))
            val made = KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(object : AlgorithmParameterSpec, VaultKeySpec {
                    override val alias = "k"
                    override val bits = 256
                })
                generateKey()
            }
            assertNull(made.encoded)
            assertEquals(32, kept["k"]!!.size)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, made) }
            val sealed = c.doFinal(message)
            val again = assertNotNull(store.getKey("k", null))
            c.apply { init(Cipher.DECRYPT_MODE, again, GCMParameterSpec(128, c.iv)) }
            assertContentEquals(message, c.doFinal(sealed))
        } finally {
            SecretKeys.vault = before
        }
        val random = SecureRandom()
        assertEquals(true, (0 until 100).all { random.nextInt(10) in 0..9 })
    }
}
