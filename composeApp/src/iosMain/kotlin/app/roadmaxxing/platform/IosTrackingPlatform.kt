package app.roadmaxxing.platform

// NOT VERIFIED on CI yet: iosMain cannot be compiled on the developer's Windows machine.

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.roadmaxxing.tracking.IosTrackingEngine
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSProcessInfoPowerStateDidChangeNotification
import platform.Foundation.lowPowerModeEnabled

class IosTrackingPlatform(private val engine: IosTrackingEngine) : TrackingPlatform {

    /** True for Debug framework builds (Xcode configuration Debug => Gradle debug binary); false for Release/TestFlight. */
    @OptIn(ExperimentalNativeApi::class)
    override val isDebugBuild: Boolean = Platform.isDebugBinary

    private fun readPowerState(): PowerSaveState =
        if (NSProcessInfo.processInfo.lowPowerModeEnabled) PowerSaveState.On else PowerSaveState.Off

    private val _powerSaveState = MutableStateFlow(readPowerState())

    // Low Power Mode does not stop CoreLocation, so iOS never reports LocationRestricted.
    override val powerSaveState: StateFlow<PowerSaveState> = _powerSaveState

    // Held for the lifetime of the app (the platform is a Koin singleton).
    @Suppress("unused")
    private val powerObserver = NSNotificationCenter.defaultCenter.addObserverForName(
        NSProcessInfoPowerStateDidChangeNotification,
        null,
        NSOperationQueue.mainQueue,
    ) { _ -> _powerSaveState.value = readPowerState() }

    override fun openBatterySettings() = IosPermissions.openSettings()

    override fun permissionStates(): Map<AppPermission, PermissionState> = IosPermissions.states()
    override fun onPermissionsChanged() = engine.onPermissionsChanged()
    override fun openAppSettings() = IosPermissions.openSettings()
    override fun manualStart() = engine.manualStart()
    override fun manualStop() = engine.manualStop()
}

@Composable
actual fun rememberPermissionRequester(onResult: () -> Unit): (AppPermission) -> Unit {
    val current = rememberUpdatedState(onResult)
    return remember {
        { permission ->
            IosPermissions.request(permission) {
                PermissionRefreshObserver.notifyChanged()
                current.value()
            }
        }
    }
}
