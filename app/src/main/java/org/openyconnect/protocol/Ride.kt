package org.openyconnect.protocol

/** Numeric snapshot of the live stream (6B 0001/0048, 6C 023E). Offsets as in [Decode]. */
data class Telemetry(
    val rpm: Int = 0,
    val kmh: Int = 0,
    val throttlePct: Double = 0.0,
    val coolant: Int? = null,
    val intake: Int? = null,
    val volts: Double = 0.0,
    val loadPct: Double = 0.0,
    val fuelMlPerS: Double = 0.0,
    val ignDeg: Int = 0,
    val mapKpa: Double = 0.0,
    val odoKm: Double? = null,
    /** Faults the ECU reports right now, and the code of one (a DTC in hex). */
    val faults: Int = 0, val faultCode: String = "",
    /** The dash's engine warning lamp (Aerox 155). */
    val warningLamp: Boolean = false,
    val fresh: Boolean = false, // true once any 0001 arrived this session
) {
    val engineOn get() = rpm > 0
    val gear get() = Decode.gear(rpm, kmh, if (throttlePct > 0) 1 else 0)
    val fuelLph get() = fuelMlPerS * 3.6
    /** Instant economy; null while stopped or fuel cut (coasting reads as infinite). */
    val kmPerL get() = if (kmh >= 5 && fuelLph > 0.05) kmh / fuelLph else null

    fun update(f: Frame): Telemetry {
        var t = this
        for (l in f.locals) {
            val d = l.data
            fun b(o: Int) = d[o].toInt() and 0xFF
            t = when (l.id) {
                0x0001 -> if (d.size < 33) t else t.copy(
                    rpm = (b(0) shl 8) or b(1), kmh = b(2), throttlePct = b(8) * 125.0 / 256,
                    coolant = b(14) - 30, intake = b(15) - 30, volts = b(6) * 18.75 / 256,
                    loadPct = b(27) * 100.0 / 255, faults = b(23), faultCode = if (b(23) > 0) "%02X%02X".format(b(24), b(25)) else "", ignDeg = b(4) - 30, mapKpa = b(16) * 127.0 / 256, fresh = true,
                )
                0x023E -> if (d.size < 2) t else t.copy(fuelMlPerS = ((b(0) shl 8) or b(1)) / 100.0)
                0x0048 -> if (d.size < 4) t else d.take(4).fold(0L) { a, x -> (a shl 8) or (x.toLong() and 0xFF) }.let { if (it == 0L) t else t.copy(odoKm = it / 10.0) } // 0 = not available (key-off)
                // R15M: another meaning, under 6C.
                0x023A -> if (f.type != 0x56) t else t.copy(warningLamp = d.any { it.toInt() != 0 })
                else -> t
            }
        }
        return t
    }
}

/**
 * One recorded ride. trace = [seconds from start, km/h, rpm, coolant, throttle % x 10 as the ECU
 * reports it, intake °C, volts x 10, engine load %, L/h x 100] every [TripRecorder.TRACE_S] s; rides from before 29 Dec 2026
 * have the first four, every 5 s;
 * track = [seconds from start, lat × 1e5, lon × 1e5] GPS fixes; rating = rider's 0-5 stars.
 */
