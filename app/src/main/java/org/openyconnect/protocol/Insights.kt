package org.openyconnect.protocol

import kotlin.math.abs

/**
 * What the recorded rides say about riding and the scooter. Everything is learned on the phone from its own rides, and
 * again from scratch whenever they change: small least-squares models of how much fuel and engine load a moment needs,
 * given speed and acceleration. For fuel, boosted trees ([Boost]) compete with the formula, and the better one is used. Checked on 11 Aerox 155 rides (25 km), each hidden from the model that judged it: fuel
 * was 7 % off on average for rides over 1 km, against 10 % when going by distance alone.
 */
object Insights {
    enum class Doing { STANDING, SPEEDING_UP, STEADY, SLOWING }
    enum class Kind { FUEL, LOAD, COOLANT, VOLTS }

    /** Shares of the fuel and of the time with the engine running, 0..1. */
    data class Part(val doing: Doing, val fuel: Double, val time: Double)
    /** Steady speeds (km/h) that take the least fuel, and the fastest range ridden enough to compare. Measured, not modelled. */
    data class Best(val from: Int, val to: Int, val kmPerL: Double, val fastFrom: Int?, val fastKmPerL: Double?)
    /** A lasting change for the worse. Fuel and load: 1.0 = usual; coolant °C; battery V. */
    data class Drift(val kind: Kind, val now: Double, val usual: Double)

    class Report(
        /** Distance with all readings recorded. */
        val knownKm: Double,
        /** Average miss when guessing the fuel of a ride the model hasn't seen; null while it can't be trusted. */
        val fuelError: Double?,
        /** Ride start to fuel used against what such riding usually takes (0.1 = 10 % more). Empty while [fuelError] is null. */
        val fuelVsUsual: Map<Long, Double>,
        val best: Best?,
        val drifts: List<Drift>,
        /** False until enough rides show what is normal for this scooter. */
        val watching: Boolean,
        /** Distance still to ride before that. */
        val learnKm: Double,
        /** Kinds of riding, slowest first; null until they can be told apart. */
        val styles: List<Patterns.Style>? = null,
        val spots: List<Patterns.Spot> = emptyList(),
        /** Average miss of the formula and of boosted trees ([Boost]) on hidden rides; null with too few rides. */
        val formulaError: Double? = null, val treesError: Double? = null,
        /** Whether [fuelVsUsual] comes from the trees. */
        val byTrees: Boolean = false,
    )

    const val LEARN_KM = 200.0
    /** Rides looked at, newest first: keeps it quick, and follows the scooter as it ages. */
    private const val MAX_RIDES = 300
    private const val MIN_RIDE_KM = 1.0
    private const val MIN_RIDES = 5
    private const val MAX_ERROR = 0.12
    private const val CLEARLY = 0.85
    private const val LEAD = 0.01
    private const val RECENT = 3
    private const val BASE_RIDES = 10
    private const val WARM_C = 70

    /** The engine running between two trace rows; [v] m/s, [a] m/s², [ml] fuel per second. */
    internal class Step(val dt: Double, val v: Double, val a: Double, val ml: Double, val load: Double, val warm: Boolean, val coolant: Int, val volts: Double) {
        private val x = v / 10
        val fuelX get() = doubleArrayOf(1.0, x, x * x * x, maxOf(a, 0.0) * x, maxOf(-a, 0.0) * x)
        val loadX get() = doubleArrayOf(1.0, x, x * x, maxOf(a, 0.0) * x, maxOf(-a, 0.0) * x)
        /** Warm and moving: comparable from ride to ride. */
        val fair get() = warm && v > 2
    }

