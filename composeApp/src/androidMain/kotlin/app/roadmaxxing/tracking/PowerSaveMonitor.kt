package app.roadmaxxing.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import app.roadmaxxing.platform.PowerSaveState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * Tracks Battery Saver. [PowerSaveState.LocationRestricted] means GPS is cut when the screen is off, which makes
 * drive recording sporadic. Also logs screen on/off while a drive is recorded (no coordinates).
 */
class PowerSaveMonitor(context: Context, private val isRecording: () -> Boolean) {
    private val app = context.applicationContext
    private val power = app.getSystemService(PowerManager::class.java)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<PowerSaveState> = _state

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> if (isRecording()) TrackingLog.log("screen on (recording)")
                Intent.ACTION_SCREEN_OFF -> if (isRecording()) TrackingLog.log("screen off (recording)")
            }
            update()
        }
    }

    init {
        TrackingLog.log("power save state: ${_state.value}")
        val filter = IntentFilter().apply {
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        app.registerReceiver(receiver, filter)
    }

    private fun update() {
        val now = read()
        val before = _state.getAndUpdate { now }
        if (before != now) TrackingLog.log("power save state: $before -> $now")
    }

    private fun read(): PowerSaveState {
        if (!power.isPowerSaveMode) return PowerSaveState.Off
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            when (power.locationPowerSaveMode) {
                PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF,
                PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF,
                PowerManager.LOCATION_MODE_FOREGROUND_ONLY,
                -> return PowerSaveState.LocationRestricted
            }
        }
        return PowerSaveState.On
    }
}
