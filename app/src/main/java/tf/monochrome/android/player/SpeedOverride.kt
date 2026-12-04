// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.player

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A speed, and whether it keeps the pitch; false is vinyl style, the pitch riding the speed. */
data class SpeedSetting(val speed: Float, val keepPitch: Boolean)

/**
 * A speed this phone plays at instead of the listener's own setting: the
 * listening party's, while the phone is at one and someone else is the host,
 * or the lyrics editor's slower one while words are tapped in. The setting
 * itself is never touched, so it is back as it was the moment the override is
 * cleared. [PlaybackService] is the one place either reaches the player.
 */
@Singleton
class SpeedOverride @Inject constructor() {
    private var party: SpeedSetting? = null
    private var editor: Float? = null

    private val _value = MutableStateFlow<SpeedSetting?>(null)

    /** The speed to play at instead of the setting; null: the setting. */
    val value: StateFlow<SpeedSetting?> = _value.asStateFlow()

    /** The listening party's speed, while someone else hosts it; null when not at one. */
    @Synchronized
    fun set(value: SpeedSetting?) {
        party = value
        _value.value = resolve(party, editor)
    }

    /** The lyrics editor's slower speed while words are tapped in; null for none. */
    @Synchronized
    fun setEditor(speed: Float?) {
        editor = speed
        _value.value = resolve(party, editor)
    }

    companion object {
        /**
         * The party's speed first: everyone there hears the host's, and a
         * guest slowed down would drift off it. Then the editor's, with the
         * pitch kept, so a slowed word still sounds like itself.
         */
        fun resolve(party: SpeedSetting?, editor: Float?): SpeedSetting? =
            party ?: editor?.let { SpeedSetting(it, keepPitch = true) }
    }
}
