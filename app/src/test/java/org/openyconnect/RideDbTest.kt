package org.openyconnect

import android.content.Context
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.openyconnect.protocol.Trip
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RideDbTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val json = File(ctx.filesDir, "trips.json")
    private fun trip(start: Long, km: Double = 3.5, odo: Double? = 100.5) = Trip(start, start + 60_000, km, 90.25, 60.0, 50.0, 62, 7100, 88, odo,
        listOf(intArrayOf(0, 0, 1500, 40), intArrayOf(5, 32, 5200, 41)), listOf(intArrayOf(1, 1297160, -7759460), intArrayOf(3, 1297170, -7759400)), 4)

    @After fun close() = RideDb.close()

    @Test fun rideComesBackComplete() {
        TripStore.put(ctx, trip(1_000)); TripStore.put(ctx, trip(5_000, odo = null))
        RideDb.close() // as after an app restart
        val (new, old) = TripStore.load(ctx)
        assertEquals(listOf(5_000L, 1_000L), listOf(new.start, old.start)) // newest first
        assertEquals(null, new.odoStart)
        val want = trip(1_000)
        assertEquals(want.copy(trace = emptyList(), track = emptyList()), old.copy(trace = emptyList(), track = emptyList()))
        assertEquals(2, old.track.size)
        want.trace.zip(old.trace).forEach { (a, b) -> assertArrayEquals(a, b) }
        want.track.zip(old.track).forEach { (a, b) -> assertArrayEquals(a, b) }
    }

    private val braked = trip(1_000).copy(events = listOf(intArrayOf(12, 1, 31, 45), intArrayOf(40, 2, 27, 10)))
    private fun List<IntArray>.plain() = map { it.toList() }

    @Test fun eventsComeBackFromTheDatabaseAndFromABackup() {
        TripStore.put(ctx, braked); TripStore.checkpoint(ctx, braked)
        RideDb.close()
        assertEquals(braked.events.plain(), TripStore.load(ctx).single().events.plain())
        assertEquals(braked.events.plain(), TripStore.takeCheckpoint(ctx)!!.events.plain())
        assertEquals(braked.events.plain(), TripStore.fromJson(TripStore.toJson(listOf(braked))).single().events.plain())
    }

    @Test fun ridesFromTheVersionWithoutEventsAreKept() {
        val cols = """start INTEGER PRIMARY KEY, "end" INTEGER NOT NULL, km REAL NOT NULL, fuel_ml REAL NOT NULL, engine_s REAL NOT NULL,
            moving_s REAL NOT NULL, max_kmh INTEGER NOT NULL, max_rpm INTEGER NOT NULL, max_coolant INTEGER NOT NULL, odo_start REAL,
            rating INTEGER NOT NULL, trace BLOB NOT NULL, track BLOB NOT NULL"""
        val f = ctx.getDatabasePath("rides.db"); f.parentFile!!.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE rides ($cols)"); db.execSQL("CREATE TABLE open_ride ($cols)")
            db.execSQL("CREATE TABLE burned (start INTEGER PRIMARY KEY, fuel_ml REAL NOT NULL)")
            for (t in listOf("rides", "open_ride")) db.execSQL("INSERT INTO $t VALUES (7000, 8000, 2.5, 80, 60, 50, 45, 6000, 85, 100.5, 3, x'0000', x'0000')")
            db.version = 3
        }
        val old = TripStore.load(ctx).single()
        assertEquals(7000L, old.start); assertEquals(2.5, old.distanceKm, 1e-9); assertEquals(3, old.rating); assertEquals(0, old.events.size)
        assertEquals(7000L, TripStore.takeCheckpoint(ctx)!!.start)
        TripStore.put(ctx, braked)
        assertEquals(2, TripStore.load(ctx).size)
    }

    @Test fun savingAgainUpdatesTheSameRide() {
        TripStore.put(ctx, trip(1_000)); TripStore.put(ctx, trip(1_000).copy(rating = 5))
        assertEquals(listOf(5), TripStore.load(ctx).map { it.rating })
    }

    @Test fun deleteRemovesOnlyThatRide() {
        TripStore.put(ctx, trip(1_000)); TripStore.put(ctx, trip(2_000))
        TripStore.delete(ctx, trip(1_000))
        assertEquals(listOf(2_000L), TripStore.load(ctx).map { it.start })
    }

    @Test fun deletedRideStillCountsAsBurnedFuel() {
        Bike.reload(ctx); Bike.addTrip(ctx, trip(5_000))
        val before = Bike.burnedL(0, 10_000)
        assertEquals(0.09025, before, 1e-9)
        Bike.deleteTrip(ctx, Bike.trips.first())
        assertEquals(before, Bike.burnedL(0, 10_000), 1e-9)
        RideDb.close(); Bike.reload(ctx) // and after a restart
        assertEquals(before, Bike.burnedL(0, 10_000), 1e-9)
        assertEquals(0, Bike.trips.size)
    }

    @Test fun oldFileIsMovedOverOnceAndKept() {
        json.writeText(TripStore.toJson(listOf(trip(2_000), trip(1_000))).toString())
        assertEquals(listOf(2_000L, 1_000L), TripStore.load(ctx).map { it.start })
        assertFalse(json.exists())
        assertTrue(File(ctx.filesDir, "trips.json.old").exists())
        TripStore.delete(ctx, trip(1_000))
        assertEquals(1, TripStore.load(ctx).size) // doesn't come back
    }

    @Test fun restoreReplacesEverything() {
        TripStore.put(ctx, trip(1_000))
        TripStore.replaceAll(ctx, listOf(trip(7_000), trip(8_000)))
        assertEquals(listOf(8_000L, 7_000L), TripStore.load(ctx).map { it.start })
    }

    @Test fun damagedDatabaseIsSetAsideNotDeleted() {
        val f = ctx.getDatabasePath("rides.db"); f.parentFile!!.mkdirs(); f.writeText("not a database ".repeat(400))
        assertEquals(emptyList<Trip>(), TripStore.load(ctx))
        assertTrue(f.parentFile!!.list()!!.any { it.startsWith("rides.db.bad-") })
        TripStore.put(ctx, trip(1_000))
        assertEquals(1, TripStore.load(ctx).size)
    }

    @Test fun rideInProgressSurvivesAKillAndIsTakenOnce() {
        TripStore.checkpoint(ctx, trip(1_000, km = 1.0)); TripStore.checkpoint(ctx, trip(1_000, km = 2.0))
        assertFalse(File(ctx.filesDir, "ride.json").exists())
        assertEquals(0, TripStore.load(ctx).size) // not a saved ride yet
        RideDb.close()
        val back = TripStore.takeCheckpoint(ctx)!!
        assertEquals(2.0, back.distanceKm, 0.0); assertEquals(2, back.track.size)
        assertEquals(null, TripStore.takeCheckpoint(ctx))
    }

    @Test fun finishedRideLeavesNoCheckpoint() {
        TripStore.checkpoint(ctx, trip(1_000)); TripStore.checkpoint(ctx, null)
        assertEquals(null, TripStore.takeCheckpoint(ctx))
    }

    @Test fun rideInProgressFromTheOldVersionIsFound() {
        File(ctx.filesDir, "ride.json").writeText(TripStore.toJson(listOf(trip(3_000))).toString())
        assertEquals(3_000L, TripStore.takeCheckpoint(ctx)?.start)
        assertEquals(null, TripStore.takeCheckpoint(ctx))
    }

    @Test fun decodedValuesComeFromTheLatestFields() {
        Bike.latest.clear()
        fun f(type: Int, id: Int, hex: String) = org.openyconnect.protocol.Frame(type, listOf(org.openyconnect.protocol.Local(id, hex.split(" ").map { it.toInt(16).toByte() }.toByteArray())), 0)
        Bike.remember(f(0x55, 0x0048, "00 00 03 E8")); Bike.remember(f(0x55, 0x0048, "00 00 03 E9")); Bike.remember(f(0x56, 0x023E, "00 08"))
        assertEquals("100.1 km", Bike.decoded()["Odometer"]); assertEquals("0.29 L/h", Bike.decoded()["Fuel flow"])
    }
}
