package app.roadmaxxing.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.roadmaxxing.platform.PowerSaveState
import app.roadmaxxing.platform.TrackingPlatform
import app.roadmaxxing.resources.Res
import app.roadmaxxing.resources.powersave_dismiss
import app.roadmaxxing.resources.powersave_on_body
import app.roadmaxxing.resources.powersave_on_title
import app.roadmaxxing.resources.powersave_open_settings
import app.roadmaxxing.resources.powersave_restricted_body
import app.roadmaxxing.resources.powersave_restricted_title
import app.roadmaxxing.theme.RoadmaxxingTheme
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/** Process-lifetime memory of the dismissed soft warning, shared by Explore and Profile ("per session"). */
private object PowerSaveDismissal {
    var softDismissed by mutableStateOf(false)
}

/**
 * Warning shown while a battery saver may stop or thin out background recording. [PowerSaveState.LocationRestricted]
 * is strong and cannot be dismissed; [PowerSaveState.On] is softer and can be dismissed for the session. Draws nothing
 * when the saver is off. Uses the danger token for the strong state, a plain raised surface for the soft one (the
 * Volt green stays reserved for explored roads and primary actions).
 */
@Composable
fun PowerSaveCard(modifier: Modifier = Modifier) {
    val platform = koinInject<TrackingPlatform>()
    val state by platform.powerSaveState.collectAsState()
    val restricted = state == PowerSaveState.LocationRestricted
    if (state == PowerSaveState.Off || (!restricted && PowerSaveDismissal.softDismissed)) return

    val accent = if (restricted) MaterialTheme.colorScheme.error else RoadmaxxingTheme.extraColors.textSecondary
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = RoadmaxxingTheme.extraColors.surfaceRaised,
        border = if (restricted) BorderStroke(1.dp, accent) else null,
        shadowElevation = 6.dp,
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(if (restricted) Res.string.powersave_restricted_title else Res.string.powersave_on_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (restricted) accent else MaterialTheme.colorScheme.onSurface,
            )
            SecondaryText(stringResource(if (restricted) Res.string.powersave_restricted_body else Res.string.powersave_on_body))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { platform.openBatterySettings() },
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) { Text(stringResource(Res.string.powersave_open_settings)) }
                if (!restricted) {
                    TextButton(onClick = { PowerSaveDismissal.softDismissed = true }) {
                        Text(stringResource(Res.string.powersave_dismiss), color = RoadmaxxingTheme.extraColors.textSecondary)
                    }
                }
            }
        }
    }
}