data class Trip(
    val start: Long, val end: Long,
    val distanceKm: Double, val fuelMl: Double,
    val engineS: Double, val movingS: Double,
    val maxKmh: Int, val maxRpm: Int, val maxCoolant: Int,
    val odoStart: Double?,
    val trace: List<IntArray> = emptyList(),
    val track: List<IntArray> = emptyList(),
    val rating: Int = 0,
    /** [seconds from start, [JoltWatch] kind, peak m/s² x 10, km/h before it], in order. */
    val events: List<IntArray> = emptyList(),
) {
    /** Where the ride was at second [s] (degrees), or null if GPS was off then. */
    fun placeAt(s: Int): Pair<Double, Double>? {
        val part = trackParts().firstOrNull { s in it.first()[0]..it.last()[0] } ?: return null
        val b = part.indexOfFirst { it[0] >= s }
        val q = part[b]; val p = part[maxOf(b - 1, 0)]
        val f = if (q[0] == p[0]) 0.0 else (s - p[0]).toDouble() / (q[0] - p[0])
        return (p[1] + (q[1] - p[1]) * f) / 1e5 to (p[2] + (q[2] - p[2]) * f) / 1e5
    }

    val kmPerL get() = if (fuelMl > 1) distanceKm / (fuelMl / 1000) else null
    val avgKmh get() = if (movingS > 0) distanceKm / (movingS / 3600) else 0.0

    /** The track in pieces, cut where fixes are missing over a stretch that was ridden. Lone fixes are left out. */
    fun trackParts(): List<List<IntArray>> {
        val parts = ArrayList<MutableList<IntArray>>()
        for (p in track) {
            val last = parts.lastOrNull()?.last()
            if (last == null || (p[0] - last[0] > GAP_S && metres(last, p) > GAP_M)) parts += mutableListOf(p) else parts.last() += p
        }
        return parts.filter { it.size >= 2 }
    }

    /** Runs of points in [part] ridden in the same speed band (see [Usage.band]; null = speed unknown). */
    fun speedRuns(part: List<IntArray>): List<Pair<Int?, IntRange>> {
        val runs = ArrayList<Pair<Int?, IntRange>>()
        for (i in 1..part.lastIndex) {
            val band = kmhAt((part[i - 1][0] + part[i][0]) / 2.0)?.let(Usage::band)
            val last = runs.lastOrNull()
            if (last != null && last.first == band) runs[runs.lastIndex] = band to last.second.first..i else runs += band to i - 1..i
        }
        return runs
    }

    /** Speed at a moment of the ride, between the samples of [trace]. */
    private fun kmhAt(s: Double): Int? {
        if (trace.isEmpty()) return null
        val i = trace.binarySearch { it[0].compareTo(s) }.let { if (it < 0) -it - 1 else it }
        val b = trace.getOrNull(i) ?: return trace.last()[1]
        val a = trace.getOrNull(i - 1) ?: return b[1]
        return (a[1] + (b[1] - a[1]) * (s - a[0]) / (b[0] - a[0])).toInt()
    }

    /** GPS missed a stretch: a cut in the line, or riding well before or after it. */
    val routeIncomplete: Boolean get() {
        val line = trackParts().singleOrNull() ?: return true
        return trace.any { it[1] > 5 && (it[0] < line.first()[0] - EDGE_S || it[0] > line.last()[0] + EDGE_S) }
    }

    /** Good enough for a few km: 1e-5 degrees of latitude are 1.11 m. */
    private fun metres(a: IntArray, b: IntArray) =
        Math.hypot((b[1] - a[1]).toDouble(), (b[2] - a[2]) * Math.cos(Math.toRadians(a[1] / 1e5))) * 1.11

    /** One reading over the ride: (seconds from start, value). Empty if this ride didn't record it.
     *  The scooter sends 0 V at key-off, which is left out. */
    fun series(col: Int): List<Pair<Float, Float>> {
        val div = when (col) { THROTTLE, VOLTS -> 10f; FUEL -> 100f; else -> 1f }
        return trace.filter { it.size > col && (col != VOLTS || it[col] > 0) }.map { it[0].toFloat() to it[col] / div }
    }

    companion object {
        /** Columns of [trace]. */
        const val SPEED = 1; const val RPM = 2; const val COOLANT = 3; const val THROTTLE = 4; const val INTAKE = 5; const val VOLTS = 6; const val LOAD = 7; const val FUEL = 8
        /** Fixes come every 2 s while moving; standing still sends none, but doesn't cover distance either. */
        private const val GAP_S = 10
        private const val GAP_M = 50
        /** A first fix takes a while, so a short miss at either end is normal. */
        private const val EDGE_S = 30
    }
}

/**
 * Integrates samples into a [Trip]. Distance comes from the odometer when it moved (0.1 km steps)
 * and from speed × time otherwise; fuel = ∫ 023E dt (matches the ECU's own F701 trip counter).
 */
class TripRecorder(private val startMs: Long) {
    companion object { const val TRACE_S = 2; const val MAX_GAP_S = 2.0; private const val BUMP_KMH = 8 }

    private var lastMs = startMs
    private var speedKm = 0.0
    private var fuelMl = 0.0
    private var engineS = 0.0
    private var movingS = 0.0
    private var maxKmh = 0
    private var maxRpm = 0
    private var maxCoolant = 0
    private var odoStart: Double? = null
    private var odoLast: Double? = null
    private var nextTrace = 0
    private val trace = ArrayList<IntArray>()
    private val track = ArrayList<IntArray>()
    private val jolts = JoltWatch()
    private val bumps = ArrayList<IntArray>()
    private val speeds = ArrayDeque<Pair<Long, Int>>() // time, km/h: the last few seconds

