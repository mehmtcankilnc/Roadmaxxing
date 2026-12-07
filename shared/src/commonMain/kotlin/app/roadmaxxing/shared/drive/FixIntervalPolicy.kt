package app.roadmaxxing.shared.drive

import kotlin.math.abs

/**
 * Decides how often the platform should request GPS fixes while recording (battery): 1 s normally, 2 s on a steady
 * highway stretch. Pure and platform independent; feed it every accepted fix and re-request updates only when the
 * returned interval changes.
 *
 * Rule: switch to the slow interval after [steadyWindowMs] of speed >= [enterSpeedMps] with the course staying within
 * [enterBearingSpreadDeg]; switch back to the fast interval immediately when speed drops below [exitSpeedMps] or the
 * course deviates more than [exitBearingSpreadDeg] (a turn, a bend or a slowdown). Enter and exit thresholds differ
 * (hysteresis), and the slow state must be re-earned after every fast switch, so it cannot flap.
 */
class FixIntervalPolicy(
    private val enterSpeedMps: Double = 19.4, // 70 km/h
    private val exitSpeedMps: Double = 17.0,
    private val enterBearingSpreadDeg: Double = 8.0,
    private val exitBearingSpreadDeg: Double = 15.0,
    private val steadyWindowMs: Long = 10_000L,
    val fastIntervalMs: Long = 1_000L,
    val slowIntervalMs: Long = 2_000L,
) {
    private class Sample(val timeMs: Long, val speedMps: Double, val bearingDeg: Double?)

    private val window = ArrayDeque<Sample>()
    private var slow = false

    /** Interval currently in effect. */
    val intervalMs: Long get() = if (slow) slowIntervalMs else fastIntervalMs

    fun reset() {
        window.clear()
        slow = false
    }

    /** Registers a fix and returns the interval (ms) that should be in effect from now on. */
    fun onFix(timeMs: Long, speedMps: Double?, bearingDeg: Double?): Long {
        val speed = speedMps ?: 0.0
        // A fix without speed or course carries no evidence of a steady highway run: back to the fast interval.
        if (speedMps == null || bearingDeg == null) {
            reset()
            return intervalMs
        }
        window.addLast(Sample(timeMs, speed, bearingDeg))
        // Keep a little more than the steady window so the window start can be judged.
        while (window.size > 1 && timeMs - window.first().timeMs > steadyWindowMs + slowIntervalMs) window.removeFirst()

        val spread = bearingSpread()
        if (slow) {
            if (speed < exitSpeedMps || spread > exitBearingSpreadDeg) {
                window.clear()
                window.addLast(Sample(timeMs, speed, bearingDeg))
                slow = false
            }
        } else {
            val spanMs = timeMs - window.first().timeMs
            val fastEnough = window.all { it.speedMps >= enterSpeedMps }
            if (fastEnough && spanMs >= steadyWindowMs && spread <= enterBearingSpreadDeg) slow = true
        }
        return intervalMs
    }

    /** Largest circular deviation of any bearing in the window from the newest one. */
    private fun bearingSpread(): Double {
        val last = window.last().bearingDeg ?: return 0.0
        var max = 0.0
        for (s in window) {
            val b = s.bearingDeg ?: continue
            val d = abs(((b - last + 540.0) % 360.0) - 180.0)
            if (d > max) max = d
        }
        return max
    }
}
