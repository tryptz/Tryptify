package android

import tf.tryptify.android.StoragePaths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StoragePathsTest {
    private val box = "/var/mobile/Containers/Data/Application/NEW"
    private fun real(path: String) = StoragePaths.translate(path, "$box/Documents", box, "$box/Library/Application Support", "$box/Library/Caches/app") {
        when (it) {
            "1A2B-3C4D" -> "Songs" to "/private/var/mobile/Library/Mobile Documents/Songs"
            "AWAY-0000" -> "Gone" to null
            else -> null
        }
    }

    @Test fun theAppsOwnFolder() {
        assertEquals("$box/Documents/Music/a.flac", real("/storage/emulated/0/Music/a.flac"))
        assertEquals("$box/Documents", real("/storage/emulated/0"))
        assertEquals("/storage/emulated/01/x", real("/storage/emulated/01/x"))
    }

    @Test fun aPickedFolder() {
        assertEquals("/private/var/mobile/Library/Mobile Documents/Songs/b.mp3", real("/storage/1A2B-3C4D/Songs/b.mp3"))
        assertEquals("/private/var/mobile/Library/Mobile Documents/Songs", real("/storage/1A2B-3C4D/Songs"))
        assertEquals("/storage/1A2B-3C4D/Songs2/b.mp3", real("/storage/1A2B-3C4D/Songs2/b.mp3"))
        assertEquals("/storage/AWAY-0000/Gone/x", real("/storage/AWAY-0000/Gone/x"))
        assertEquals("/storage/FFFF-FFFF/x", real("/storage/FFFF-FFFF/x"))
    }

    @Test fun theAppsOwnFiles() {
        assertEquals("$box/Library/Application Support/files/a.jpg", real("${StoragePaths.DATA}/files/a.jpg"))
        assertEquals("$box/Library/Application Support", real(StoragePaths.DATA))
        assertEquals("$box/Library/Caches/app", real(StoragePaths.CACHE))
        assertEquals("$box/Library/Caches/app/x/b", real("${StoragePaths.CACHE}/x/b"))
        assertEquals("$box/Library/Application Support/cached", real("${StoragePaths.DATA}/cached"))
    }

    @Test fun anOldContainerIsTodays() {
        assertEquals("$box/Library/Caches/c.jpg", real("/var/mobile/Containers/Data/Application/OLD/Library/Caches/c.jpg"))
        assertEquals("$box/Library/x", real("$box/Library/x"))
        assertEquals("/private/tmp/x", real("/private/tmp/x"))
    }

    @Test fun documentIds() {
        assertEquals("primary:", StoragePaths.documentId("/storage/emulated/0"))
        assertEquals("primary:Music/a", StoragePaths.documentId("/storage/emulated/0/Music/a"))
        assertEquals("1A2B-3C4D:Songs/b", StoragePaths.documentId("/storage/1A2B-3C4D/Songs/b"))
        assertNull(StoragePaths.documentId("/data/x"))
        assertEquals("/storage/1A2B-3C4D/Songs/b", StoragePaths.pathOf("1A2B-3C4D:Songs/b"))
        assertEquals("/storage/emulated/0", StoragePaths.pathOf("primary:"))
    }
}