    /** GPS fix while riding (the service already filters to a few metres / seconds apart). */
    fun fix(lat: Double, lon: Double, nowMs: Long) {
        track += intArrayOf(((nowMs - startMs) / 1000).toInt(), Math.round(lat * 1e5).toInt(), Math.round(lon * 1e5).toInt())
    }

    /** A knock from the phone's motion sensor ([BumpWatch]). It arrives a second or two late; only counts while riding. */
    fun bump(ms: Long, peak: Double) {
        val kmh = speeds.lastOrNull { it.first <= ms }?.takeIf { ms - it.first <= 2_000 }?.second ?: return
        if (kmh >= BUMP_KMH) bumps += intArrayOf(((ms - startMs) / 1000).toInt(), JoltWatch.BUMP, Math.round(peak * 10).toInt(), kmh)
    }

    fun sample(t: Telemetry, nowMs: Long) {
        if (!t.fresh) return
        // Gaps (link drop, app paused) would integrate stale values: cap each step.
        val dt = ((nowMs - lastMs) / 1000.0).coerceIn(0.0, MAX_GAP_S)
        lastMs = nowMs
        if (t.engineOn) { engineS += dt; fuelMl += t.fuelMlPerS * dt }
        if (t.kmh > 0) movingS += dt
        speedKm += t.kmh * dt / 3600
        maxKmh = maxOf(maxKmh, t.kmh); maxRpm = maxOf(maxRpm, t.rpm); maxCoolant = maxOf(maxCoolant, t.coolant ?: 0)
        t.odoKm?.let { if (odoStart == null) odoStart = it; odoLast = it }
        val s = ((nowMs - startMs) / 1000).toInt()
        jolts.check(t.kmh, nowMs, s)
        speeds += nowMs to t.kmh
        while (nowMs - speeds.first().first > 8_000) speeds.removeFirst()
        if (s >= nextTrace) { trace += intArrayOf(s, t.kmh, t.rpm, t.coolant ?: 0, Math.round(t.throttlePct * 10).toInt(), t.intake ?: 0,
            Math.round(t.volts * 10).toInt(), Math.round(t.loadPct).toInt(), Math.round(t.fuelLph * 100).toInt()); nextTrace = s + TRACE_S }
    }

    fun snapshot(nowMs: Long = lastMs, withTrace: Boolean = false): Trip {
        val odo = (odoLast ?: 0.0) - (odoStart ?: 0.0)
        return Trip(startMs, nowMs, if (odo > 0) odo else speedKm, fuelMl, engineS, movingS,
            maxKmh, maxRpm, maxCoolant, odoStart, if (withTrace) trace.toList() else emptyList(),
            if (withTrace) track.toList() else emptyList(), events = if (withTrace) (jolts.events() + bumps.map { it.clone() }).sortedBy { it[0] } else emptyList())
    }

    /** A key-on without riding is not a trip. */
    val worthKeeping get() = engineS > 30 || speedKm > 0.1
}

/**
 * Maps the ECU odometer (0048) onto what the dash shows. The dash keeps its own odometer and counts at
 * a slightly different rate, so a fixed offset (what the stock app stores) drifts with every ride.
 * Points are (ecuKm, dashKm) pairs the rider entered: one point = offset only; two or more points
 * far enough apart also correct the rate, using the first and latest point.
 */
object OdoCal {
    /** The dash shows whole km, so a shorter span gives a worse rate than none. */
    const val MIN_SPAN_KM = 200.0

    fun parse(s: String): List<Pair<Double, Double>> = s.split(';').mapNotNull { p ->
        p.split(':').takeIf { it.size == 2 }?.let { (a, b) -> a.toDoubleOrNull()?.let { x -> b.toDoubleOrNull()?.let { x to it } } }
    }

    fun encode(points: List<Pair<Double, Double>>) = points.joinToString(";") { "${it.first}:${it.second}" }

    /** Dash km per ECU km, or null until two points are at least [MIN_SPAN_KM] apart. */
    fun rate(points: List<Pair<Double, Double>>): Double? {
        if (points.size < 2) return null
        val (e0, d0) = points.first(); val (e1, d1) = points.last()
        return if (e1 - e0 >= MIN_SPAN_KM) (d1 - d0) / (e1 - e0) else null
    }

    fun shown(ecuKm: Double, points: List<Pair<Double, Double>>): Double {
        val (e, d) = points.lastOrNull() ?: return ecuKm
        return d + (ecuKm - e) * (rate(points) ?: 1.0)
    }
}
