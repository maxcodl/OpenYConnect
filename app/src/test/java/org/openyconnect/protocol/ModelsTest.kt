package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
    @Test fun aeroxHasNoGears() = assertFalse(Models.hasGears("BLV8"))

    @Test fun otherAndUnknownModelsKeepTheirGear() {
        assertTrue(Models.hasGears("BPD1"))
        assertTrue(Models.hasGears("XXXX"))
        assertTrue(Models.hasGears(null))
    }

    @Test fun names() {
        assertEquals("Yamaha R15M", Models.name("BPD1"))
        assertEquals("Yamaha Aerox 155", Models.name("BLV8"))
        assertEquals("Yamaha", Models.name("XXXX"))
        assertNull(Models.name(null))
    }
}
