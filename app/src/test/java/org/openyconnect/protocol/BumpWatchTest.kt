package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BumpWatchTest {
    /** 100 samples a second with the phone lying at an angle, road noise of [noise] m/s², and hits (second to m/s² up). */
    private fun ride(seconds: Int, noise: Double, vararg hits: Pair<Double, Double>, sideways: Boolean = false): List<Pair<Long, Double>> {
        val w = BumpWatch(); val rnd = Random(1); val out = ArrayList<Pair<Long, Double>>()
        val up = doubleArrayOf(0.6, 0.0, 0.8); val side = doubleArrayOf(0.8, 0.0, -0.6)
        for (i in 0 until seconds * 100) {
            val s = i / 100.0
            var a = rnd.nextDouble(-noise, noise)
            // A hit: up, then down, 0.3 s in all.
            for ((at, peak) in hits) if (s >= at && s < at + 0.3) a += peak * Math.sin((s - at) / 0.3 * 2 * Math.PI)
            val v = DoubleArray(3) { k -> up[k] * 9.81 + (if (sideways) side else up)[k] * a }
            w.add(1_000_000L + i * 10, v[0].toFloat(), v[1].toFloat(), v[2].toFloat())?.let { out += it }
        }
        return out
    }

    @Test fun aHardKnockIsFoundOnceAtItsTime() {
        val (ms, peak) = ride(30, 1.0, 20.0 to 9.0).single()
        assertTrue("$ms", ms in 1_020_000L..1_020_300L); assertTrue("$peak", peak in 6.0..11.0)
    }

    @Test fun twoKnocksApartAreTwo() = assertEquals(2, ride(40, 1.0, 20.0 to 9.0, 25.0 to 9.0).size)
    @Test fun frontAndRearWheelAreOne() = assertEquals(1, ride(40, 1.0, 20.0 to 9.0, 20.5 to 8.0).size)
    @Test fun smoothRoadHasNone() = assertEquals(0, ride(60, 1.5).size)
    @Test fun smallKnocksAreIgnored() = assertEquals(0, ride(30, 0.5, 20.0 to 2.5).size)
    @Test fun aRoughRoadIsNotAStringOfBumps() = assertEquals(0, ride(60, 6.0, 20.0 to 3.0).size)
    @Test fun brakingIsNotABump() = assertEquals(0, ride(30, 1.0, 20.0 to 7.0, sideways = true).size)

    @Test fun theRideKeepsOnlyBumpsAtSpeedInOrder() {
        fun t(kmh: Int) = Telemetry(rpm = 4000, kmh = kmh, fresh = true)
        val r = TripRecorder(0)
        r.sample(t(0), 1000); r.bump(1000, 8.0)              // paddock stand
        r.sample(t(30), 2000); r.sample(t(30), 3000); r.bump(2500, 7.26)
        r.sample(t(5), 3400); r.sample(t(5), 4500)           // no speed change within the braking limit's window
        r.bump(100_000, 9.0)                                  // long after the last speed
        assertEquals(listOf(listOf(2, 3, 73, 30)), r.snapshot(withTrace = true).events.filter { it[1] == JoltWatch.BUMP }.map { it.toList() })
        assertEquals(r.snapshot(withTrace = true).events.map { it[0] }.sorted(), r.snapshot(withTrace = true).events.map { it[0] })
    }
}
