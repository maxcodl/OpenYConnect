package org.openyconnect.protocol

/**
 * Finds strong braking and acceleration in the speed the bike sends. On 14.6 km of recorded Aerox 155 rides 4 brakings
 * and 3 accelerations passed [LIMIT]; the strongest was 3.2 m/s². Bumps need the phone's motion sensor, not this.
 */
class JoltWatch {
    private val recent = ArrayDeque<Pair<Long, Int>>() // time, km/h: about the last second
    private val found = ArrayList<IntArray>()
    private var lastMs = 0L // when the newest event was last over the limit

    fun check(kmh: Int, nowMs: Long, atS: Int) {
        // After a pause the speed may be anything.
        if (recent.isNotEmpty() && nowMs - recent.last().first !in 0..MAX_PAUSE_MS) recent.clear()
        recent += nowMs to kmh
        while (recent.size > 2 && nowMs - recent[1].first >= WINDOW_MS) recent.removeFirst()
        val (ms, before) = recent.first()
        if (nowMs - ms < WINDOW_MS) return
        val a = (kmh - before) / 3.6 / ((nowMs - ms) / 1000.0)
        if (Math.abs(a) < LIMIT) return
        val kind = if (a < 0) BRAKE else ACCEL; val peak = Math.round(Math.abs(a) * 10).toInt()
        val last = found.lastOrNull()
        if (last != null && last[1] == kind && nowMs - lastMs <= SAME_MS) last[2] = maxOf(last[2], peak)
        else found += intArrayOf(atS, kind, peak, before)
        lastMs = nowMs
    }

    /** Rows as in [Trip.events]. */
    fun events(): List<IntArray> = found.map { it.clone() }

    companion object {
        const val BRAKE = 1; const val ACCEL = 2; const val BUMP = 3 // from [BumpWatch]
        /** m/s²; about 9 km/h gained or lost within a second. */
        const val LIMIT = 2.5
        private const val WINDOW_MS = 1_000L
        private const val MAX_PAUSE_MS = 600L
        private const val SAME_MS = 3_000L
    }
}
