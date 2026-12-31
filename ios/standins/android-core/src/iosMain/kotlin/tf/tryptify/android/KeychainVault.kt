package tf.tryptify.android

import android.util.Log
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecRandomDefault
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import tf.tryptify.jvm.SecretKeyVault

/**
 * The app's keys in the iPhone's Keychain: on this phone alone (no backup, no
 * iCloud), and readable once it has been unlocked after a restart, so music
 * goes on with the screen locked.
 */
internal object KeychainVault : SecretKeyVault {
    private const val SERVICE = "tf.tryptify.keys"

    override fun get(alias: String): ByteArray? = memScoped {
        val query = entry(alias)
        CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
        val found = alloc<COpaquePointerVar>()
        val status = SecItemCopyMatching(query, found.ptr)
        CFRelease(query)
        when (status) {
            errSecSuccess -> (CFBridgingRelease(found.value) as NSData).toByteArray()
            errSecItemNotFound -> null
            // Not "no key": saying so would have a new one made over it.
            else -> refused("open", status)
        }
    }

    private var said = false

    /**
     * An app signed without a team's name is refused with -34018. SecretBox
     * then keeps a sign-in as it was written, so nobody is signed out.
     */
    private fun refused(what: String, status: Int): Nothing {
        if (!said) Log.w("KeychainVault", "the Keychain did not $what (status $status); sign-ins are kept unsealed")
        said = true
        throw IllegalStateException("The Keychain did not $what (status $status)")
    }

    override fun create(alias: String, bits: Int): ByteArray {
        val key = ByteArray(bits / 8)
        val made = key.usePinned { SecRandomCopyBytes(kSecRandomDefault, key.size.convert(), it.addressOf(0)) }
        check(made == errSecSuccess) { "No random numbers (status $made)" }
        delete(alias)
        val entry = entry(alias)
        val data = CFBridgingRetain(key.data())
        CFDictionaryAddValue(entry, kSecValueData, data)
        CFDictionaryAddValue(entry, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        val status = SecItemAdd(entry, null)
        CFRelease(data)
        CFRelease(entry)
        if (status != errSecSuccess) refused("take the key", status)
        return key
    }

    override fun delete(alias: String) {
        val entry = entry(alias)
        SecItemDelete(entry)
        CFRelease(entry)
    }

    /** The caller releases it. */
    private fun entry(alias: String): CFMutableDictionaryRef? {
        val entry = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionaryAddValue(entry, kSecClass, kSecClassGenericPassword)
        text(entry, kSecAttrService, SERVICE)
        text(entry, kSecAttrAccount, alias)
        return entry
    }

    private fun text(entry: CFMutableDictionaryRef?, key: CFTypeRef?, value: String) {
        val held = CFBridgingRetain(value)
        CFDictionaryAddValue(entry, key, held)
        CFRelease(held)
    }
}

/** A copy of its bytes. */
internal fun NSData.toByteArray(): ByteArray = if (length == 0uL) ByteArray(0) else bytes!!.readBytes(length.toInt())

internal fun ByteArray.data(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }
