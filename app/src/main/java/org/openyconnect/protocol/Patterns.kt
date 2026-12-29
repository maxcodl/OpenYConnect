package org.openyconnect.protocol

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.random.Random

/** Patterns found in the rides without anyone naming examples first (unsupervised learning), on the phone. */
object Patterns {
    /** A place where the phone felt a bump on [hits] of the [passes] rides that came by. */
    data class Spot(val lat: Double, val lon: Double, val hits: Int, val passes: Int)

    /** One kind of riding: average speed, share of it standing, its share of all time and fuel, and its economy. */
    data class Style(val kmh: Double, val standing: Double, val time: Double, val fuel: Double, val kmPerL: Double)

    /** GPS is a few metres off, and a bump's place is worked out from fixes 2 s apart. */
    private const val SAME_PLACE_M = 30.0
    private const val MIN_RIDES = 2

    /**
     * Groups bumps by place. One knock may be the phone moving in a pocket; the same place on several rides, and on at
     * least half of those that passed it, is most likely the road.
     */
    fun spots(trips: List<Trip>): List<Spot> {
        class Group(var lat: Double, var lon: Double) { var n = 1; val rides = HashSet<Long>() }
        val groups = ArrayList<Group>()
        for (t in trips) for (e in t.events) {
            if (e[1] != JoltWatch.BUMP) continue
            val (lat, lon) = t.placeAt(e[0]) ?: continue
            val near = groups.minByOrNull { metres(it.lat, it.lon, lat, lon) }?.takeIf { metres(it.lat, it.lon, lat, lon) <= SAME_PLACE_M }
            val g = near?.also { it.n++; it.lat += (lat - it.lat) / it.n; it.lon += (lon - it.lon) / it.n } ?: Group(lat, lon).also { groups += it }
            g.rides += t.start
        }
        return groups.filter { it.rides.size >= MIN_RIDES }.mapNotNull { g ->
            val passes = trips.count { t -> t.start in g.rides || t.track.any { metres(g.lat, g.lon, it[1] / 1e5, it[2] / 1e5) <= SAME_PLACE_M } }
            Spot(g.lat, g.lon, g.rides.size, passes).takeIf { it.hits * 2 >= it.passes }
        }.sortedByDescending { it.hits }
    }

    private fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double) =
        hypot(lat2 - lat1, (lon2 - lon1) * cos(Math.toRadians(lat1))) * 111_000

    private const val KINDS = 3
    private const val WINDOW_S = 60.0
    private const val MIN_WINDOWS = 60
    private const val MIN_IN_KIND = 5

    /** A minute of riding: average km/h, share standing, how much the speed changes, top km/h. */
    private class Minute(val x: DoubleArray, val s: Double, val m: Double, val ml: Double)

    /**
     * Sorts the minutes ridden into [KINDS] kinds (k-means), slowest first. On the first 68 minutes of Aerox 155 rides three
     * was the most that came out the same from nearly every start. Null with under an hour, or if the kinds hardly differ.
     */
    fun styles(trips: List<Trip>): List<Style>? {
        val all = trips.flatMap(::minutes)
        if (all.size < MIN_WINDOWS) return null
        // Every measure counts the same, whatever its unit.
        val dims = all[0].x.indices
        val mean = dims.map { d -> all.sumOf { it.x[d] } / all.size }
        val sd = dims.map { d -> Math.sqrt(all.sumOf { (it.x[d] - mean[d]).let { v -> v * v } } / all.size).coerceAtLeast(1e-9) }
        val z = all.map { p -> DoubleArray(p.x.size) { (p.x[it] - mean[it]) / sd[it] } }
        val random = Random(1) // the same rides always give the same answer
        val kind = (1..10).map { kMeans(z, random) }.minBy { it.second }.first
        val total = all.sumOf { it.s }; val fuel = all.sumOf { it.ml }
        val styles = all.indices.groupBy { kind[it] }.values.map { ix ->
            val g = ix.map(all::get); val s = g.sumOf { it.s }; val ml = g.sumOf { it.ml }; val m = g.sumOf { it.m }
            Style(m / s * 3.6, g.sumOf { it.x[1] } / g.size, s / total, ml / fuel, if (ml > 0) m / ml else 0.0) to g.size
        }.sortedBy { it.first.kmh }
        val apart = styles.zipWithNext().all { (a, b) -> b.first.kmh >= 1.5 * a.first.kmh }
        return if (styles.size == KINDS && apart && styles.all { it.second >= MIN_IN_KIND }) styles.map { it.first } else null
    }

    private fun minutes(t: Trip): List<Minute> {
        val out = ArrayList<Minute>(); val cur = ArrayList<Insights.Step>(); var s = 0.0
        for (p in Insights.steps(t)) {
            cur += p; s += p.dt
            if (s < WINDOW_S) continue
            out += Minute(doubleArrayOf(cur.sumOf { it.v } / cur.size * 3.6, cur.count { it.v < 0.6 }.toDouble() / cur.size, cur.sumOf { abs(it.a) } / cur.size, cur.maxOf { it.v } * 3.6),
                s, cur.sumOf { it.dt * it.v }, cur.sumOf { it.dt * it.ml })
            cur.clear(); s = 0.0
        }
        return out
    }

    /** Group of each point, and how far the points are from their group's middle in all. */
    private fun kMeans(z: List<DoubleArray>, random: Random): Pair<IntArray, Double> {
        fun d(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += (a[i] - b[i]) * (a[i] - b[i]); return s }
        // Far-apart starting points find good groups more often.
        val mid = arrayListOf(z[random.nextInt(z.size)])
        while (mid.size < KINDS) {
            val far = z.map { p -> mid.minOf { d(p, it) } }
            var r = random.nextDouble() * far.sum()
            mid += z[far.indexOfFirst { r -= it; r <= 0 }.coerceAtLeast(0)]
        }
        val of = IntArray(z.size) { -1 }
        repeat(50) {
            var moved = false
            for (i in z.indices) { val k = mid.indices.minBy { d(z[i], mid[it]) }; if (of[i] != k) { of[i] = k; moved = true } }
            if (!moved) return@repeat
            for (k in mid.indices) { val g = z.indices.filter { of[it] == k }; if (g.isNotEmpty()) mid[k] = DoubleArray(z[0].size) { c -> g.sumOf { z[it][c] } / g.size } }
        }
        return of to z.indices.sumOf { d(z[it], mid[of[it]]) }
    }
}
