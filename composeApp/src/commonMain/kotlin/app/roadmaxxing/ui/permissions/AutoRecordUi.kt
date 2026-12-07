package app.roadmaxxing.ui.permissions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.roadmaxxing.platform.AppPermission
import app.roadmaxxing.platform.PermissionState
import app.roadmaxxing.platform.PowerSaveState
import app.roadmaxxing.platform.TrackingPlatform
import app.roadmaxxing.platform.rememberPermissionRequester
import app.roadmaxxing.platform.rememberPermissionStates
import app.roadmaxxing.resources.Res
import app.roadmaxxing.resources.autorec_blocked_activity
import app.roadmaxxing.resources.autorec_blocked_background
import app.roadmaxxing.resources.autorec_blocked_title
import app.roadmaxxing.resources.autorec_card_body
import app.roadmaxxing.resources.autorec_card_dismiss
import app.roadmaxxing.resources.autorec_card_title
import app.roadmaxxing.resources.autorec_disclosure_privacy
import app.roadmaxxing.resources.autorec_disclosure_title
import app.roadmaxxing.resources.autorec_disclosure_what
import app.roadmaxxing.resources.autorec_disclosure_why
import app.roadmaxxing.resources.autorec_notif_body
import app.roadmaxxing.resources.autorec_notif_title
import app.roadmaxxing.resources.autorec_not_now
import app.roadmaxxing.resources.autorec_turn_on
import app.roadmaxxing.resources.onboarding_allow
import app.roadmaxxing.resources.onboarding_battery_body
import app.roadmaxxing.resources.onboarding_battery_p1
import app.roadmaxxing.resources.onboarding_battery_p2
import app.roadmaxxing.resources.onboarding_battery_p3
import app.roadmaxxing.resources.onboarding_battery_power_saver_on
import app.roadmaxxing.resources.onboarding_battery_title
import app.roadmaxxing.resources.onboarding_continue
import app.roadmaxxing.resources.onboarding_open_settings
import app.roadmaxxing.resources.onboarding_perm_blocked_body
import app.roadmaxxing.resources.powersave_open_settings
import app.roadmaxxing.shared.onboarding.AutoRecordPrompt
import app.roadmaxxing.theme.RoadmaxxingTheme
import app.roadmaxxing.ui.account.AccountViewModel
import app.roadmaxxing.ui.celebration.CelebrationViewModel
import app.roadmaxxing.ui.components.SecondaryText
import app.roadmaxxing.ui.main.MainIntent
import app.roadmaxxing.ui.main.MainViewModel
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** The conditions must hold this long before a dialog appears, so it never flashes in between states. */
private const val SETTLE_MS = 900L

private sealed interface Phase {
    data object Closed : Phase
    data object NotificationRationale : Phase
    data object Disclosure : Phase

    /** A system permission dialog (or settings screen) is up. */
    data object Asking : Phase
    data class Blocked(val permission: AppPermission) : Phase
    data object Battery : Phase
}

private fun PermissionState?.allowed(permission: AppPermission): Boolean = when (this) {
    PermissionState.Granted, PermissionState.NotNeeded -> true
    PermissionState.Approximate -> permission == AppPermission.Location
    else -> false
}

/**
 * Everything the "record automatically" journey shows: the notification rationale and the disclosure dialog (when due
 * and [canShow]), the permission chain behind "Turn on" and the battery step. [flowRequested] starts the disclosure on
 * demand (card or Profile row); [onFlowConsumed] tells the caller the request was picked up.
 *
 * The disclosure always comes BEFORE any system dialog. "Turn on" then asks, in order: location (Android needs it
 * first), background location, motion activity, and finally shows the battery step. A refused permission ends the
 * chain; the card stays so the user can try again later.
 */
