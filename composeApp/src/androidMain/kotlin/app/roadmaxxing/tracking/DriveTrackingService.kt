package app.roadmaxxing.tracking

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import app.roadmaxxing.resources.Res
import android.os.SystemClock
import app.roadmaxxing.platform.PowerSaveState
import app.roadmaxxing.resources.notification_battery_saver_warning
import app.roadmaxxing.resources.notification_channel_drive
import app.roadmaxxing.resources.notification_probing_text
import app.roadmaxxing.resources.notification_probing_title
import app.roadmaxxing.resources.notification_processing_title
import app.roadmaxxing.resources.notification_recording_text
import app.roadmaxxing.resources.notification_recording_title
import app.roadmaxxing.shared.drive.ActivityType
import app.roadmaxxing.shared.drive.FixIntervalPolicy
import app.roadmaxxing.shared.drive.RecorderUpdate
import app.roadmaxxing.shared.drive.TrackingStatus
import app.roadmaxxing.shared.model.TracePoint
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.koin.android.ext.android.inject

/**
 * Location foreground service. Runs only while a drive is recorded (1 s high-accuracy fixes) or during a short
 * probe after a low-power trigger. When no drive is recorded the service is stopped and no GPS request is open.
 */
class DriveTrackingService : Service() {

    private val engine: TrackingEngine by inject()

    private lateinit var fused: FusedLocationProviderClient
    private lateinit var looperThread: HandlerThread
    private var updatesOn = false
    private var tickJob: Job? = null
    private var probeStartedMs: Long? = null
    private var lastFix: Location? = null
    private var pointCount = 0
    private var finishing = false
    private lateinit var texts: Texts
    private var powerJob: Job? = null
    @Volatile private var powerState = PowerSaveState.Off

    // Event log bookkeeping (counts and times only, no positions).
    private var minuteStartMs = 0L
    private var minuteFixes = 0
    private var lastFixElapsedMs = 0L
    private var gapLogged = false

