package tf.monochrome.android.data.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals a sign-in before it is written to the phone's settings, and opens it
 * when it is read: Discord's token, a Subsonic server's, a server's password
 * or Tryptify Stream's pass, the Last.fm and ListenBrainz keys, the Supabase
 * session.
 *
 * Android already keeps other apps out of the app's files and encrypts the
 * phone's storage. What that does not cover is someone with the files
 * themselves: a rooted phone, a copy of its storage, a debug build's `run-as`.
 * Sealed, those files hold only ciphertext, and the key that opens it never
 * leaves Android's keystore (in hardware where the phone has it), so a copy of
 * the files opens nowhere else, not even on the same phone after the app is
 * reinstalled.
 *
 * A sealed value is [PREFIX] and then base64. A value without the prefix was
 * written by a build before this one and is read as it is; the app seals it
 * at its next start (`PreferencesManager.sealStoredSecrets`). A sealed value
 * that no longer opens (the key is gone: the app's data was restored onto
 * another phone, or the keystore was reset) reads as nothing, which is a
 * sign-out of that one service, never a crash. A phone whose keystore cannot
 * seal at all keeps the value as it was written, as every build before this
 * one did, and says so in the log.
 */
class SecretBox(
    private val cipher: SecretCipher,
    private val log: (String, Throwable) -> Unit = { _, _ -> },
) {
    /**
     * The last values opened, by their sealed text. A setting is read again
     * every time any setting changes, and the keystore is a call into another
     * process each time; the plain value is in memory while it is used anyway.
     */
    private val opened = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 32
    }

    /** [plain] sealed for storing; [plain] itself if this phone cannot seal. */
    fun seal(plain: String): String =
        try {
            PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(cipher.encrypt(plain.toByteArray(Charsets.UTF_8)))
        } catch (e: Exception) {
            log("could not seal a secret; kept as written", e)
            plain
        }

    /** What [stored] holds: opened when sealed, as it is when not, null when it no longer opens. */
    fun open(stored: String?): String? {
        if (stored == null || !isSealed(stored)) return stored
        synchronized(opened) { opened[stored]?.let { return it } }
        return try {
            val plain = String(cipher.decrypt(Base64.getUrlDecoder().decode(stored.substring(PREFIX.length))), Charsets.UTF_8)
            synchronized(opened) { opened[stored] = plain }
            plain
        } catch (e: Exception) {
            log("a sealed secret no longer opens; read as signed out", e)
            null
        }
    }

    fun isSealed(stored: String?): Boolean = stored != null && stored.startsWith(PREFIX)

    companion object {
        /** Marks a sealed value; the 1 is the format, so a later one can be told apart. */
        const val PREFIX = "sealed1:"

        /** The phone's: sealed with a key in Android's keystore. */
        val device: SecretBox by lazy {
            SecretBox(AesGcmSecretCipher(KeystoreKey())) { message, e -> Log.w("SecretBox", "$message: ${e.javaClass.simpleName}") }
        }
    }
}

/** What seals and opens a secret's bytes: [AesGcmSecretCipher]; tests may give their own. */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(sealed: ByteArray): ByteArray
}

/**
 * AES-256-GCM, the IV first in the output after one byte saying its length.
 * The cipher picks a fresh random IV for every seal, so the same value sealed
 * twice never reads the same, and the tag refuses a value changed by a byte.
 * [key] is where the key comes from: Android's keystore on the phone
 * ([KeystoreKey]), a key of the test's own in tests.
 */
class AesGcmSecretCipher(private val key: () -> SecretKey) : SecretCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val iv = c.iv
        return byteArrayOf(iv.size.toByte()) + iv + c.doFinal(plain)
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        require(sealed.isNotEmpty()) { "not a sealed value" }
        val ivLength = sealed[0].toInt()
        require(ivLength in 12..16 && sealed.size > 1 + ivLength) { "not a sealed value" }
        val c = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 1, ivLength))
        }
        return c.doFinal(sealed, 1 + ivLength, sealed.size - 1 - ivLength)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

/**
 * The phone's key: AES-256, made in Android's keystore the first time it is
 * asked for and kept there. It cannot be read out, so the app can use it but
 * nobody can copy it, and it is not in any backup.
 */
class KeystoreKey(private val alias: String = "tryptify_secrets") : () -> SecretKey {
    @Volatile private var key: SecretKey? = null

    override fun invoke(): SecretKey {
        key?.let { return it }
        synchronized(this) {
            key?.let { return it }
            val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            val made = store.getKey(alias, null) as? SecretKey
                ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
                    init(
                        KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            .build(),
                    )
                    generateKey()
                }
            key = made
            return made
        }
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
    }
}