@Composable
fun AutoRecordDialogs(
    canShow: Boolean,
    flowRequested: Boolean = false,
    onFlowConsumed: () -> Unit = {},
    viewModel: AutoRecordViewModel = koinViewModel(),
    mainViewModel: MainViewModel = koinViewModel(),
    celebrationViewModel: CelebrationViewModel = koinViewModel(),
    accountViewModel: AccountViewModel = koinViewModel(),
) {
    val platform = koinInject<TrackingPlatform>()
    val states by rememberPermissionStates()
    LaunchedEffect(states) { viewModel.onPermissions(states) }
    val prompt by viewModel.prompt.collectAsStateWithLifecycle()
    val celebration by celebrationViewModel.card.collectAsStateWithLifecycle()
    val account by accountViewModel.state.collectAsStateWithLifecycle()
    val accountBusy = account.form.signInOpen || (account.prompt != null && account.auth !is app.roadmaxxing.shared.account.AuthState.SignedIn)

    var settled by remember { mutableStateOf(false) }
    val clear = canShow && celebration == null && !accountBusy
    LaunchedEffect(clear) {
        if (clear) {
            delay(SETTLE_MS)
            settled = true
        } else {
            settled = false
        }
    }

    var phase by remember { mutableStateOf<Phase>(Phase.Closed) }
    val asked = remember { arrayOfNulls<AppPermission>(1) }
    val currentStates by androidx.compose.runtime.rememberUpdatedState(states)

    fun finish() {
        phase = Phase.Closed
    }

    lateinit var proceed: () -> Unit
    val request = rememberPermissionRequester {
        val permission = asked[0] ?: return@rememberPermissionRequester
        asked[0] = null
        mainViewModel.onIntent(MainIntent.PermissionsChanged)
        if (permission == AppPermission.Notifications) {
            viewModel.notificationsAsked()
            finish()
            return@rememberPermissionRequester
        }
        if (platform.permissionStates()[permission].allowed(permission)) proceed() else finish()
    }
    proceed = {
        val s = platform.permissionStates()
        val next = listOf(AppPermission.Location, AppPermission.BackgroundLocation, AppPermission.ActivityRecognition)
            .firstOrNull { !s[it].allowed(it) }
        when {
            next == null -> phase = Phase.Battery
            s[next] == PermissionState.Blocked -> phase = Phase.Blocked(next)
            else -> {
                asked[0] = next
                phase = Phase.Asking
                request(next)
            }
        }
    }

    LaunchedEffect(prompt, settled, flowRequested, phase) {
        if (phase != Phase.Closed) return@LaunchedEffect
        when {
            flowRequested -> {
                phase = Phase.Disclosure
                onFlowConsumed()
            }
            settled && prompt == AutoRecordPrompt.Disclosure -> phase = Phase.Disclosure
            settled && prompt == AutoRecordPrompt.NotificationRationale -> phase = Phase.NotificationRationale
        }
    }
    // Back from system settings with the permission now granted: carry on with the chain.
    val blocked = phase as? Phase.Blocked
    LaunchedEffect(blocked, states) {
        if (blocked != null && currentStates[blocked.permission].allowed(blocked.permission)) {
            mainViewModel.onIntent(MainIntent.PermissionsChanged)
            proceed()
        }
    }

    when (val p = phase) {
        Phase.Closed, Phase.Asking -> Unit
        Phase.NotificationRationale -> AlertDialog(
            onDismissRequest = {
                viewModel.notificationsAsked()
                finish()
            },
            title = { Text(stringResource(Res.string.autorec_notif_title)) },
            text = { Text(stringResource(Res.string.autorec_notif_body), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                VoltButton(stringResource(Res.string.onboarding_allow)) {
                    asked[0] = AppPermission.Notifications
                    phase = Phase.Asking
                    request(AppPermission.Notifications)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.notificationsAsked()
                    finish()
                }) { Text(stringResource(Res.string.autorec_not_now)) }
            },
        )
        Phase.Disclosure -> AlertDialog(
            onDismissRequest = {
                viewModel.disclosureAnswered()
                finish()
            },
            title = { Text(stringResource(Res.string.autorec_disclosure_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(Res.string.autorec_disclosure_what), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(Res.string.autorec_disclosure_why), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(Res.string.autorec_disclosure_privacy),
                        style = MaterialTheme.typography.bodyMedium,
                        color = RoadmaxxingTheme.extraColors.textSecondary,
                    )
                }
            },
            confirmButton = {
                VoltButton(stringResource(Res.string.autorec_turn_on)) {
                    viewModel.disclosureAnswered()
                    proceed()
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.disclosureAnswered()
                    finish()
                }) { Text(stringResource(Res.string.autorec_not_now)) }
            },
        )
        is Phase.Blocked -> AlertDialog(
            onDismissRequest = ::finish,
            title = { Text(stringResource(Res.string.autorec_blocked_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (p.permission) {
                        AppPermission.BackgroundLocation -> Text(stringResource(Res.string.autorec_blocked_background), style = MaterialTheme.typography.bodyMedium)
                        AppPermission.ActivityRecognition -> Text(stringResource(Res.string.autorec_blocked_activity), style = MaterialTheme.typography.bodyMedium)
                        else -> Text(stringResource(Res.string.onboarding_perm_blocked_body), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = { VoltButton(stringResource(Res.string.onboarding_open_settings)) { platform.openAppSettings() } },
            dismissButton = { TextButton(onClick = ::finish) { Text(stringResource(Res.string.autorec_not_now)) } },
        )
        Phase.Battery -> {
            val powerSave by platform.powerSaveState.collectAsState()
            AlertDialog(
                onDismissRequest = ::finish,
                title = { Text(stringResource(Res.string.onboarding_battery_title)) },
                text = { BatteryInfoContent(powerSaveOn = powerSave != PowerSaveState.Off) },
                confirmButton = { VoltButton(stringResource(Res.string.powersave_open_settings)) { platform.openBatterySettings() } },
                dismissButton = { TextButton(onClick = ::finish) { Text(stringResource(Res.string.onboarding_continue)) } },
            )
        }
    }
}

@Composable
private fun VoltButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) { Text(text) }
}

/** The battery explanation (reused from the old onboarding step): why background limits matter and what to change. */
@Composable
fun BatteryInfoContent(powerSaveOn: Boolean) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(Res.string.onboarding_battery_body), style = MaterialTheme.typography.bodyMedium)
        if (powerSaveOn) {
            Text(
                stringResource(Res.string.onboarding_battery_power_saver_on),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Bullet(stringResource(Res.string.onboarding_battery_p1))
        Bullet(stringResource(Res.string.onboarding_battery_p2))
        Bullet(stringResource(Res.string.onboarding_battery_p3))
    }
}

@Composable
private fun Bullet(text: String) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(modifier = Modifier.padding(top = 7.dp).size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * The "Automatic recording is off" card of the Explore tab. Draws nothing unless the policy says the card is due.
 * Tapping "Turn on" starts the same journey as the disclosure dialog.
 */
@Composable
fun AutoRecordCard(onTurnOn: () -> Unit, modifier: Modifier = Modifier, viewModel: AutoRecordViewModel = koinViewModel()) {
    val prompt by viewModel.prompt.collectAsStateWithLifecycle()
    if (prompt != AutoRecordPrompt.Card) return
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = RoadmaxxingTheme.extraColors.surfaceRaised,
        shadowElevation = 6.dp,
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(Res.string.autorec_card_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            SecondaryText(stringResource(Res.string.autorec_card_body))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onTurnOn,
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) { Text(stringResource(Res.string.autorec_turn_on)) }
                TextButton(onClick = viewModel::dismissCard) {
                    Text(stringResource(Res.string.autorec_card_dismiss), color = RoadmaxxingTheme.extraColors.textSecondary)
                }
            }
        }
    }
}
