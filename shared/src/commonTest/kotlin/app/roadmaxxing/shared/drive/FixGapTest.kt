package app.roadmaxxing.shared.drive

import app.roadmaxxing.shared.domain.DriveProcessor
import app.roadmaxxing.shared.domain.InMemoryDriveStore
import app.roadmaxxing.shared.domain.TraceMatcher
import app.roadmaxxing.shared.matching.MatchResult
import app.roadmaxxing.shared.model.TracePoint
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Fixes that stop arriving (battery saver, screen off) are missing data, not a stop. */
class FixGapTest {
    private val min = 60_000L

    /** 1 Hz synthetic fixes heading north from [startMs]. */
    private fun moving(startMs: Long, seconds: Int, speed: Double = 25.0, lat0: Double = 37.0): List<TracePoint> =
        (1..seconds).map { i -> TracePoint(startMs + i * 1000L, lat0 + i * speed / 111_195.0, 35.3, speed, null, 5.0) }

    private fun stationary(startMs: Long, seconds: Int, lat: Double): List<TracePoint> =
        (1..seconds).map { i -> TracePoint(startMs + i * 1000L, lat, 35.3, 0.0, null, 5.0) }

    private fun List<DriveEvent>.ended() = filterIsInstance<DriveEvent.DriveEnded>()

    @Test
    fun silentFixesInAMovingVehicleKeepTheDriveOpen() {
        val d = DriveDetector()
        d.onActivity(ActivityType.InVehicle, 0)
        val fixes = moving(0, 600)
        fixes.forEach { d.onLocation(it) }
        val lastFix = fixes.last().timeMs
        // 60 min without any fix: old code ended at 15 min with StillFallback.
        var t = lastFix
        while (t < lastFix + 60 * min) {
            t += min
            assertTrue(d.onTick(t).ended().isEmpty(), "ended at +${(t - lastFix) / min} min")
        }
        // Arrival: out-of-vehicle activity ends it at once, keeping the trace up to the last moving fix.
        val end = d.onActivity(ActivityType.OnFoot, t + 1000).ended().single()
        assertEquals(EndReason.StillWithOutOfVehicleActivity, end.reason)
        assertEquals(lastFix, end.keepToMs)
    }

    @Test
    fun silentFixesEndAtTheHardCap() {
        val d = DriveDetector()
        d.onActivity(ActivityType.InVehicle, 0)
        val fixes = moving(0, 600)
        fixes.forEach { d.onLocation(it) }
        val lastFix = fixes.last().timeMs
        assertTrue(d.onTick(lastFix + 89 * min).ended().isEmpty())
        val end = d.onTick(lastFix + 90 * min).ended().single()
        assertEquals(EndReason.StillFallback, end.reason)
        assertEquals(lastFix, end.keepToMs)
    }

    @Test
    fun stationaryFixesStillEndAtTheFallback() {
        val d = DriveDetector()
        d.onActivity(ActivityType.InVehicle, 0)
        val fixes = moving(0, 600)
        fixes.forEach { d.onLocation(it) }
        val lat = fixes.last().lat
        var ended: DriveEvent.DriveEnded? = null
        for (p in stationary(fixes.last().timeMs, 20 * 60, lat)) {
            ended = d.onLocation(p).ended().firstOrNull() ?: continue
            break
        }
        assertEquals(EndReason.StillFallback, assertNotNull(ended).reason)
        assertTrue(ended.decisionTimeMs - fixes.last().timeMs in 15 * min..16 * min)
    }

    @Test
    fun stillActivityWithoutFixesFallsBackToFifteenMinutes() {
        val d = DriveDetector()
        d.onActivity(ActivityType.InVehicle, 0)
        val fixes = moving(0, 600)
        fixes.forEach { d.onLocation(it) }
        val lastFix = fixes.last().timeMs
        assertTrue(d.onActivity(ActivityType.Still, lastFix + min).ended().isEmpty())
        assertTrue(d.onTick(lastFix + 14 * min).ended().isEmpty())
        val end = d.onTick(lastFix + 15 * min).ended().single()
        assertEquals(EndReason.StillFallback, end.reason)
        assertEquals(lastFix, end.keepToMs)
    }

