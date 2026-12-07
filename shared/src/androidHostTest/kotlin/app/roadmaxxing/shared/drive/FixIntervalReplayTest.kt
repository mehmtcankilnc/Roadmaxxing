package app.roadmaxxing.shared.drive

import app.roadmaxxing.shared.matching.RoadMatcher
import app.roadmaxxing.shared.model.TracePoint
import app.roadmaxxing.shared.region.RegionPack
import app.roadmaxxing.shared.testdata.TestData
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Replays the Adana GPX routes through [FixIntervalPolicy] as the platform would (fixes are only delivered at the
 * policy's interval) and checks that the matched result stays close to the full 1 Hz result.
 */
class FixIntervalReplayTest {

    private fun thin(trace: List<TracePoint>): Pair<List<TracePoint>, Int> {
        val policy = FixIntervalPolicy()
        val kept = ArrayList<TracePoint>()
        var slowFixes = 0
        for (p in trace) {
            val last = kept.lastOrNull()
            if (last != null && p.timeMs - last.timeMs < policy.intervalMs - 100) continue
            kept += p
            if (policy.onFix(p.timeMs, p.speedMps, p.bearingDeg) == policy.slowIntervalMs) slowFixes++
        }
        return kept to slowFixes
    }

    @Test
    fun matchingStaysAccurateWhenHighwayIsRecordedAtTwoSeconds() {
        val pack = RegionPack(TestData.packSource("test-data/regions/adana"))
        var anySlow = false
        for (route in listOf("main-roads", "intercity")) {
            for (file in listOf("$route.gpx", "$route.noisy.gpx")) {
                val full = TestData.readGpx(file)
                val (thinned, slow) = thin(full)
                if (slow > 0) anySlow = true
                val base = RoadMatcher(pack).match(full).driven.map { it.segmentId }.toSet()
                val got = RoadMatcher(pack).match(thinned).driven.map { it.segmentId }.toSet()
                val recall = base.intersect(got).size.toDouble() / base.size.coerceAtLeast(1)
                val extra = (got - base).size.toDouble() / got.size.coerceAtLeast(1)
                println("$file: fixes ${full.size} -> ${thinned.size} (slow-interval fixes $slow), recall vs 1 Hz %.3f, extra %.3f".format(recall, extra))
                assertTrue(recall >= 0.97, "$file recall vs 1 Hz fell to $recall")
                assertTrue(extra <= 0.03, "$file extra segments $extra")
            }
        }
        println("any 2 s stretch seen: $anySlow")
    }
}
