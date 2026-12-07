package app.roadmaxxing.tracking

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import app.roadmaxxing.notify.DriveResultNotifier
import app.roadmaxxing.shared.domain.DriveProcessor
import app.roadmaxxing.shared.drive.ActivityType
import app.roadmaxxing.shared.drive.DriveRecorder
import app.roadmaxxing.shared.drive.TrackingStatus
import app.roadmaxxing.shared.drive.TrackingStatusHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Process-wide owner of the Android tracking pieces. Every call into [DriveRecorder] goes through
 * [trackingDispatcher] (one thread), so the service, the receivers and the UI never race on it.
 */
class TrackingEngine(
    context: Context,
    val recorder: DriveRecorder,
    val processor: DriveProcessor,
    val status: TrackingStatusHolder,
    private val notifier: DriveResultNotifier,
) {
    private val app = context.applicationContext
    init {
        TrackingLog.init(app)
    }

    val triggers = IdleTriggers(app)
    val powerSave = PowerSaveMonitor(app) { recorder.isRecording }
    private val prefs = app.getSharedPreferences("rmx_tracking", Context.MODE_PRIVATE)
    private val armMutex = Mutex()
    private var lastArmDoneMs = -ARM_COALESCE_MS
    private var lastArmPerms = -1

    @Volatile private var activityArmed = false
    @Volatile private var geofenceArmed = false
    val trackingDispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "rmx-tracking") }.asCoroutineDispatcher()
    val scope = CoroutineScope(SupervisorJob() + trackingDispatcher)

    /** True while "erase everything" runs: the service, receivers and triggers must not record or start anything. */
    @Volatile var discarding: Boolean = false
        private set

    /** Serialises matching with [stopAndDiscard], so erase never deletes rows under a running match. */
    private val processingLock = Mutex()

    /** Last activity transition seen, with its time (for skipping probes while the user walks). */
    @Volatile var lastActivity: Pair<ActivityType, Long>? = null
        private set

    /**
     * Called on every process start (Application.onCreate): resumes a drive the killed process left open,
     * processes drives that ended but were not matched yet, and re-arms the idle triggers.
     */
    fun onProcessStart() {
        TrackingLog.log("process start")
        registerForegroundRearm()
        scope.launch {
            val open = recorder.restore()
            if (open != null) {
                Log.i(TAG, "resuming drive $open after process restart")
                TrackingLog.log("resuming open drive $open after process start")
                DriveTrackingService.start(app, DriveTrackingService.MODE_RESUME)
            } else {
                processPendingDrives()
                armIdleTriggers()
            }
        }
    }

    /**
     * Single-flight (mutex) and coalescing: a plain re-arm (no position) that comes right after a completed one with the
     * same permissions is skipped, so process start + package-replaced + foreground re-arm log and arm once.
     * An explicit position or [force] always re-arms.
     */
    suspend fun armIdleTriggers(lat: Double? = null, lon: Double? = null, force: Boolean = false) = armMutex.withLock {
        val perms = (if (triggers.hasActivityRecognition()) 1 else 0) or
            (if (triggers.hasFineLocation() && triggers.hasBackgroundLocation()) 2 else 0)
        val now = SystemClock.elapsedRealtime()
        if (!force && lat == null && lon == null && perms == lastArmPerms && now - lastArmDoneMs < ARM_COALESCE_MS) {
            return@withLock
        }
        val ar = triggers.armActivityTransitions()
        val fence = triggers.armGeofence(lat, lon)
        activityArmed = ar
        geofenceArmed = fence
        lastArmPerms = perms
        lastArmDoneMs = SystemClock.elapsedRealtime()
        Log.i(TAG, "idle triggers armed: activity=$ar geofence=$fence")
        TrackingLog.log("idle triggers armed: activity=$ar geofence=$fence")
    }

    /**
     * Cheap and idempotent: re-arms only the triggers that are not armed yet, and only while idle. Called when the
     * app comes to the foreground (the user may have just granted permissions in system Settings, which does not
     * go through our permission callbacks) and after permission changes.
     */
    fun ensureArmed() {
        if (discarding || recorder.isRecording || status.status.value !is TrackingStatus.Idle) return
        val needActivity = !activityArmed && triggers.hasActivityRecognition()
        val needGeofence = !geofenceArmed && triggers.hasFineLocation() && triggers.hasBackgroundLocation()
        if (!needActivity && !needGeofence) return
        scope.launch {
            if (discarding || recorder.isRecording) return@launch
            armIdleTriggers()
        }
    }

    /** Re-checks the arm state every time an activity of the app starts (including returns from system Settings). */
    private fun registerForegroundRearm() {
        (app as? android.app.Application)?.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) = ensureArmed()
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityResumed(activity: android.app.Activity) {}
            override fun onActivityPaused(activity: android.app.Activity) {}
            override fun onActivityStopped(activity: android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
    }

    /** Remembers when the last drive ended, so a stale "in vehicle" report right after it cannot start a new one. */
    fun noteDriveEnded(timeMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_LAST_DRIVE_END, timeMs).apply()
    }

    suspend fun processPendingDrives() = processingLock.withLock {
        val processed = runCatching { processor.processPending() }
            .onFailure { Log.e(TAG, "processing failed; drives stay PENDING and are retried", it) }
            .getOrDefault(emptyList())
        if (processed.isNotEmpty()) {
            Log.i(TAG, "processed drives $processed")
            notifier.onDrivesProcessed(processed)
        }
    }

    /**
     * Stops the tracking service (GPS off, foreground notification gone), closes any open recording and blocks every
     * entry point until [resumeAfterDiscard]. The closed drive row is then removed by the data eraser. Waits for a
     * running match to finish first.
     */
    suspend fun stopAndDiscard() {
        discarding = true
        app.stopService(Intent(app, DriveTrackingService::class.java))
        processingLock.withLock {
            withContext(trackingDispatcher) {
                if (recorder.isRecording) recorder.manualStop(System.currentTimeMillis())
                status.set(TrackingStatus.Idle)
            }
        }
        triggers.disarmGeofence()
    }

    /** Re-enables tracking after an erase and re-arms the low-power triggers. */
    suspend fun resumeAfterDiscard() {
        withContext(trackingDispatcher) { status.set(TrackingStatus.Idle) }
        discarding = false
        armIdleTriggers(force = true)
        TrackingLog.log("tracking resumed after erase")
    }

    /** Activity transition from Play services. Starts recording on IN_VEHICLE. */
    suspend fun onActivity(type: ActivityType, timeMs: Long) = withContext(trackingDispatcher) {
        if (discarding) return@withContext
        lastActivity = type to timeMs
        TrackingLog.log("activity enter $type (recording=${recorder.isRecording})")
        if (recorder.isRecording) {
            // The running service sees the activity through the recorder on its next fix/tick.
            val update = recorder.onActivity(type, timeMs)
            if (update.endedDriveId != null) {
                noteDriveEnded()
                app.startService(Intent(app, DriveTrackingService::class.java).setAction(DriveTrackingService.ACTION_ENDED))
            }
        } else if (type == ActivityType.InVehicle) {
            val endMs = prefs.getLong(KEY_LAST_DRIVE_END, 0L)
            val now = System.currentTimeMillis()
            when {
                // The report describes a moment before our last drive ended: it is the old drive echoing back.
                timeMs <= endMs && now - endMs < STALE_VEHICLE_WINDOW_MS -> {
                    TrackingLog.log("stale InVehicle ignored (event before last drive end)")
                    Log.i(TAG, "stale InVehicle ignored")
                }
                // Shortly after a drive ended even a fresh report is weak evidence (parking, switching seats):
                // let speed confirm it with a probe instead of starting a drive on the activity alone.
                now - endMs < STALE_VEHICLE_WINDOW_MS ->
                    DriveTrackingService.start(app, DriveTrackingService.MODE_PROBE)
                else -> DriveTrackingService.start(app, DriveTrackingService.MODE_ACTIVITY)
            }
        } else {
            recorder.onActivity(type, timeMs)
        }
    }

    /** The stationary geofence was left: probe with GPS unless the user is known to be on foot. */
    suspend fun onGeofenceExit(lat: Double?, lon: Double?, timeMs: Long) = withContext(trackingDispatcher) {
        if (discarding) return@withContext
        TrackingLog.log("geofence exit (recording=${recorder.isRecording}, status=${status.status.value::class.simpleName})")
        if (recorder.isRecording || status.status.value !is TrackingStatus.Idle) return@withContext
        val act = lastActivity
        val onFootRecently = act != null && act.first.isOutOfVehicle && timeMs - act.second < ON_FOOT_SKIP_MS
        if (onFootRecently) {
            Log.i(TAG, "geofence exit while on foot: re-arming without probe")
            armIdleTriggers(lat, lon)
        } else {
            DriveTrackingService.start(app, DriveTrackingService.MODE_PROBE)
        }
    }

    companion object {
        private const val TAG = "RmxTracking"
        private const val ARM_COALESCE_MS = 10_000L
        private const val ON_FOOT_SKIP_MS = 10 * 60_000L
        private const val STALE_VEHICLE_WINDOW_MS = 2 * 60_000L
        private const val KEY_LAST_DRIVE_END = "last_drive_end_ms"
    }
}