    @Test
    fun inVehicleAfterStillReEnablesTheExtension() {
        val d = DriveDetector()
        d.onActivity(ActivityType.InVehicle, 0)
        val fixes = moving(0, 600)
        fixes.forEach { d.onLocation(it) }
        val lastFix = fixes.last().timeMs
        d.onActivity(ActivityType.Still, lastFix + min)
        d.onActivity(ActivityType.InVehicle, lastFix + 2 * min)
        assertTrue(d.onTick(lastFix + 30 * min).ended().isEmpty())
    }

    @Test
    fun vehicleSeenFlagSurvivesProcessRestart() {
        val store = InMemoryDriveStore()
        val first = DriveRecorder(store)
        first.onActivity(ActivityType.InVehicle, 0)
        val fixes = moving(0, 300)
        fixes.forEach { first.onLocation(it) }
        val second = DriveRecorder(store)
        assertNotNull(second.restore())
        assertEquals(null, second.onTick(fixes.last().timeMs + 30 * min).endedDriveId)
    }

    @Test
    fun driveEndedByFallbackIsMergedWithItsContinuation() = runTest {
        val store = InMemoryDriveStore()
        val recorder = DriveRecorder(store)
        recorder.onActivity(ActivityType.InVehicle, 0)
        val a = moving(0, 600)
        a.forEach { recorder.onLocation(it) }
        val endTick = a.last().timeMs + 90 * min
        val firstId = assertNotNull(recorder.onTick(endTick).endedDriveId)
        assertEquals("StillFallback", store.drive(firstId)?.endReason)
        // Next drive starts 1 s later with a short stretch that is too short on its own.
        val startB = endTick + 1000
        val secondId = assertNotNull(recorder.onActivity(ActivityType.InVehicle, startB).startedDriveId)
        val b = moving(startB, 40, lat0 = a.last().lat)
        b.forEach { recorder.onLocation(it) }
        recorder.manualStop(b.last().timeMs + 1000)

        val dispatcher = StandardTestDispatcher(testScheduler)
        var matchedSize = 0
        val processor = DriveProcessor(
            store = store,
            matcher = { TraceMatcher { t -> matchedSize = t.size; MatchResult(emptyList(), emptyList(), 0.97, 0.0) } },
            ioDispatcher = dispatcher,
            cpuDispatcher = dispatcher,
        )
        processor.processPending()
        assertEquals(DriveVerdict.Drive, store.drive(secondId)?.summary?.verdict)
        assertTrue(matchedSize >= 600 + 40, "matched $matchedSize points")
        // Idempotent: a second pass finds nothing pending and changes nothing.
        assertTrue(processor.processPending().isEmpty())
    }

    @Test
    fun arrivalEndedDriveIsNotMerged() = runTest {
        val store = InMemoryDriveStore()
        val recorder = DriveRecorder(store)
        recorder.onActivity(ActivityType.InVehicle, 0)
        val a = moving(0, 600)
        a.forEach { recorder.onLocation(it) }
        recorder.onActivity(ActivityType.OnFoot, a.last().timeMs + 4 * min)
        recorder.onTick(a.last().timeMs + 4 * min)
        val startB = a.last().timeMs + 4 * min + 1000
        val secondId = assertNotNull(recorder.onActivity(ActivityType.InVehicle, startB).startedDriveId)
        moving(startB, 40, lat0 = a.last().lat).forEach { recorder.onLocation(it) }
        recorder.manualStop(startB + 41_000)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val processor = DriveProcessor(
            store = store,
            matcher = { TraceMatcher { MatchResult(emptyList(), emptyList(), 0.97, 0.0) } },
            ioDispatcher = dispatcher,
            cpuDispatcher = dispatcher,
        )
        processor.processPending()
        assertEquals(DriveVerdict.TooShort, store.drive(secondId)?.summary?.verdict)
    }
}