    // Adaptive GPS interval: 1 s normally, 2 s on a steady highway run (see FixIntervalPolicy).
    private val intervalPolicy = FixIntervalPolicy()
    private var requestedIntervalMs = FixIntervalPolicy().fastIntervalMs

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val fixes = result.locations.toList()
            engine.scope.launch { fixes.forEach { onFix(it) } }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
        looperThread = HandlerThread("rmx-location").also { it.start() }
        texts = runBlocking { Texts.load() }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, texts.channel, NotificationManager.IMPORTANCE_LOW))
        // Re-post the recording notification when Battery Saver turns on/off mid-drive.
        powerJob = engine.scope.launch {
            engine.powerSave.state.collect { state ->
                powerState = state
                if (!finishing && !engine.discarding && engine.recorder.isRecording) {
                    goForeground(texts.recordingTitle, recordingText())
                }
            }
        }
    }

    private fun recordingText(): String =
        if (powerState == PowerSaveState.LocationRestricted) texts.batterySaverWarning else texts.recordingText

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val mode = intent?.getStringExtra(EXTRA_MODE) ?: MODE_RESUME // null intent = sticky restart after process death
        val action = intent?.action
        TrackingLog.log("service start mode=$mode action=${action ?: "-"}")
        if (!goForeground(if (mode == MODE_PROBE) texts.probingTitle else texts.recordingTitle,
                if (mode == MODE_PROBE) texts.probingText else recordingText())
        ) {
            TrackingLog.log("service cannot go foreground (refused by system)")
            stopSelf()
            return START_NOT_STICKY
        }
        if (engine.discarding) {
            // "Erase everything" is running: satisfy startForeground, then leave without recording.
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        engine.scope.launch {
            when {
                action == ACTION_ENDED -> finishDrive()
                action == ACTION_MANUAL_STOP -> handle(engine.recorder.manualStop(System.currentTimeMillis()))
                else -> begin(mode)
            }
        }
        return START_STICKY
    }

    /** Runs on the tracking thread. */
    private fun begin(mode: String) {
        finishing = false
        when (mode) {
            MODE_PROBE -> if (!engine.recorder.isRecording) {
                probeStartedMs = System.currentTimeMillis()
                engine.status.set(TrackingStatus.Probing(probeStartedMs!!))
            }
            MODE_ACTIVITY -> handle(engine.recorder.onActivity(ActivityType.InVehicle, System.currentTimeMillis()))
            MODE_MANUAL -> handle(engine.recorder.manualStart(System.currentTimeMillis()))
            MODE_RESUME -> {
                if (engine.recorder.restore() == null) {
                    // Nothing to resume (e.g. sticky restart after the drive had ended): only finish pending work.
                    engine.scope.launch { finishDrive() }
                    return
                }
            }
        }
        if (engine.recorder.isRecording) publishRecording()
        startUpdates()
        startTicks()
    }

    @SuppressLint("MissingPermission")
    private fun startUpdates() {
        if (updatesOn) return
        if (requestUpdates(requestedIntervalMs)) {
            updatesOn = true
            Log.i(TAG, "high-accuracy updates ON (${requestedIntervalMs} ms)")
            TrackingLog.log("gps updates on (${requestedIntervalMs / 1000}s)")
        }
    }

    /** (Re)requests updates at [intervalMs]; re-requesting with the same callback replaces the running request. */
    @SuppressLint("MissingPermission")
    private fun requestUpdates(intervalMs: Long): Boolean {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(intervalMs)
            .setWaitForAccurateLocation(false)
            .build()
        return try {
            fused.requestLocationUpdates(request, callback, looperThread.looper)
            true
        } catch (e: SecurityException) {
            Log.e(TAG, "no location permission", e)
            TrackingLog.log("no location permission: cannot start gps")
            engine.scope.launch { finishDrive() }
            false
        }
    }

    /** Feeds the policy and re-requests updates only when the wanted interval changed. */
    private fun adaptInterval(loc: Location, previous: Location?) {
        if (!updatesOn || !engine.recorder.isRecording) return
        val bearing = when {
            loc.hasBearing() -> loc.bearing.toDouble()
            previous != null && loc.distanceTo(previous) > MIN_DERIVED_BEARING_M -> previous.bearingTo(loc).toDouble().let { (it + 360.0) % 360.0 }
            else -> null
        }
        val wanted = intervalPolicy.onFix(loc.time, if (loc.hasSpeed()) loc.speed.toDouble() else null, bearing)
        if (wanted != requestedIntervalMs && requestUpdates(wanted)) {
            requestedIntervalMs = wanted
            TrackingLog.log("gps interval -> ${wanted / 1000}s")
        }
    }

    private fun stopUpdates() {
        if (!updatesOn) return
        fused.removeLocationUpdates(callback)
        updatesOn = false
        intervalPolicy.reset()
        requestedIntervalMs = intervalPolicy.fastIntervalMs
        Log.i(TAG, "high-accuracy updates OFF")
        TrackingLog.log("gps updates off")
    }

    private fun startTicks() {
        if (tickJob?.isActive == true) return
        tickJob = engine.scope.launch {
            while (isActive) {
                delay(TICK_MS)
                if (engine.discarding) continue
                val now = System.currentTimeMillis()
                if (engine.recorder.isRecording && lastFixElapsedMs != 0L && !gapLogged) {
                    val gapS = (SystemClock.elapsedRealtime() - lastFixElapsedMs) / 1000
                    if (gapS > GAP_LOG_S) {
                        gapLogged = true
                        TrackingLog.log("fix gap > ${GAP_LOG_S}s while recording (ongoing, ${gapS}s, power=$powerState)")
                    }
                }
                handle(engine.recorder.onTick(now))
                val probe = probeStartedMs
                if (!engine.recorder.isRecording && probe != null && now - probe > PROBE_MS) {
                    Log.i(TAG, "probe ended: no drive")
                    finishDrive()
                }
            }
        }
    }

    private fun onFix(loc: Location) {
        if (finishing || engine.discarding) return
        val previous = lastFix
        lastFix = loc
        if (previous == null && engine.recorder.isRecording) {
            TrackingLog.log("first fix: hasSpeed=${loc.hasSpeed()} hasBearing=${loc.hasBearing()} hasAccuracy=${loc.hasAccuracy()}")
        }
        logFixStats()
        val point = TracePoint(
            timeMs = loc.time,
            lat = loc.latitude,
            lon = loc.longitude,
            speedMps = if (loc.hasSpeed()) loc.speed.toDouble() else null,
            bearingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else null,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
        )
        handle(engine.recorder.onLocation(point))
        adaptInterval(loc, previous)
        if (engine.recorder.isRecording) {
            pointCount++
            if (pointCount % 10 == 0) publishRecording()
        }
    }

    /** Counts fixes per minute and logs gaps. Only while recording; never logs positions. */
    private fun logFixStats() {
        if (!engine.recorder.isRecording) return
        val nowEl = SystemClock.elapsedRealtime()
        if (lastFixElapsedMs != 0L) {
            val gapS = (nowEl - lastFixElapsedMs) / 1000
            if (gapS > GAP_LOG_S) TrackingLog.log("fix gap ended after ${gapS}s (power=$powerState)")
        }
        lastFixElapsedMs = nowEl
        gapLogged = false
        if (minuteStartMs == 0L) minuteStartMs = nowEl
        minuteFixes++
        if (nowEl - minuteStartMs >= 60_000L) {
            TrackingLog.log("fixes in last minute: $minuteFixes")
            minuteStartMs = nowEl
            minuteFixes = 0
        }
    }

    private fun handle(update: RecorderUpdate) {
        if (engine.discarding) return
        if (update.startedDriveId != null) {
            Log.i(TAG, "drive ${update.startedDriveId} started")
            TrackingLog.log("drive ${update.startedDriveId} started (power=$powerState)")
            minuteStartMs = 0L
            minuteFixes = 0
            lastFixElapsedMs = SystemClock.elapsedRealtime()
            gapLogged = false
            probeStartedMs = null
            pointCount = 0
            publishRecording()
            goForeground(texts.recordingTitle, recordingText())
            startUpdates()
            startTicks()
        }
        if (update.endedDriveId != null) {
            Log.i(TAG, "drive ${update.endedDriveId} ended")
            TrackingLog.log("drive ${update.endedDriveId} ended")
            engine.noteDriveEnded()
            lastFixElapsedMs = 0L
            engine.scope.launch { finishDrive() }
        }
    }

    private fun publishRecording() {
        val id = engine.recorder.currentDriveId ?: return
        engine.status.set(TrackingStatus.Recording(id, System.currentTimeMillis(), pointCount))
    }

    /** Stops GPS, matches pending drives, re-arms the idle triggers at the last position and stops the service. */
    private suspend fun finishDrive() {
        if (finishing) return
        finishing = true
        stopUpdates()
        tickJob?.cancel()
        probeStartedMs = null
        goForeground(texts.processingTitle, null)
        engine.status.set(TrackingStatus.Processing(-1))
        engine.processPendingDrives()
        val fix = lastFix
        engine.armIdleTriggers(fix?.latitude, fix?.longitude)
        engine.status.set(TrackingStatus.Idle)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun goForeground(title: String, text: String?): Boolean = try {
        startForeground(NOTIFICATION_ID, notification(title, text), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        true
    } catch (e: Exception) {
        // ForegroundServiceStartNotAllowedException (background start without exemption) or SecurityException
        // (location FGS from background without "Allow all the time").
        Log.e(TAG, "cannot start location foreground service", e)
        false
    }

    private fun notification(title: String, text: String?): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .apply { if (text != null) setContentText(text) }
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        TrackingLog.log("service stop")
        powerJob?.cancel()
        stopUpdates()
        tickJob?.cancel()
        looperThread.quitSafely()
        if (!engine.recorder.isRecording) engine.status.set(TrackingStatus.Idle)
        super.onDestroy()
    }

    private class Texts(
        val channel: String,
        val recordingTitle: String,
        val recordingText: String,
        val probingTitle: String,
        val probingText: String,
        val processingTitle: String,
        val batterySaverWarning: String,
    ) {
        companion object {
            suspend fun load() = Texts(
                channel = getString(Res.string.notification_channel_drive),
                recordingTitle = getString(Res.string.notification_recording_title),
                recordingText = getString(Res.string.notification_recording_text),
                probingTitle = getString(Res.string.notification_probing_title),
                probingText = getString(Res.string.notification_probing_text),
                processingTitle = getString(Res.string.notification_processing_title),
                batterySaverWarning = getString(Res.string.notification_battery_saver_warning),
            )
        }
    }

    companion object {
        private const val TAG = "RmxService"
        private const val CHANNEL_ID = "drive_recording"
        private const val NOTIFICATION_ID = 1001
        private const val MIN_DERIVED_BEARING_M = 5f
        private const val TICK_MS = 5_000L
        private const val GAP_LOG_S = 30L

        /** A probe that has not turned into a drive after this long stops GPS again. */
        private const val PROBE_MS = 120_000L

        const val EXTRA_MODE = "mode"
        const val MODE_PROBE = "probe"
        const val MODE_ACTIVITY = "activity"
        const val MODE_MANUAL = "manual"
        const val MODE_RESUME = "resume"
        const val ACTION_ENDED = "app.roadmaxxing.action.DRIVE_ENDED"
        const val ACTION_MANUAL_STOP = "app.roadmaxxing.action.MANUAL_STOP"

        /** Starts the service in [mode]. Only call from a context that may start a foreground service. */
        fun start(context: Context, mode: String): Boolean = try {
            context.startForegroundService(Intent(context, DriveTrackingService::class.java).putExtra(EXTRA_MODE, mode))
            true
        } catch (e: Exception) {
            Log.e(TAG, "startForegroundService($mode) refused", e)
            false
        }

        fun manualStop(context: Context) {
            context.startService(Intent(context, DriveTrackingService::class.java).setAction(ACTION_MANUAL_STOP))
        }
    }
}
