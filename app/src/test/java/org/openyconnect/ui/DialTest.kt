package org.openyconnect.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DialTest {
    @Test fun valueMapsOntoItsScale() {
        assertEquals(0.5f, Dial.frac("throttle", 50.0)!!, 1e-4f)
        assertEquals(0.5f, Dial.frac("battery", 13.0)!!, 1e-4f) // 10-16 V
    }

    @Test fun outOfRangeStopsAtTheEnds() {
        assertEquals(0f, Dial.frac("battery", 0.0)!!, 0f)
        assertEquals(1f, Dial.frac("coolant", 200.0)!!, 0f)
    }

    @Test fun noReadingOrNoScaleMeansNoPointer() {
        assertNull(Dial.frac("coolant", null))
        assertNull(Dial.frac("clock", 5.0))
    }
}
