package org.openyconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openyconnect.protocol.Telemetry
import org.openyconnect.protocol.TripRecorder

class RideGapTest {
    private val gap = RideGap(180_000)

    @Test fun shortDropoutKeepsTheRide() {
        gap.open(1_000)
        assertTrue(gap.isOpen)
        assertFalse(gap.expired(180_999))
    }

    @Test fun longGapEndsTheRide() {
        gap.open(1_000)
        assertTrue(gap.expired(181_000))
    }

    @Test fun failedReconnectsDontExtendTheWait() {
        gap.open(1_000)
        gap.open(100_000)
        assertTrue(gap.expired(181_000))
    }

    @Test fun nextDropoutGetsAFreshWait() {
        gap.open(1_000)
        gap.close()
        assertFalse(gap.expired(500_000))
        gap.open(500_000)
        assertFalse(gap.expired(600_000))
    }

    @Test fun rideEndsAtItsLastSampleAndCountsDistanceAcrossTheGap() {
        val r = TripRecorder(0)
        r.sample(Telemetry(rpm = 3000, kmh = 36, odoKm = 100.0, fresh = true), 1_000)
        r.sample(Telemetry(rpm = 3000, kmh = 36, odoKm = 101.5, fresh = true), 121_000)
        val trip = r.snapshot(withTrace = true)
        assertEquals(121_000L, trip.end)
        assertEquals(1.5, trip.distanceKm, 1e-9)
    }
}
