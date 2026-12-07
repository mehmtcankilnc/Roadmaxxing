package app.roadmaxxing.shared.drive

import kotlin.test.Test
import kotlin.test.assertEquals

class FixIntervalPolicyTest {
    private val highway = 25.0 // m/s, 90 km/h

    private fun FixIntervalPolicy.feed(fromS: Int, toS: Int, speed: Double?, bearing: Double?): Long {
        var last = intervalMs
        for (s in fromS..toS) last = onFix(s * 1000L, speed, bearing)
        return last
    }

    @Test
    fun startsFast() {
        assertEquals(1_000L, FixIntervalPolicy().intervalMs)
    }

    @Test
    fun staysFastUntilSteadyWindowElapsed() {
        val p = FixIntervalPolicy()
        assertEquals(1_000L, p.feed(0, 9, highway, 90.0))
        assertEquals(2_000L, p.feed(10, 12, highway, 90.5))
    }

    @Test
    fun slowCityOrMissingDataNeverSlows() {
        assertEquals(1_000L, FixIntervalPolicy().feed(0, 60, 12.0, 90.0))
        assertEquals(1_000L, FixIntervalPolicy().feed(0, 60, null, 90.0))
        assertEquals(1_000L, FixIntervalPolicy().feed(0, 60, highway, null))
    }

    @Test
    fun turnSwitchesBackImmediately() {
        val p = FixIntervalPolicy()
        assertEquals(2_000L, p.feed(0, 20, highway, 90.0))
        assertEquals(1_000L, p.onFix(21_000L, highway, 120.0))
    }

    @Test
    fun slowdownSwitchesBackImmediately() {
        val p = FixIntervalPolicy()
        assertEquals(2_000L, p.feed(0, 20, highway, 90.0))
        assertEquals(1_000L, p.onFix(21_000L, 10.0, 90.0))
    }

    @Test
    fun hysteresisKeepsSlowBetweenEnterAndExitThresholds() {
        val p = FixIntervalPolicy()
        assertEquals(2_000L, p.feed(0, 20, highway, 90.0))
        // 18 m/s is below the enter speed (19.4) but above the exit speed (17): stays slow.
        assertEquals(2_000L, p.onFix(21_000L, 18.0, 92.0))
    }

    @Test
    fun mustReEarnSlowAfterFastSwitch() {
        val p = FixIntervalPolicy()
        p.feed(0, 20, highway, 90.0)
        p.onFix(21_000L, 10.0, 90.0) // slowdown -> fast
        assertEquals(1_000L, p.feed(22, 28, highway, 90.0)) // only ~7 s steady again
        assertEquals(2_000L, p.feed(29, 40, highway, 90.0))
    }

    @Test
    fun bearingWrapAroundIsNotATurn() {
        val p = FixIntervalPolicy()
        for (s in 0..20) p.onFix(s * 1000L, highway, if (s % 2 == 0) 359.0 else 1.0)
        assertEquals(2_000L, p.intervalMs)
    }
}
