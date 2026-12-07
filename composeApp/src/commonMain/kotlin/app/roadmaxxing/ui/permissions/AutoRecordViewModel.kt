package app.roadmaxxing.ui.permissions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.roadmaxxing.platform.AppPermission
import app.roadmaxxing.platform.PermissionState
import app.roadmaxxing.platform.TrackingPlatform
import app.roadmaxxing.shared.data.DriveStore
import app.roadmaxxing.shared.drive.DriveVerdict
import app.roadmaxxing.shared.onboarding.AutoRecordPrompt
import app.roadmaxxing.shared.onboarding.AutoRecordPrompts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted

/** True when automatic recording (background location + motion) is fully allowed. */
internal fun autoRecordMissing(states: Map<AppPermission, PermissionState>): Boolean =
    listOf(AppPermission.BackgroundLocation, AppPermission.ActivityRecognition).any { p ->
        val s = states[p] ?: return@any false
        s != PermissionState.Granted && s != PermissionState.NotNeeded
    }

/**
 * Decides when the "record automatically" prompt or card is due (policy in [AutoRecordPrompts]). The permission map
 * is pushed from the UI with [onPermissions] (it refreshes on resume and after every system dialog).
 */
class AutoRecordViewModel(
    private val prompts: AutoRecordPrompts,
    driveStore: DriveStore,
    platform: TrackingPlatform,
) : ViewModel() {

    private val permissions = MutableStateFlow(platform.permissionStates())
    private val tick = MutableStateFlow(0)

    init {
        prompts.ensureBaseline()
    }

    val prompt: StateFlow<AutoRecordPrompt> = combine(
        driveStore.observeDrives().map { drives -> drives.count { it.summary?.verdict == DriveVerdict.Drive } }
            .distinctUntilChanged(),
        permissions,
        prompts.version,
        tick,
    ) { driveCount, states, _, _ ->
        prompts.decide(
            driveCount = driveCount,
            autoRecordMissing = autoRecordMissing(states),
            notificationsAskable = states[AppPermission.Notifications] == PermissionState.Denied,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AutoRecordPrompt.None)

    /** Current permission map, also used by the Profile entry. */
    val autoRecordOff: StateFlow<Boolean> = permissions.map { autoRecordMissing(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun onPermissions(states: Map<AppPermission, PermissionState>) {
        permissions.value = states
        // The 3-day and 7-day timers also re-evaluate whenever the screen refreshes.
        tick.value = tick.value + 1
    }

    fun disclosureAnswered() = prompts.markDisclosureShown()
    fun notificationsAsked() = prompts.markNotificationsAsked()
    fun dismissCard() = prompts.dismissCard()
}
