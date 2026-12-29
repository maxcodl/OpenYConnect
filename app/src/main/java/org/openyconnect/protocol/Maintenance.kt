package org.openyconnect.protocol

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Service reminders: each item is due by distance or by time, whichever comes first. Distances are in
 * shown (dash) km so the rider can type the reading from the service sticker.
 */
object Maintenance {
    /** [everyKm] / [everyDays] 0 = no limit of that kind. [lastOdo] < 0 = never entered. [lastDay] = epoch day. */
    data class Item(val id: Long, val name: String, val everyKm: Int, val everyDays: Int, val lastOdo: Double = -1.0, val lastDay: Int = 0)

    /** [byKm] = distance is the limit that's closer to running out. */
    data class Status(val kmLeft: Double?, val daysLeft: Int?, val used: Double, val byKm: Boolean) {
        /** 0 = fine, 1 = due soon (90 % used), 2 = overdue. */
        val level get() = when { used >= 1.0 -> 2; used >= 0.9 -> 1; else -> 0 }
    }

    /** Yamaha R15M schedule. */
    val defaults = listOf(
        Item(1, "Engine oil", 3500, 120),
        Item(2, "Oil filter", 3500, 0),
        Item(3, "Chain clean & lube", 500, 30),
        Item(4, "Air filter", 10_000, 365),
        Item(5, "Swingarm & linkage grease", 12_000, 365),
        Item(6, "Coolant & brake fluid", 20_000, 730),
        Item(7, "Periodic service", 4000, 120),
    )

    /** Null until the last service is entered. Without [odoNow] only time counts. */
    fun status(i: Item, odoNow: Double?, today: Long): Status? {
        if (i.lastOdo < 0) return null
        val km = if (i.everyKm > 0) odoNow?.let { it - i.lastOdo } else null
        val days = if (i.everyDays > 0) (today - i.lastDay).toInt() else null
        val kmUsed = km?.let { it / i.everyKm } ?: 0.0
        val dayUsed = days?.let { it.toDouble() / i.everyDays } ?: 0.0
        return Status(km?.let { i.everyKm - it }, days?.let { i.everyDays - it }, maxOf(kmUsed, dayUsed), km != null && kmUsed >= dayUsed)
    }

    fun levels(items: List<Item>, odoNow: Double?, today: Long): Map<Long, Int> =
        items.associate { it.id to (status(it, odoNow, today)?.level ?: 0) }

    /** Items whose level went up since [was]: each crossing (due soon, overdue) alerts once. */
    fun risen(was: Map<Long, Int>, now: Map<Long, Int>): Set<Long> = now.filter { (id, l) -> l > (was[id] ?: 0) }.keys

    /** "Engine oil overdue by 213 km (last done at 2,701 km)". [dist] converts km to the rider's [unit]. */
    fun describe(i: Item, s: Status, dist: (Double) -> Double = { it }, unit: String = "km"): String {
        val left = if (s.byKm) "%,.0f %s".format(dist(abs(s.kmLeft ?: 0.0)), unit)
        else abs(s.daysLeft ?: 0).let { if (it == 1) "1 day" else "$it days" }
        val what = when (s.level) { 2 -> "overdue by $left"; 1 -> "due in $left"; else -> "$left left" }
        return "${i.name} $what (last done at ${"%,.0f".format(dist(i.lastOdo))} $unit)"
    }

    /** Saved list; on first run the defaults, with the old engine-oil reminder carried into oil and filter if it was set. */
    fun load(json: String, oilOdo: Double, oilDay: Int, oilEveryKm: Int, oilEveryMonths: Int, defaults: List<Item> = Maintenance.defaults): List<Item> {
        if (json.isNotBlank()) return parse(json, defaults)
        if (oilOdo < 0) return defaults
        val days = (oilEveryMonths * 30.44).toInt()
        // By name: every model's list has its own ids.
        return defaults.map {
            if (it.name == "Engine oil" || it.name == "Oil filter") it.copy(everyKm = oilEveryKm, everyDays = if (it.name == "Engine oil") days else 0, lastOdo = oilOdo, lastDay = oilDay) else it
        }
    }

    fun parse(s: String, defaults: List<Item> = Maintenance.defaults): List<Item> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            Item(o.getLong("id"), o.getString("name"), o.optInt("km"), o.optInt("days"), o.optDouble("odo", -1.0), o.optInt("day"))
        }
    }.getOrDefault(defaults)

    fun encode(items: List<Item>): String = JSONArray().apply {
        items.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("km", it.everyKm).put("days", it.everyDays).put("odo", it.lastOdo).put("day", it.lastDay)) }
    }.toString()

    fun parseLevels(s: String): Map<Long, Int> = runCatching {
        JSONObject(s).let { o -> o.keys().asSequence().associate { it.toLong() to o.getInt(it) } }
    }.getOrDefault(emptyMap())

    fun encodeLevels(m: Map<Long, Int>): String = JSONObject().apply { m.forEach { (k, v) -> put(k.toString(), v) } }.toString()
}
