package org.openyconnect.protocol

/**
 * Gradient boosting: small decision trees, each correcting what the ones before got wrong. Learns shapes a formula can't,
 * such as a rev range that is thirstier than its neighbours, but needs more rides for it. Speed and acceleration are put
 * into fixed steps first, so it takes about as long for 300 rides as for 10.
 */
internal class Boost(rides: List<List<Insights.Step>>) {
    /** Seconds and mL per step of speed (rows) and acceleration (columns). */
    private class Grid { val s = DoubleArray(V * A); val ml = DoubleArray(V * A) }

    private val grids = rides.map(::grid)
    private val total = Grid().also { t -> for (g in grids) for (i in t.s.indices) { t.s[i] += g.s[i]; t.ml[i] += g.ml[i] } }

    private fun grid(ride: List<Insights.Step>) = Grid().also { g ->
        for (p in ride) {
            val i = p.v.toInt().coerceIn(0, V - 1) * A + Math.floor(p.a / A_STEP + A / 2.0).toInt().coerceIn(0, A - 1)
            g.s[i] += p.dt; g.ml[i] += p.dt * p.ml
        }
    }

    /** How far that ride's fuel was above (+) or below what the other rides predict, as a share. */
    fun offWithout(ride: Int): Double? {
        val own = grids[ride]
        val guess = fit(DoubleArray(V * A) { maxOf(0.0, total.s[it] - own.s[it]) }, DoubleArray(V * A) { total.ml[it] - own.ml[it] }) ?: return null
        val ml = own.s.indices.sumOf { own.s[it] * maxOf(0.0, guess[it]) }
        return if (ml > 0) own.ml.sum() / ml - 1 else null
    }

    /** mL per second for every cell. */
    private fun fit(s: DoubleArray, ml: DoubleArray): DoubleArray? {
        val time = s.sum(); if (time <= 0) return null
        val out = DoubleArray(V * A) { ml.sum() / time }
        val left = DoubleArray(V * A) // what is still unexplained, times seconds
        repeat(TREES) {
            for (i in left.indices) left[i] = ml[i] - s[i] * out[i]
            split(s, left, out, 0, V, 0, A, DEPTH)
        }
        return out
    }

    /** One tree: cuts the rectangle where it explains most, down to [depth], and moves [out] a little towards the answer. */
    private fun split(s: DoubleArray, left: DoubleArray, out: DoubleArray, v0: Int, v1: Int, a0: Int, a1: Int, depth: Int) {
        val byV = Array(2) { DoubleArray(v1 - v0) }; val byA = Array(2) { DoubleArray(a1 - a0) }
        for (v in v0 until v1) for (a in a0 until a1) { val i = v * A + a; byV[0][v - v0] += s[i]; byV[1][v - v0] += left[i]; byA[0][a - a0] += s[i]; byA[1][a - a0] += left[i] }
        val time = byV[0].sum(); val sum = byV[1].sum()
        var best = 0.0; var cutV = -1; var cutA = -1
        if (depth > 0) for ((axis, m) in listOf(byV, byA).withIndex()) {
            var t = 0.0; var r = 0.0
            for (k in 0 until m[0].size - 1) {
                t += m[0][k]; r += m[1][k]
                if (t < MIN_S || time - t < MIN_S) continue
                val gain = r * r / t + (sum - r) * (sum - r) / (time - t) - sum * sum / time
                if (gain > best + 1e-12) { best = gain; cutV = if (axis == 0) v0 + k + 1 else -1; cutA = if (axis == 1) a0 + k + 1 else -1 }
            }
        }
        when {
            cutV >= 0 -> { split(s, left, out, v0, cutV, a0, a1, depth - 1); split(s, left, out, cutV, v1, a0, a1, depth - 1) }
            cutA >= 0 -> { split(s, left, out, v0, v1, a0, cutA, depth - 1); split(s, left, out, v0, v1, cutA, a1, depth - 1) }
            time > 0 -> { val step = RATE * sum / time; for (v in v0 until v1) for (a in a0 until a1) out[v * A + a] += step }
        }
    }

    private companion object {
        const val V = 40 // m/s
        const val A = 32; const val A_STEP = 0.25 // -4 to 4 m/s²
        const val TREES = 80; const val DEPTH = 3; const val RATE = 0.1
        /** Riding a branch must stand on, seconds. */
        const val MIN_S = 40.0
    }
}
