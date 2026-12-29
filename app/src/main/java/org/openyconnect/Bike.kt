package org.openyconnect

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import org.openyconnect.protocol.*
import java.io.File

/** App-wide observable state. Written by [BikeService] on the main thread, read by the Compose UI. */
object Bike {
    var status by mutableStateOf("Not connected")
    /** BikeService alive (searching, waiting or connected). */
    var running by mutableStateOf(false)
    var t by mutableStateOf(Telemetry())
    /** Latest raw value of every field, main thread only. Turned into text only when someone looks, see [decoded]. */
    val latest = HashMap<Int, Local>()
    fun remember(f: Frame) { for (l in f.locals) latest[l.id] = l }

    /** Human-readable fields for the diagnostics view and the shared log. */
    fun decoded(): Map<String, String> = Decode.fields(Frame(0, latest.values.toList(), 0)).toMap()
        .filterKeys { it != Decode.GEAR || model.gears }
    /** Last seen 6A/59 locals, persisted so the Bike screen works offline. */
    val ecu = mutableStateMapOf<Int, ByteArray>()
    /** Model code from the ECU (F197), null before the first connect. */
    val modelCode get() = ecu[0xF197]?.let { String(it, Charsets.US_ASCII).trim() }
    /** What the paired vehicle is; the UI and the defaults follow it. */
    val model get() = org.openyconnect.protocol.Models.of(modelCode)
    /** Ride in progress (no trace), refreshed every sample. */
    var current by mutableStateOf<Trip?>(null)
    /** Last weather sent to the dash (also kept in prefs for an instant dash page at the next connect). */
    var weather by mutableStateOf<org.openyconnect.protocol.Weather.Now?>(null)
    /** Place name for the weather reading (phone UI only: the dash's "Current Location" label is firmware). */
    var weatherPlace by mutableStateOf("")
    var trips by mutableStateOf<List<Trip>>(emptyList())
    /** Fuel (mL) of deleted rides by start time: gone from the history, but still gone from the tank. */
    var burned by mutableStateOf<Map<Long, Double>>(emptyMap())
    val log = StringBuilder()
    var logTick by mutableIntStateOf(0)

    private var loaded = false

    /** Re-reads everything from storage (after a restore). */
    fun reload(ctx: Context) { loaded = false; ecu.clear(); load(ctx) }

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        trips = TripStore.load(ctx)
        burned = TripStore.burned(ctx)
        loadParking(ctx)
        // Last weather reading if under an hour old: the Weather widget and the dash page have something at once.
        val b = ctx.getSharedPreferences("bike", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - b.getLong("weatherAt", 0) < 3_600_000)
            weather = b.getString("weatherLast", null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 }
                ?.let { (i, r, w, t) -> org.openyconnect.protocol.Weather.Now(i, r, w, t) }
        val p = ctx.getSharedPreferences("ecu", Context.MODE_PRIVATE)
        p.all.forEach { (k, v) -> k.toIntOrNull(16)?.let { id -> ecu[id] = (v as String).unhex() } }
    }

    fun saveEcu(ctx: Context, f: Frame) {
        val e = ctx.getSharedPreferences("ecu", Context.MODE_PRIVATE).edit()
        for (l in f.locals) { ecu[l.id] = l.data; e.putString("%04X".format(l.id), l.data.hex()) }
        e.apply()
    }

    /** Litres the ECU measured in rides that started in [from, to), the ride in progress included. */
    fun burnedL(from: Long, to: Long) =
        (trips.filter { it.start in from until to }.sumOf { it.fuelMl } + burned.filterKeys { it in from until to }.values.sum() + (current?.takeIf { it.start in from until to }?.fuelMl ?: 0.0)) / 1000

    /** Fuel in the tank now (see [org.openyconnect.protocol.FuelLog]); null until a full tank is logged. */
    fun fuelLeft(fills: String, tankL: Double, now: Long = System.currentTimeMillis()) =
        org.openyconnect.protocol.FuelLog.level(org.openyconnect.protocol.FuelLog.parse(fills), tankL, now, ::burnedL)

    /** False if it couldn't be stored (it still shows until the app closes). */
    fun addTrip(ctx: Context, trip: Trip): Boolean {
        trips = listOf(trip) + trips.filter { it.start != trip.start }
        return TripStore.put(ctx, trip)
    }
    /**
     * The ECU reports the previous ride's exact fuel (F701, 0.01 mL) and distance (F702, 0.1 km) at the next
     * connect. Our recording misses the seconds between key-on and connecting (about 3 % on short rides), so
     * if the last saved ride's distance matches, take the ECU's fuel figure.
     */
    fun reconcile(ctx: Context, fuelMl: Double, km: Double) {
        val last = trips.firstOrNull() ?: return
        if (fuelMl <= 0 || kotlin.math.abs(last.distanceKm - km) > 0.15 || kotlin.math.abs(last.fuelMl - fuelMl) < 0.05) return
        val fixed = last.copy(fuelMl = fuelMl)
        trips = listOf(fixed) + trips.drop(1)
        TripStore.put(ctx, fixed)
    }

    fun deleteTrip(ctx: Context, trip: Trip) {
        trips = trips.filter { it.start != trip.start }
        burned = burned + (trip.start to trip.fuelMl)
        TripStore.delete(ctx, trip)
    }
    fun rateTrip(ctx: Context, trip: Trip, stars: Int) {
        val rated = trip.copy(rating = stars)
        trips = trips.map { if (it.start == trip.start) rated else it }
        TripStore.put(ctx, rated)
    }

    /** Where and when the bike was last switched off (disconnect), lat/lon null without a GPS fix. */
    var parking by mutableStateOf<Parking?>(null)

    fun loadParking(ctx: Context) {
        val p = ctx.getSharedPreferences("bike", Context.MODE_PRIVATE)
        parking = p.getLong("parkTime", 0).takeIf { it > 0 }?.let { t ->
            Parking(t, p.getString("parkLat", null)?.toDoubleOrNull(), p.getString("parkLon", null)?.toDoubleOrNull())
        }
    }

    fun park(ctx: Context, at: Parking) {
        parking = at
        ctx.getSharedPreferences("bike", Context.MODE_PRIVATE).edit().putLong("parkTime", at.time)
            .putString("parkLat", at.lat?.toString()).putString("parkLon", at.lon?.toString()).apply()
    }
}

