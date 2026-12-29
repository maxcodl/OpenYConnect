package org.openyconnect.protocol

/** Plain-language figures: engine starts and speeds from the ECU's lifetime counters (FF65, FF67), ride lengths from recorded rides. */
object Usage {
    /** Ranges between the first and last one that ever counted. */
    fun used(bins: List<Long>) = bins.dropWhile { it == 0L }.dropLastWhile { it == 0L }

    private fun pct(part: Long, all: Long) = if (all > 0) Math.round(part * 100.0 / all).toInt() else null

    /** Share of starts in the warmest range seen so far. */
    fun warmestPct(starts: List<Long>): Int? = pct(used(starts).lastOrNull() ?: 0, starts.sum())

    /** Temperatures for the bars of [used]; [known] gives the °C per range. Null unless every bar has one. */
    fun startLabels(starts: List<Long>, known: Map<Int, Int>, unit: (Int) -> Int): List<String>? {
        val first = starts.indexOfFirst { it > 0 }
        if (first < 0) return null
        return (first..starts.indexOfLast { it > 0 }).map { "~${unit(known[it] ?: return null)}°" }
    }

    val DISTANCE_LABELS = listOf("<2", "2-5", "5-10", "10-20", "20+")

    /** Rides per [DISTANCE_LABELS] group. The ECU's own ride map (FF62) isn't used: its axes aren't understood. */
    fun byDistance(rides: List<Double>): List<Int> {
        val limits = listOf(2.0, 5.0, 10.0, 20.0)
        val n = IntArray(DISTANCE_LABELS.size)
        for (r in rides) n[limits.count { r >= it }]++
        return n.toList()
    }

    /** Lifetime seconds stopped and in each 20 km/h band, the last one open-ended. */
    class Speeds(val stoppedS: Long, val bandS: List<Long>) {
        /** Share of the moving time. */
        val below40Pct get() = pct(bandS[0] + bandS[1], bandS.sum()) ?: 0
    }

    /**
     * FF67 starts with 7 u32 counters of seconds. Worked out on an Aerox 155: over a recorded ride the 20-40 and 40-60
     * ones grew by the time spent there, and band middles x time come within about 1 % of the odometer. The first one
     * only runs once the engine has been started. The 80 and 100 limits follow the pattern but no recorded ride reached
     * them yet. Null if never ridden.
     */
    fun speeds(ff67: ByteArray): Speeds? {
        if (ff67.size < 28) return null
        val s = (0 until 7).map { i -> (0 until 4).fold(0L) { a, b -> (a shl 8) or (ff67[i * 4 + b].toLong() and 0xFF) } }
        return if (s.drop(1).sum() > 0) Speeds(s[0], s.drop(1)) else null
    }

    /** Which of [Speeds.bandS] a speed falls in. */
    fun band(kmh: Int) = (kmh / 20).coerceIn(0, 5)

    /** Names of [Speeds.bandS]; [unit] turns km/h into what the rider reads. */
    fun speedLabels(unit: (Double) -> Double): List<String> {
        val edges = listOf(20, 40, 60, 80, 100).map { Math.round(unit(it.toDouble())) }
        return listOf("1-${edges[0]}") + edges.zipWithNext { a, b -> "$a-$b" } + "${edges.last()}+"
    }

    /** Fits above a narrow column: 27h, 2.8h, 26m. */
    fun shortTime(s: Long): String = when {
        s <= 0 -> "0"
        s < 3600 -> "${Math.round(s / 60.0).coerceAtLeast(1)}m"
        s < 36_000 -> "%.1fh".format(s / 3600.0)
        else -> "${Math.round(s / 3600.0)}h"
    }
}
