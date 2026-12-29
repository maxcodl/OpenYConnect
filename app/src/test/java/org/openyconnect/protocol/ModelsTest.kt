package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
    private val aerox = Models.of("BLV8")

    @Test fun aeroxIsAScooter() {
        assertEquals("Yamaha Aerox 155", aerox.name)
        assertFalse(aerox.gears)
        assertEquals(5.5f, aerox.tankL)
    }

    @Test fun aeroxServiceListHasABeltAndNoChain() {
        val names = aerox.service.map { it.name.lowercase() }
        assertTrue(names.any { "belt" in it })
        assertTrue(names.none { "chain" in it || "swingarm" in it })
        assertEquals(aerox.service, Maintenance.load("", -1.0, 0, 3000, 6, aerox.service))
    }

    @Test fun aeroxThrottleReaches100() { // its sensor stops at 85.0-85.4 with the grip fully turned
        assertEquals(0.0, aerox.throttle(0.0), 1e-9)
        assertEquals(50.0, aerox.throttle(42.5), 1e-9)
        assertEquals(100.0, aerox.throttle(85.0), 1e-9)
        assertEquals(100.0, aerox.throttle(85.4), 1e-9)
        assertEquals(85.0, Models.of("BPD1").throttle(85.0), 1e-9)
    }

    @Test fun onlyTheAeroxDashHasNoText() {
        assertFalse(aerox.dashText)
        assertTrue(Models.of("BPD1").dashText); assertTrue(Models.of(null).dashText)
    }

    @Test fun otherAndUnknownModelsKeepTheR15mSetup() {
        assertEquals("Yamaha R15M", Models.of("BPD1").name)
        assertEquals("Yamaha", Models.of("XXXX").name)
        for (m in listOf(Models.of("BPD1"), Models.of("XXXX"), Models.of(null))) {
            assertTrue(m.gears); assertEquals(11f, m.tankL); assertEquals(Maintenance.defaults, m.service)
        }
    }
}
