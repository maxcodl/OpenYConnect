package org.openyconnect.protocol

enum class Health { HOT, NOT_CHARGING, FAULT }

/**
 * Watches live data for trouble worth interrupting a ride for; each kind is reported once per instance (= per ride).
 * A condition has to last, so one odd reading or the dip while starting stays quiet. On recorded Aerox 155 rides the
 * coolant peaked at 90 °C and the voltage with the engine running was never under 13 V for more than 5 s.
 */
class HealthWatch {
    private val since = HashMap<Health, Long>()
    private val told = HashSet<Health>()
    private var lastMs = 0L

    fun check(t: Telemetry, nowMs: Long): List<Health> {
        if (!t.fresh) return emptyList()
        if (nowMs - lastMs > MAX_PAUSE_MS) since.clear()
        lastMs = nowMs
        return Health.entries.filter { h ->
            val (bad, ms) = when (h) {
                Health.HOT -> (t.engineOn && (t.coolant ?: 0) >= HOT_C) to 5_000L // parked, the coolant heats up a bit by itself
                Health.NOT_CHARGING -> (t.engineOn && t.volts < CHARGING_V) to 30_000L
                Health.FAULT -> (t.faults > 0 || t.warningLamp) to 10_000L // the lamp also lights for ~5 s around key-off
            }
            if (!bad) { since.remove(h); return@filter false }
            nowMs - since.getOrPut(h) { nowMs } >= ms && told.add(h)
        }
    }

    companion object {
        /** Where the coolant gauge turns red. */
        const val HOT_C = 110
        const val CHARGING_V = 13.0
        private const val MAX_PAUSE_MS = 5_000L
    }
}