data class Parking(val time: Long, val lat: Double?, val lon: Double?)

/** Saved rides, in [RideDb]. JSON is only for backups, the ride in progress, and moving over the old trips.json. */
object TripStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "trips.json")

    /** Newest first. Moves rides from the old trips.json over once and keeps that file as trips.json.old. */
    fun load(ctx: Context): List<Trip> {
        val old = file(ctx).takeIf { it.exists() }?.let { read(it) }.orEmpty()
        return runCatching {
            val db = RideDb.of(ctx)
            if (old.isNotEmpty()) db.transact { old.forEach { RideDb.put(db, it) } }
            file(ctx).let { if (it.exists()) it.renameTo(File(it.path + ".old")) }
            RideDb.all(db)
        }.getOrElse { android.util.Log.e("OYC-Rides", "load failed", it); old }
    }

    /** Adds or updates one ride. False if it couldn't be written (disk full). */
    fun put(ctx: Context, trip: Trip) = runCatching { RideDb.put(RideDb.of(ctx), trip) }
        .onFailure { android.util.Log.e("OYC-Rides", "save failed", it) }.isSuccess

    /** Removes the ride; only its start time and fuel stay, for the tank estimate. */
    fun delete(ctx: Context, trip: Trip) {
        val db = RideDb.of(ctx)
        db.transact { db.delete("rides", "start = ?", arrayOf(trip.start.toString())); RideDb.putBurned(db, trip.start, trip.fuelMl) }
    }

    fun burned(ctx: Context) = runCatching { RideDb.burned(RideDb.of(ctx)) }.getOrDefault(emptyMap())

    /** Restore from a backup: all or nothing. */
    fun replaceAll(ctx: Context, trips: List<Trip>, burned: Map<Long, Double> = emptyMap()) {
        val db = RideDb.of(ctx)
        db.transact { 
            db.delete("rides", null, null); db.delete("burned", null, null)
            trips.forEach { RideDb.put(db, it) }; burned.forEach { (start, ml) -> RideDb.putBurned(db, start, ml) }
        }
    }

    /** A file that can't be read is kept as trips.json.bad-<time>, so the next save doesn't overwrite the only copy. */
    fun read(f: File, now: Long = System.currentTimeMillis()): List<Trip> {
        if (!f.exists()) return emptyList()
        return runCatching { fromJson(JSONArray(f.readText())) }
            .getOrElse { f.renameTo(File(f.path + ".bad-$now")); emptyList() }
    }

    fun fromJson(a: JSONArray): List<Trip> = (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        fun rows(key: String) = (o.optJSONArray(key) ?: JSONArray()).let { a -> (0 until a.length()).map { j -> a.getJSONArray(j).let { p -> IntArray(p.length()) { p.getInt(it) } } } }
        Trip(o.getLong("start"), o.getLong("end"), o.getDouble("km"), o.getDouble("fuelMl"),
            o.getDouble("engineS"), o.getDouble("movingS"), o.getInt("maxKmh"), o.getInt("maxRpm"),
            o.getInt("maxCoolant"), if (o.has("odoStart")) o.getDouble("odoStart") else null,
            rows("trace"), rows("track"), o.optInt("rating"), rows("events"))
    }

    fun toJson(trips: List<Trip>) = JSONArray().apply {
        for (t in trips) put(JSONObject().apply {
            put("start", t.start); put("end", t.end); put("km", t.distanceKm); put("fuelMl", t.fuelMl)
            put("engineS", t.engineS); put("movingS", t.movingS); put("maxKmh", t.maxKmh); put("maxRpm", t.maxRpm)
            put("maxCoolant", t.maxCoolant); t.odoStart?.let { put("odoStart", it) }
            fun rows(r: List<IntArray>) = JSONArray().apply { r.forEach { p -> put(JSONArray().apply { p.forEach { put(it) } }) } }
            put("trace", rows(t.trace)); put("track", rows(t.track)); if (t.rating > 0) put("rating", t.rating); if (t.events.isNotEmpty()) put("events", rows(t.events))
        })
    }

    /** The ride in progress, rewritten every 30 s so a killed app (ANR, OOM) still keeps it. null = ride ended. */
    fun checkpoint(ctx: Context, trip: Trip?) {
        runCatching {
            val db = RideDb.of(ctx)
            db.transact { db.delete(RideDb.OPEN, null, null); if (trip != null) RideDb.put(db, trip, RideDb.OPEN) }
        }.onFailure { android.util.Log.e("OYC-Rides", "checkpoint failed", it) }
    }

    /** A checkpoint left behind by a killed process, deleted once read. */
    fun takeCheckpoint(ctx: Context): Trip? {
        val old = File(ctx.filesDir, "ride.json") // from versions before the database
        val fromFile = if (old.exists()) runCatching { fromJson(JSONArray(old.readText())).firstOrNull() }.getOrNull().also { old.delete() } else null
        return runCatching { RideDb.all(RideDb.of(ctx), RideDb.OPEN).firstOrNull() }.getOrNull()?.also { checkpoint(ctx, null) } ?: fromFile
    }
}
