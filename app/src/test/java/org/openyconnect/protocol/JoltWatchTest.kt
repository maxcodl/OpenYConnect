package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class JoltWatchTest {
    /** Feeds speeds 10 times a second, as the Aerox sends them; [speed] gives km/h at a second. */
    private fun ride(seconds: Int, w: JoltWatch = JoltWatch(), from: Int = 0, speed: (Double) -> Double): List<List<Int>> {
        for (i in 0..seconds * 10) w.check(speed(i / 10.0).toInt(), from * 1000L + i * 100L, from + i / 10)
        return w.events().map { it.toList() }
    }

    @Test fun gentleRidingHasNoEvents() = // 0 to 50 km/h in 10 s and back
        assertEquals(emptyList<List<Int>>(), ride(20) { t -> if (t < 10) t * 5 else 100 - t * 5 })

    @Test fun hardBrakingIsOneEventWithItsStrength() { // 54 to 0 km/h in 3 s = 5 m/s²
        val e = ride(20) { t -> (54 - (t - 10).coerceIn(0.0, 3.0) * 18) }.single()
        assertEquals(JoltWatch.BRAKE, e[1])
        assertEquals(50.0, e[2].toDouble(), 3.0)
        assertEquals(54.0, e[3].toDouble(), 3.0)
        assertEquals(10.0, e[0].toDouble(), 1.0)
    }

    @Test fun hardAccelerationIsAnEvent() { // 0 to 36 km/h in 3 s = 3.3 m/s²
        val e = ride(20) { t -> (t - 5).coerceIn(0.0, 3.0) * 12 }.single()
        assertEquals(JoltWatch.ACCEL, e[1]); assertEquals(33.0, e[2].toDouble(), 3.0)
    }

    @Test fun twoBrakingsFarApartAreTwoEvents() =
        assertEquals(2, ride(40) { t -> 60 - (t - 5).coerceIn(0.0, 1.5) * 16 - (t - 25).coerceIn(0.0, 1.5) * 16 }.size)

    /** After a lost link the speed may have changed a lot; that is not braking. */
    @Test fun aPauseInTheDataIsNotBraking() {
        val w = JoltWatch()
        ride(5, w) { 60.0 }
        assertEquals(emptyList<List<Int>>(), ride(5, w, from = 8) { 10.0 })
    }

    @Test fun theRecorderKeepsEvents() {
        val r = TripRecorder(1_000_000)
        for (i in 0..200) r.sample(Telemetry(rpm = 4000, kmh = (54 - (i / 10.0 - 10).coerceIn(0.0, 3.0) * 18).toInt(), fresh = true), 1_000_000 + i * 100L)
        assertEquals(listOf(JoltWatch.BRAKE), r.snapshot(withTrace = true).events.map { it[1] })
        assertEquals(0, r.snapshot().events.size)
    }
}
