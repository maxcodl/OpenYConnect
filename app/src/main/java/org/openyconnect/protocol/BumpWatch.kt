package org.openyconnect.protocol

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Finds potholes and speed breakers in the phone's accelerometer: a knock up or down that stands out from the shaking of
 * the last ten seconds. Works with the phone at any angle, as gravity tells which way is up. The limits are a first guess,
 * not yet checked against real roads, and it can't tell a pothole from a speed breaker.
 */
class BumpWatch {
    private val g = DoubleArray(3)
    private val recent = DoubleArray(SMOOTH); private var n = 0
    private var startMs = 0L; private var lastMs = 0L
    private var shaking = 0.0 // mean square, m/s²
    private var overMs = 0L; private var peakMs = 0L; private var peak = 0.0

    /** A finished knock: when it was strongest and how strong (m/s²). Comes a little after it. */
    fun add(ms: Long, x: Float, y: Float, z: Float): Pair<Long, Double>? {
        val v = doubleArrayOf(x.toDouble(), y.toDouble(), z.toDouble())
        if (n == 0 || ms - lastMs !in 0..MAX_PAUSE_MS) { v.copyInto(g); recent.fill(0.0); n = 0; startMs = ms; lastMs = ms; shaking = 0.0; peak = 0.0 }
        val dt = (ms - lastMs) / 1000.0; lastMs = ms
        for (i in 0..2) g[i] += (v[i] - g[i]) * dt / (GRAVITY_S + dt)
        val len = sqrt(g.sumOf { it * it }).coerceAtLeast(1.0)
        recent[n++ % SMOOTH] = (0..2).sumOf { (v[it] - g[it]) * g[it] } / len
        val up = recent.average() // drops the engine's vibration
        // The average starts at 0: scale it up while it has seen less than its ten seconds.
        val road = shaking / (1 - exp(-(ms - startMs) / 1000.0 / ROAD_S)).coerceAtLeast(0.001)
        val limit = maxOf(LIMIT, STANDS_OUT * sqrt(road))
        if (ms - startMs >= SETTLE_MS && abs(up) >= limit) {
            overMs = ms
            if (abs(up) > peak) { peak = abs(up); peakMs = ms }
        }
        // A knock itself hardly counts as road.
        shaking += (minOf(up * up, limit * limit) - shaking) * dt / (ROAD_S + dt)
        return if (peak > 0 && ms - overMs >= SAME_MS) (peakMs to peak).also { peak = 0.0 } else null
    }

    private companion object {
        const val LIMIT = 4.0
        const val STANDS_OUT = 4.0
        const val SMOOTH = 5
        const val GRAVITY_S = 1.0
        const val ROAD_S = 10.0
        const val SETTLE_MS = 5_000L
        /** Front and rear wheel are one knock. */
        const val SAME_MS = 1_000L
        const val MAX_PAUSE_MS = 500L
    }
}
