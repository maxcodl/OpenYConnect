package org.openyconnect.protocol

import org.json.JSONArray
import org.json.JSONObject

/**
 * Fill-ups the rider logs. The bike has no tank-level signal (none of the stock app's ~460 locals is one),
 * so the level is: last full tank, plus partial fills, minus the fuel the ECU measured since (rides).
 */
object FuelLog {
    /** [odo] = dash odometer at the pump (km), [cost] = amount paid; both optional (0 / null). */
    data class Fill(val time: Long, val liters: Double, val full: Boolean, val cost: Double, val odo: Double?)

    fun parse(s: String): List<Fill> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            Fill(o.getLong("t"), o.optDouble("l", 0.0), o.optBoolean("full"), o.optDouble("cost", 0.0),
                if (o.has("odo")) o.getDouble("odo") else null)
        }.sortedBy { it.time }
    }.getOrDefault(emptyList())

    fun encode(fills: List<Fill>): String = JSONArray().apply {
        fills.sortedBy { it.time }.forEach { f ->
            put(JSONObject().put("t", f.time).put("l", f.liters).put("full", f.full).put("cost", f.cost).apply { f.odo?.let { put("odo", it) } })
        }
    }.toString()

    /** Litres in the tank at [now], or null before the first full tank. [burnedL] = litres used in [from, to). */
    fun level(fills: List<Fill>, tankL: Double, now: Long, burnedL: (Long, Long) -> Double): Double? {
        val i = fills.indexOfLast { it.full }.takeIf { it >= 0 } ?: return null
        var lvl = tankL
        var t = fills[i].time
        for (f in fills.drop(i + 1)) {
            lvl = (lvl - burnedL(t, f.time)).coerceAtLeast(0.0)
            lvl = (lvl + f.liters).coerceAtMost(tankL)
            t = f.time
        }
        return (lvl - burnedL(t, now)).coerceIn(0.0, tankL)
    }

    /**
     * Pump-to-pump economy, shown on each full fill: litres put in since the previous full fill (this one
     * included) over the dash distance between them. Null when a reading or a litre amount is missing.
     */
    fun economy(fills: List<Fill>): Map<Long, Double> {
        val out = HashMap<Long, Double>()
        var prevFull: Fill? = null
        var added = 0.0
        var known = true
        for (f in fills) {
            if (prevFull != null) { added += f.liters; if (f.liters <= 0) known = false }
            if (f.full) {
                val p = prevFull
                if (p?.odo != null && f.odo != null && known && added > 0 && f.odo > p.odo) out[f.time] = (f.odo - p.odo) / added
                prevFull = f; added = 0.0; known = true
            }
        }
        return out
    }
}

/**
 * Number typed by the user: "1,5" and "1.5" are both 1.5, but "7,572" / "7,571.5" use ',' as a thousands separator
 * (en-IN odometers). Null for anything else, negatives and NaN/Infinity.
 */
fun parseNumber(text: String): Double? {
    val t = text.trim().replace(" ", "")
    val n = if ('.' in t || Regex(""",\d{3}(\D|$)""").containsMatchIn(t)) t.replace(",", "") else t.replace(',', '.')
    return n.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
}
