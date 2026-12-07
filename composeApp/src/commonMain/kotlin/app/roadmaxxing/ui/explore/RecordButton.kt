package app.roadmaxxing.ui.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.roadmaxxing.platform.AppPermission
import app.roadmaxxing.platform.PermissionState
import app.roadmaxxing.platform.TrackingPlatform
import app.roadmaxxing.platform.rememberPermissionRequester
import app.roadmaxxing.platform.rememberPermissionStates
import app.roadmaxxing.resources.Res
import app.roadmaxxing.resources.chip_processing
import app.roadmaxxing.resources.record_hint
import app.roadmaxxing.resources.record_start
import app.roadmaxxing.resources.record_stop
import app.roadmaxxing.shared.drive.TrackingStatus
import app.roadmaxxing.theme.RoadmaxxingTheme
import app.roadmaxxing.ui.main.MainIntent
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/**
 * Manual Start/Stop for every user. Big pill, drawn by the shell near the bottom of the map where the thumb reaches.
 * Start is the Volt-green primary action; while recording it turns into Stop on a raised surface so the two states are
 * obvious at a glance. Without location permission, Start asks for it first (while in use is all that is needed).
 */
@Composable
fun RecordButton(tracking: TrackingStatus, onIntent: (MainIntent) -> Unit, modifier: Modifier = Modifier) {
    val platform = koinInject<TrackingPlatform>()
    val states by rememberPermissionStates()
    val currentOnIntent = rememberUpdatedState(onIntent)
    val requestLocation = rememberPermissionRequester {
        val s = platform.permissionStates()[AppPermission.Location]
        if (s == PermissionState.Granted || s == PermissionState.Approximate) currentOnIntent.value(MainIntent.ManualStart)
        currentOnIntent.value(MainIntent.PermissionsChanged)
    }
    val recording = tracking is TrackingStatus.Recording
    val busy = tracking is TrackingStatus.Processing

    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (tracking is TrackingStatus.Idle) {
            Surface(shape = RoundedCornerShape(percent = 50), color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
                Text(
                    text = stringResource(Res.string.record_hint),
                    style = MaterialTheme.typography.labelLarge,
                    color = RoadmaxxingTheme.extraColors.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
        val label = when {
            recording -> stringResource(Res.string.record_stop)
            busy -> stringResource(Res.string.chip_processing)
            else -> stringResource(Res.string.record_start)
        }
        Button(
            onClick = {
                when {
                    recording -> onIntent(MainIntent.ManualStop)
                    else -> when (states[AppPermission.Location]) {
                        PermissionState.Granted, PermissionState.Approximate, PermissionState.NotNeeded, null -> onIntent(MainIntent.ManualStart)
                        PermissionState.Blocked -> platform.openAppSettings()
                        PermissionState.Denied -> requestLocation(AppPermission.Location)
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.widthIn(min = 220.dp).heightIn(min = 64.dp).semantics { contentDescription = label },
            shape = RoundedCornerShape(32.dp),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp),
            colors = if (recording) {
                ButtonDefaults.buttonColors(
                    containerColor = RoadmaxxingTheme.extraColors.surfaceRaised,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
            } else {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (recording) {
                    Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.error))
                } else {
                    Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.onPrimary, CircleShape))
                }
                Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
