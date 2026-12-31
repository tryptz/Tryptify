package tf.monochrome.android.audio.usb

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** The exclusive USB DAC's switch on iPhone: always off ([LibusbUacDriver]), and not shown in Settings. */
@Singleton
class UsbExclusiveController @Inject constructor(driver: LibusbUacDriver) {
    enum class Status { Disabled, NoDevice, AwaitingPermission, DeviceOpen, InterfaceClaimed, Streaming, Error }

    val status: StateFlow<Status> = MutableStateFlow(Status.Disabled).asStateFlow()
    val diagnostics: StateFlow<BypassDiagnostics?> = driver.diagnostics
    val lastStartError: StateFlow<StartFailure?> = driver.lastStartError
    val channelCounts: StateFlow<List<Int>> = driver.channelCounts
    val supportedRates: StateFlow<List<ClockRateRange>> = driver.supportedRates
    val dacInfo: StateFlow<DacInfo?> = driver.dacInfo
    val holdsDac: StateFlow<Boolean> = driver.isOpen
    val pauseForRelease: SharedFlow<Unit> = MutableSharedFlow<Unit>().asSharedFlow()

    fun start() = Unit
}