    internal fun steps(t: Trip): List<Step> = t.trace.zipWithNext().mapNotNull { (p, q) ->
        val dt = (q[0] - p[0]).toDouble()
        if (p.size <= Trip.FUEL || dt !in 0.5..5.0 || p[Trip.RPM] == 0 || q[Trip.RPM] == 0) return@mapNotNull null
        fun mid(c: Int) = (p[c] + q[c]) / 2.0
        Step(dt, mid(Trip.SPEED) / 3.6, (q[Trip.SPEED] - p[Trip.SPEED]) / 3.6 / dt, mid(Trip.FUEL) / 360, mid(Trip.LOAD),
            mid(Trip.COOLANT) >= WARM_C, q[Trip.COOLANT], q[Trip.VOLTS] / 10.0)
    }

    /** Where the fuel went, straight from the readings. Null without any. */
    fun split(trips: List<Trip>): List<Part>? {
        val all = trips.flatMap(::steps)
        val fuel = all.sumOf { it.dt * it.ml }; val time = all.sumOf { it.dt }
        if (fuel <= 0) return null
        val by = all.groupBy { when { it.v < 0.6 -> Doing.STANDING; it.a > 0.5 -> Doing.SPEEDING_UP; it.a < -0.5 -> Doing.SLOWING; else -> Doing.STEADY } }
        return Doing.entries.map { d -> by[d].orEmpty().let { s -> Part(d, s.sumOf { it.dt * it.ml } / fuel, s.sumOf { it.dt } / time) } }
    }

    fun report(trips: List<Trip>): Report {
        val latest = trips.sortedByDescending { it.start }.take(MAX_RIDES).reversed()
        val rides = latest.map { it to steps(it) }.filter { it.second.isNotEmpty() }
        val km = rides.sumOf { it.first.distanceKm }
        // Each ride is judged by a model that learned from all the others.
        val long = rides.indices.filter { rides[it].first.distanceKm >= MIN_RIDE_KM }
        fun judge(off: (Int) -> Double?) = long.mapNotNull { i -> off(i)?.let { rides[i].first.start to it } }.toMap()
        fun miss(off: Map<Long, Double>) = if (long.size < MIN_RIDES) null else off.values.map(::abs).average()
        val data = rides.map { it.second }
        val formula = Model(data, { it.fuelX }, { it.ml }).let { m -> judge { m.off(data[it], it) } }
        val trees = Boost(data).let { b -> judge(b::offWithout) }
        val fErr = miss(formula); val tErr = miss(trees)
        // A small lead can be luck, so the simpler one stays until it is clearly beaten.
        val byTrees = fErr != null && tErr != null && tErr < CLEARLY * fErr && fErr - tErr >= LEAD
        val off = if (byTrees) trees else formula
        val error = (if (byTrees) tErr else fErr)?.takeIf { it <= MAX_ERROR }
        val fair = rides.map { it.second.filter(Step::fair) }.filter { s -> s.sumOf { it.dt } >= 120 }
        val watching = km >= LEARN_KM && fair.size >= BASE_RIDES + RECENT
        return Report(km, error, if (error == null) emptyMap() else off, best(rides.flatMap { it.second }),
            if (watching) drifts(fair) else emptyList(), watching, maxOf(0.0, LEARN_KM - km),
            Patterns.styles(latest), Patterns.spots(latest), fErr, tErr, byTrees)
    }

    private fun best(all: List<Step>): Best? {
        val bands = all.filter { abs(it.a) <= 0.3 && it.v * 3.6 >= 10 }.groupBy { (it.v * 3.6).toInt() / 10 * 10 }
            .filterValues { s -> s.sumOf { it.dt } >= 60 && s.sumOf { it.dt * it.ml } > 0 }
            .mapValues { (_, s) -> s.sumOf { it.dt * it.v } / s.sumOf { it.dt * it.ml } }
        if (bands.size < 2) return null
        val (at, top) = bands.maxBy { it.value }
        fun good(b: Int) = (bands[b] ?: 0.0) >= top * 0.97 // as good as the best, given how rough this is
        var from = at; while (good(from - 10)) from -= 10
        var to = at; while (good(to + 10)) to += 10
        val fast = bands.keys.max().takeIf { it > to }
        return Best(from, to + 10, top, fast, fast?.let(bands::getValue))
    }

