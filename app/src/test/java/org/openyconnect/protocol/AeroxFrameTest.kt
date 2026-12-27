package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

/** Aerox 155 (unit Y08U-A00): same locals as the R15M under other message types. Captured at idle; odometer changed. */
class AeroxFrameTest {
    private val live = Frame(0x55, listOf(
        Local(0x0001, "06 05 00 05 23 41 BD 22 00 00 00 30 00 00 55 47 5C 00 C8 80 80 00 98 00 00 00 01 4E 00 80 8C 80 80".unhex()),
        Local(0x0048, "00 00 03 E9".unhex())), 0)
    private val fuel = Frame(0x56, listOf(Local(0x023E, "00 08".unhex())), 0)

    @Test fun messageTypesMapToTheR15mOnes() {
        assertEquals(0x6B, live.role)
        assertEquals(0x6C, fuel.role)
        assertEquals(0x6A, Frame(0x5B, emptyList(), 0).role)
        assertEquals(0x6B, Frame(0x6B, emptyList(), 0).role)
        assertEquals(0x59, Frame(0x59, emptyList(), 0).role)
    }

    @Test fun decodesIdlingEngine() {
        val t = Telemetry().update(live).update(fuel)
        assertEquals(1541, t.rpm)
        assertEquals(0, t.kmh)
        assertEquals(55, t.coolant)
        assertEquals(13.8, t.volts, 0.05)
        assertEquals(100.1, t.odoKm!!, 1e-9)
        assertEquals(0.29, t.fuelLph, 0.005)
    }
}
