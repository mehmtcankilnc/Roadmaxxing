package app.roadmaxxing.platform

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow

/** Permissions the drive recording needs, in the order they are asked. */
enum class AppPermission {
    /** Precise location while the app is in use. */
    Location,

    /** "Allow all the time": needed to start recording from the background. */
    BackgroundLocation,

    /** Motion & fitness / physical activity: detects being in a vehicle without GPS. */
    ActivityRecognition,

    /** Optional: the recording notification. Recording works without it. */
    Notifications,
}

/**
 * State of one permission.
 *
 * - [Blocked]: can only be granted from system Settings (Android "don't ask again" / permanently denied, iOS
 *   denied or restricted).
 * - [Approximate]: location is granted but only coarse (Android) or reduced accuracy (iOS). Only used for
 *   [AppPermission.Location].
 */
enum class PermissionState { Granted, Denied, Blocked, Approximate, NotNeeded }

/**
 * Device power-saving state that affects background recording.
 *
 * - [Off]: no battery saver / low power mode.
 * - [On]: saver is on but location keeps working (e.g. Android THROTTLE mode, iOS Low Power Mode).
 * - [LocationRestricted]: Android Battery Saver stops GPS when the screen is off (or all location / background
 *   location), so a drive can be recorded with gaps.
 */
enum class PowerSaveState { Off, On, LocationRestricted }

/** Platform side of drive tracking as the UI sees it. */
interface TrackingPlatform {
    /** Debug builds show manual start/stop. */
    val isDebugBuild: Boolean

    /** Current battery saver state; updates while the app process lives. */
    val powerSaveState: StateFlow<PowerSaveState>

    /** Opens the battery / app usage settings so the user can lift saver restrictions. */
    fun openBatterySettings()

    fun permissionStates(): Map<AppPermission, PermissionState>

    /** Called after permissions changed: (re)arms the background triggers. */
    fun onPermissionsChanged()

    /** Opens the system settings page of this app. */
    fun openAppSettings()

    fun manualStart()
    fun manualStop()
}

/**
 * Returns a function that asks for one permission and calls [onResult] when the system dialog (or settings
 * screen) closes. Background location needs foreground location first.
 */
@Composable
expect fun rememberPermissionRequester(onResult: () -> Unit): (AppPermission) -> Unit
