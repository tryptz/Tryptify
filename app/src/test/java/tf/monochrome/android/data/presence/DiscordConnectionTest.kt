package tf.monochrome.android.data.presence

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiscordConnectionTest {
    @Test
    fun `enable, connection change and disable republish only while enabled`() = runTest {
        val settings = MutableSharedFlow<Boolean>(replay = 1)
        val refresh = mutableListOf<Boolean>()
        settings.emit(false)
        discordConnectionChanges(settings, MutableStateFlow(true))
            .onEach { refresh.add(it) }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(emptyList<Boolean>(), refresh)
        for (enabled in listOf(true, true, false)) {
            settings.emit(enabled)
            runCurrent()
        }
        assertEquals(listOf(true, true, false), refresh)
    }

    @Test
    fun `late window attachment retries the current song once`() = runTest {
        val attached = MutableStateFlow(false)
        val refresh = mutableListOf<Boolean>()
        discordConnectionChanges(MutableStateFlow(true), attached)
            .onEach { refresh.add(it) }.launchIn(backgroundScope)
        runCurrent()
        repeat(2) {
            attached.value = true
            runCurrent()
        }
        assertEquals(listOf(true), refresh)
    }
}
