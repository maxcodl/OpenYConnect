package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class TripTraceTest {
    private val t = Telemetry(rpm = 4000, kmh = 40, throttlePct = 42.5, coolant = 80, intake = 31, volts = 14.18, loadPct = 61.4,
        fuelMlPerS = 0.3, fresh = true)

    @Test fun everyReadingIsKeptEveryTwoSeconds() {
        val r = TripRecorder(0)
        for (i in 0..40) r.sample(t, i * 100L)
        val rows = r.snapshot(withTrace = true).trace.map { it.toList() }
        // s, km/h, rpm, coolant, throttle x 10, intake, volts x 10, load, L/h x 100
        assertEquals(listOf(0, 2, 4).map { listOf(it, 40, 4000, 80, 425, 31, 142, 61, 108) }, rows)
    }

    @Test fun ridesFromBeforeHaveOnlyTheFirstReadings() {
        val old = TripRecorder(0).snapshot().copy(trace = listOf(intArrayOf(0, 10, 2000, 60), intArrayOf(5, 20, 3000, 61)))
        assertEquals(listOf(0f to 10f, 5f to 20f), old.series(Trip.SPEED))
        assertEquals(emptyList<Pair<Float, Float>>(), old.series(Trip.THROTTLE))
    }

    @Test fun seriesAreInTheirOwnUnits() {
        val r = TripRecorder(0).apply { sample(t, 0) }.snapshot(withTrace = true)
        assertEquals(42.5f, r.series(Trip.THROTTLE).single().second); assertEquals(14.2f, r.series(Trip.VOLTS).single().second)
        assertEquals(1.08f, r.series(Trip.FUEL).single().second); assertEquals(61f, r.series(Trip.LOAD).single().second)
    }

    @Test fun theZeroVoltsSentAtKeyOffAreNotAReading() {
        val r = TripRecorder(0).apply { sample(t, 0); sample(t.copy(rpm = 0, volts = 0.0), 2_000) }.snapshot(withTrace = true)
        assertEquals(listOf(0f to 14.2f), r.series(Trip.VOLTS))
    }
}
