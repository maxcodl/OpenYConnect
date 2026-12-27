package org.openyconnect.protocol

/** Plain-language figures: engine starts from the ECU's lifetime counter (FF65), ride lengths from recorded rides. */
object Usage {
    /** Ranges between the first and last one that ever counted. */
    fun used(bins: List<Long>) = bins.dropWhile { it == 0L }.dropLastWhile { it == 0L }

    private fun pct(part: Long, all: Long) = if (all > 0) Math.round(part * 100.0 / all).toInt() else null

    /** Share of starts in the warmest range seen so far. */
    fun warmestPct(starts: List<Long>): Int? = pct(used(starts).lastOrNull() ?: 0, starts.sum())

    val DISTANCE_LABELS = listOf("<2", "2-5", "5-10", "10-20", "20+")

    /** Rides per [DISTANCE_LABELS] group. The ECU's own ride map (FF62) isn't used: its axes aren't understood. */
    fun byDistance(rides: List<Double>): List<Int> {
        val limits = listOf(2.0, 5.0, 10.0, 20.0)
        val n = IntArray(DISTANCE_LABELS.size)
        for (r in rides) n[limits.count { r >= it }]++
        return n.toList()
    }
}
