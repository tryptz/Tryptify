package tf.monochrome.android.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tf.monochrome.android.ui.player.CoverVisual

/**
 * A 3D view saved as the cover's view by a build before 2026-12-10 becomes
 * the 3D spectrogram's own switch, in a real preferences file under the keys'
 * real names: at start, and whenever a settings snapshot from the cloud holds
 * one. Nothing is written that is not such a view turned.
 *
 * The first version ran once and marked that by writing the switch, `false`
 * included, in a synced key: a second device being updated pushed that
 * `false` over the account's `true`, and a 3D view that came in by sync
 * afterwards stayed the cover's spectrum.
 */
class CoverViewsConversionTest {
    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + Job())

    // The names as the app's file has them: a key renamed in the app is a
    // setting every phone loses, and fails here.
    private val coverVisual = stringPreferencesKey("cover_visual")
    private val coverShown = booleanPreferencesKey("spectrum_show_on_now_playing")
    private val spectrogramOn = booleanPreferencesKey("spectrogram_3d_on")

    @After
    fun close() = scope.cancel()

    private var stores = 0

    private fun store(): DataStore<Preferences> {
        val file = java.io.File(folder.root, "prefs-${stores++}.preferences_pb")
        return PreferenceDataStoreFactory.create(scope = scope) { file }
    }

    /** What settings sync compares and uploads of [prefs]: the allow-listed keys, by name. */
    private fun synced(prefs: Preferences): String = SettingsSyncCodec.encode(
        prefs.asMap().filterKeys { it in PreferencesManager.SETTINGS_SYNC_KEYS }.mapKeys { it.key.name },
    )

    /** What the app does at start. */
    private fun DataStore<Preferences>.atStart(supported: Boolean = true): Boolean = runBlocking {
        var changed = false
        edit { changed = PreferencesManager.splitCoverViews(it, supported) }
        changed
    }

    /** What the app does with a settings snapshot from the cloud, as the cloud holds it. */
    private fun DataStore<Preferences>.fromCloud(values: Map<String, Any>, supported: Boolean = true): Boolean = runBlocking {
        val decoded = SettingsSyncCodec.decode(SettingsSyncCodec.encode(values))
        var changed = false
        edit { changed = PreferencesManager.applySyncedSettings(it, decoded, supported) }
        changed
    }

    private fun DataStore<Preferences>.now(): Preferences = runBlocking { data.first() }

    @Test
    fun `at the first start a 3D view that was showing is the switch on, the cover's own view off`() {
        val store = store()
        runBlocking { store.edit { it[coverVisual] = "SPECTROGRAM_3D" } } // shown: the key unset is "on"
        assertTrue(store.atStart())
        val p = store.now()
        assertEquals(true, p[spectrogramOn])
        assertEquals(false, p[coverShown])
        assertEquals("SPECTRUM", p[coverVisual])
        // And once is enough: the second start finds nothing and writes nothing.
        assertFalse(store.atStart())
        assertEquals(p, store.now())
    }

    @Test
    fun `a 3D view that was not showing turns nothing on`() {
        val store = store()
        runBlocking { store.edit { it[coverVisual] = "SPECTROGRAM_3D"; it[coverShown] = false } }
        assertTrue(store.atStart())
        val p = store.now()
        assertNull("the switch is written only when a 3D view is turned into it", p[spectrogramOn])
        assertEquals(false, p[coverShown])
        assertEquals("SPECTRUM", p[coverVisual])
    }

    @Test
    fun `with no 3D view saved nothing is written, the switch least of all`() {
        // A phone that never had one, and a phone on Wave: the second device
        // of an account being updated. Its `false` must not exist to be
        // pushed over the account's `true`.
        val fresh = store()
        assertFalse(fresh.atStart())
        assertTrue(fresh.now().asMap().isEmpty())

        val wave = store()
        runBlocking { wave.edit { it[coverVisual] = "WAVE_CANDY"; it[coverShown] = true } }
        val before = wave.now()
        assertFalse(wave.atStart())
        assertEquals(before, wave.now())
        assertNull(wave.now()[spectrogramOn])
        // What the next pull counts as this device's edits, to keep and to
        // push over the cloud's: nothing.
        assertTrue(SettingsSyncCodec.changedSince(synced(before), synced(wave.now())).isEmpty())
        // A switch the listener set is left as it is.
        runBlocking { wave.edit { it[spectrogramOn] = true } }
        assertFalse(wave.atStart())
        assertEquals(true, wave.now()[spectrogramOn])
    }

    @Test
    fun `a 3D view that comes in by sync later is the switch on, whatever the switch was`() {
        // This phone was updated long ago; the listener has since turned 3D
        // off and put the spectrum on the cover. Another device, still on an
        // older build, picks 3D, and its settings arrive.
        val store = store()
        runBlocking { store.edit { it[coverVisual] = "SPECTRUM"; it[coverShown] = true; it[spectrogramOn] = false } }
        assertTrue(
            "the cloud does not hold what it was turned into yet: the caller pushes it",
            store.fromCloud(mapOf("cover_visual" to "SPECTROGRAM_3D", "spectrum_show_on_now_playing" to true)),
        )
        val p = store.now()
        assertEquals(true, p[spectrogramOn])
        assertEquals(false, p[coverShown])
        assertEquals("SPECTRUM", p[coverVisual])
    }

    @Test
    fun `a fresh install that adopts an older build's account shows its 3D view`() {
        val store = store()
        assertFalse(store.atStart()) // first start, signed out: nothing saved yet
        assertTrue(store.fromCloud(mapOf("cover_visual" to "SPECTROGRAM_3D", "spectrum_show_on_now_playing" to true)))
        assertEquals(true, store.now()[spectrogramOn])
        assertEquals(false, store.now()[coverShown])
    }

    @Test
    fun `a snapshot of this build's own is written as it is`() {
        val store = store()
        runBlocking { store.edit { it[spectrogramOn] = true } }
        assertFalse(
            store.fromCloud(mapOf("cover_visual" to "WAVE_CANDY", "spectrum_show_on_now_playing" to true, "spectrogram_3d_on" to false)),
        )
        val p = store.now()
        assertEquals("WAVE_CANDY", p[coverVisual])
        assertEquals(true, p[coverShown])
        assertEquals(false, p[spectrogramOn])
        // Only what is on the allow-list is written, as before.
        assertFalse(store.fromCloud(mapOf("subsonic_server" to "x", "no_such_setting" to true)))
        assertEquals(p, store.now())
    }

    @Test
    fun `a phone that cannot draw the 3D view writes nothing, and its cover reads the spectrum`() {
        val store = store()
        runBlocking { store.edit { it[coverVisual] = "SPECTROGRAM_3D"; it[coverShown] = true } }
        val before = store.now()
        assertFalse(store.atStart(supported = false))
        assertEquals("the account keeps its 3D view for the devices that can show it", before, store.now())
        assertNull(store.now()[spectrogramOn])
        // As the older build fell back there: the spectrum, on the cover.
        assertEquals(CoverVisual.SPECTRUM, CoverVisual.named(store.now()[coverVisual]).onCover())
        // By sync too: written as it came, turned into nothing.
        val other = store()
        assertFalse(other.fromCloud(mapOf("cover_visual" to "SPECTROGRAM_3D"), supported = false))
        assertEquals("SPECTROGRAM_3D", other.now()[coverVisual])
        assertNull(other.now()[spectrogramOn])
    }

    @Test
    fun `the cover's view, whether it is on and the 3D switch are all synced, and the old name is no view of the cover`() {
        val synced = PreferencesManager.SETTINGS_SYNC_KEYS.map { it.name }
        for (key in listOf(coverVisual, coverShown, spectrogramOn)) assertTrue(key.name, key.name in synced)
        assertEquals(CoverVisual.SPECTROGRAM_3D.name, PreferencesManager.OLD_SPECTROGRAM_VIEW)
        assertTrue(CoverVisual.entries.all { it.onCover() != CoverVisual.SPECTROGRAM_3D })
        assertEquals(CoverVisual.WAVE_CANDY, CoverVisual.WAVE_CANDY.onCover())
    }
}
