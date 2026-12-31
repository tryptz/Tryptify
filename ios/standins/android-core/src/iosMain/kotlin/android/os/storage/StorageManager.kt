package android.os.storage

import android.os.Environment
import android.os.Parcelable
import java.io.File
import java.io.IOException
import java.util.UUID
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLVolumeAvailableCapacityForImportantUsageKey
import tf.tryptify.jvm.FilePaths

class StorageVolume internal constructor(val directory: File?) : Parcelable {
    val isPrimary: Boolean get() = true
    val isRemovable: Boolean get() = false
    val state: String get() = Environment.MEDIA_MOUNTED
    val uuid: String? get() = null
}

class StorageManager internal constructor() {
    val primaryStorageVolume: StorageVolume get() = StorageVolume(Environment.getExternalStorageDirectory())
    val storageVolumes: List<StorageVolume> get() = listOf(primaryStorageVolume)

    fun getUuidForPath(path: File): UUID = UUID_DEFAULT

    /** What iOS would free for a file the listener asked for: more than is free right now, as on Android. */
    fun getAllocatableBytes(storageUuid: UUID): Long {
        val home = NSURL.fileURLWithPath(FilePaths.real(Environment.getDataDirectory().path), true)
        val values = home.resourceValuesForKeys(listOf(NSURLVolumeAvailableCapacityForImportantUsageKey), null)
        val bytes = when (val value = values?.get(NSURLVolumeAvailableCapacityForImportantUsageKey)) {
            is NSNumber -> value.longLongValue
            is Number -> value.toLong()
            else -> 0L
        }
        return if (bytes > 0) bytes else Environment.getDataDirectory().usableSpace
    }

    /** iOS makes room as the file is written; here it is only asked whether it could. */
    fun allocateBytes(storageUuid: UUID, bytes: Long) {
        if (getAllocatableBytes(storageUuid) < bytes) throw IOException("Not enough space for $bytes bytes")
    }

    companion object {
        val UUID_DEFAULT: UUID = UUID.fromString("41217664-9172-527a-b3d5-edabb50a7d69")
    }
}
