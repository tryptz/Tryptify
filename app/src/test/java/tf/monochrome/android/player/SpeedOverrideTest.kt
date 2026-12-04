// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tf.monochrome.android.ui.lyrics.LyricsEditorViewModel

/**
 * The speed this phone plays at instead of the listener's setting: a
 * listening party's, or the lyrics editor's while words are stamped.
 */
class SpeedOverrideTest {
    private val host = SpeedSetting(1.25f, keepPitch = false)

    @Test
    fun `nothing set is the listener's own setting`() {
        assertNull(SpeedOverride().value.value)
    }

    @Test
    fun `the editor slows the song with its pitch kept`() {
        val o = SpeedOverride()
        o.setEditor(0.5f)
        assertEquals(SpeedSetting(0.5f, keepPitch = true), o.value.value)
        o.setEditor(null)
        assertNull(o.value.value)
    }

    @Test
    fun `a party's speed wins over the editor's, and the editor's comes back after it`() {
        val o = SpeedOverride()
        o.setEditor(0.5f)
        o.set(host)
        assertEquals(host, o.value.value)
        // Leaving the party clears only the party's.
        o.set(null)
        assertEquals(SpeedSetting(0.5f, keepPitch = true), o.value.value)
    }

    @Test
    fun `the editor leaving does not clear the party's`() {
        val o = SpeedOverride()
        o.set(host)
        o.setEditor(0.75f)
        o.setEditor(null)
        assertEquals(host, o.value.value)
    }

    @Test
    fun `words are slowed only on the page, in word mode, below the song's own speed`() {
        assertEquals(0.5f, LyricsEditorViewModel.tappingSpeed(shown = true, wordMode = true, speed = 0.5f))
        assertNull("line mode", LyricsEditorViewModel.tappingSpeed(shown = true, wordMode = false, speed = 0.5f))
        assertNull("off the page", LyricsEditorViewModel.tappingSpeed(shown = false, wordMode = true, speed = 0.5f))
        assertNull("its own speed", LyricsEditorViewModel.tappingSpeed(shown = true, wordMode = true, speed = 1f))
        assertNull("nonsense", LyricsEditorViewModel.tappingSpeed(shown = true, wordMode = true, speed = 0f))
        for (s in LyricsEditorViewModel.WORD_SPEEDS.filter { it < 1f }) {
            assertEquals(s, LyricsEditorViewModel.tappingSpeed(shown = true, wordMode = true, speed = s))
        }
        assertEquals(1f, LyricsEditorViewModel.WORD_SPEEDS.first())
    }
}
