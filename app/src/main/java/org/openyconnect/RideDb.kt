package org.openyconnect

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.openyconnect.protocol.PackedRows
import org.openyconnect.protocol.Trip
import java.io.File

/** rides.db: one row per ride, keyed by its start time. Used through [TripStore]. */
object RideDb {
    /** The ride being recorded, and finished ones that couldn't be saved yet. */
    const val OPEN = "open_ride"
    private var helper: Helper? = null
    @Synchronized fun of(ctx: Context): SQLiteDatabase = (helper ?: Helper(ctx.applicationContext).also { helper = it }).writableDatabase
    @Synchronized fun close() { helper?.close(); helper = null }

    /** Android's default handler deletes a damaged database; this one keeps it as rides.db.bad-<time>. */
    private class Helper(ctx: Context) : SQLiteOpenHelper(ctx, "rides.db", null, 4, { db ->
        val path = db.path
        runCatching { db.close() }
        TripStore.markDamaged(ctx)
        val now = System.currentTimeMillis()
        for (part in listOf("", "-wal", "-shm")) File(path + part).let { if (it.exists()) it.renameTo(File("$path.bad-$now$part")) }
    }) {
        init { setWriteAheadLoggingEnabled(true) }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(table("rides"))
            onUpgrade(db, 1, 4)
        }

        private fun table(name: String) = """CREATE TABLE $name (
            start INTEGER PRIMARY KEY, "end" INTEGER NOT NULL, km REAL NOT NULL, fuel_ml REAL NOT NULL,
            engine_s REAL NOT NULL, moving_s REAL NOT NULL, max_kmh INTEGER NOT NULL, max_rpm INTEGER NOT NULL,
            max_coolant INTEGER NOT NULL, odo_start REAL, rating INTEGER NOT NULL, trace BLOB NOT NULL, track BLOB NOT NULL)"""

        /** 2: fuel used by deleted rides, so deleting one doesn't put its fuel back in the tank. 3: the ride in progress.
         *  4: strong braking and acceleration; null for rides from before. */
        override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {
            if (from < 2) db.execSQL("CREATE TABLE burned (start INTEGER PRIMARY KEY, fuel_ml REAL NOT NULL)")
            if (from < 3) db.execSQL(table(OPEN))
            if (from < 4) for (t in listOf("rides", OPEN)) db.execSQL("ALTER TABLE $t ADD COLUMN events BLOB")
        }
    }

    fun put(db: SQLiteDatabase, t: Trip, table: String = "rides") {
        db.insertWithOnConflict(table, null, ContentValues().apply {
            put("start", t.start); put("\"end\"", t.end); put("km", t.distanceKm); put("fuel_ml", t.fuelMl)
            put("engine_s", t.engineS); put("moving_s", t.movingS); put("max_kmh", t.maxKmh); put("max_rpm", t.maxRpm)
            put("max_coolant", t.maxCoolant); put("odo_start", t.odoStart); put("rating", t.rating)
            put("trace", PackedRows.pack(t.trace)); put("track", PackedRows.pack(t.track)); put("events", PackedRows.pack(t.events))
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) { "ride not saved" } }
    }

    fun all(db: SQLiteDatabase, table: String = "rides"): List<Trip> = db.rawQuery("""SELECT start, "end", km, fuel_ml, engine_s, moving_s, max_kmh, max_rpm,
        max_coolant, odo_start, rating, trace, track, events FROM $table ORDER BY start DESC""", null).use { c ->
        buildList(c.count) {
            while (c.moveToNext()) add(Trip(c.getLong(0), c.getLong(1), c.getDouble(2), c.getDouble(3), c.getDouble(4), c.getDouble(5),
                c.getInt(6), c.getInt(7), c.getInt(8), if (c.isNull(9)) null else c.getDouble(9),
                PackedRows(c.getBlob(11)), PackedRows(c.getBlob(12)), c.getInt(10),
                if (c.isNull(13)) emptyList() else PackedRows(c.getBlob(13))))
        }
    }

    fun putBurned(db: SQLiteDatabase, start: Long, fuelMl: Double) =
        db.execSQL("INSERT OR REPLACE INTO burned VALUES (?, ?)", arrayOf<Any>(start, fuelMl))

    fun burned(db: SQLiteDatabase): Map<Long, Double> = db.rawQuery("SELECT start, fuel_ml FROM burned", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getLong(0), c.getDouble(1)) }
    }
}

inline fun SQLiteDatabase.transact(block: () -> Unit) {
    beginTransaction()
    try { block(); setTransactionSuccessful() } finally { endTransaction() }
}