    /** The last [RECENT] rides against the ones before: the middle one has to be clearly off, and all of them to the bad side. */
    private fun drifts(rides: List<List<Step>>): List<Drift> {
        val base = rides.dropLast(RECENT); val now = rides.takeLast(RECENT)
        fun check(kind: Kind, floor: Double, bad: Int, was: List<Double>, new: List<Double>, plus: Double = 0.0): Drift? {
            val usual = median(was)
            val limit = maxOf(floor, 2 * 1.48 * median(was.map { abs(it - usual) }))
            val worse = new.map { (it - usual) * bad }
            return if (median(worse) >= limit && worse.all { it >= limit / 2 }) Drift(kind, median(new) + plus, usual + plus) else null
        }
        fun modelled(kind: Kind, floor: Double, x: (Step) -> DoubleArray, y: (Step) -> Double): Drift? {
            val m = Model(base, x, y)
            return check(kind, floor, 1, base.mapIndexedNotNull { i, s -> m.off(s, i) }, now.map { m.off(it) ?: 0.0 }, plus = 1.0)
        }
        fun List<Step>.mid(f: (Step) -> Double) = median(map(f))
        return listOfNotNull(
            modelled(Kind.FUEL, 0.12, { it.fuelX }, { it.ml }),
            modelled(Kind.LOAD, 0.10, { it.loadX }, { it.load }),
            check(Kind.COOLANT, 5.0, 1, base.map { s -> s.mid { it.coolant.toDouble() } }, now.map { s -> s.mid { it.coolant.toDouble() } }),
            check(Kind.VOLTS, 0.3, -1, base.map { s -> s.mid(Step::volts) }, now.map { s -> s.mid(Step::volts) }),
        )
    }

    private fun median(l: List<Double>) = l.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

    /** Least squares over all [rides], weighted by time. Keeps each ride's sums, so leaving one out again costs next to nothing. */
    private class Model(rides: List<List<Step>>, private val x: (Step) -> DoubleArray, private val y: (Step) -> Double) {
        private val sums = rides.map { s ->
            Array(N) { DoubleArray(N + 1) }.also { m ->
                for (p in s) { val f = x(p); val t = y(p); for (i in 0 until N) { for (j in 0 until N) m[i][j] += p.dt * f[i] * f[j]; m[i][N] += p.dt * f[i] * t } }
            }
        }
        private val total = Array(N) { i -> DoubleArray(N + 1) { j -> sums.sumOf { it[i][j] } } }

        /** How far [ride] was above (+) or below its prediction, as a share; [without] = index of a ride the model must not know. */
        fun off(ride: List<Step>, without: Int? = null): Double? {
            val c = solve(Array(N) { i -> DoubleArray(N + 1) { j -> total[i][j] - (without?.let { sums[it][i][j] } ?: 0.0) } }) ?: return null
            val guess = ride.sumOf { p -> x(p).let { f -> p.dt * maxOf(0.0, (0 until N).sumOf { c[it] * f[it] }) } }
            return if (guess > 0) ride.sumOf { it.dt * y(it) } / guess - 1 else null
        }

        private fun solve(m: Array<DoubleArray>): DoubleArray? {
            for (i in 1 until N) m[i][i] += 1.0 // keeps coefficients tame while there is little to learn from
            for (i in 0 until N) {
                val p = (i until N).maxBy { abs(m[it][i]) }; m[i] = m[p].also { m[p] = m[i] }
                if (abs(m[i][i]) < 1e-9) return null
                for (r in 0 until N) if (r != i) { val f = m[r][i] / m[i][i]; for (k in i..N) m[r][k] -= f * m[i][k] }
            }
            return DoubleArray(N) { m[it][N] / m[it][it] }
        }
        private companion object { const val N = 5 }
    }
}
