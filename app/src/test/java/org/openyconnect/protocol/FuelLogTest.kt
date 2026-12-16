package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelLogTest {
    private fun fill(t: Long, l: Double, full: Boolean, odo: Double? = null) = FuelLog.Fill(t, l, full, 0.0, odo)

    @Test fun noFullTankMeansUnknown() {
        assertNull(FuelLog.level(listOf(fill(1, 2.0, false)), 11.0, 10) { _, _ -> 0.0 })
    }

    @Test fun fullThenBurnThenPartial() {
        // full at t=0, burn 3 L by t=10, add 2 L, burn 1 L by t=20 → 11 - 3 + 2 - 1 = 9
        val burned = { a: Long, b: Long -> (if (a < 10 && b >= 10) 3.0 else 0.0) + (if (a <= 10 && b >= 20) 1.0 else 0.0) }
        assertEquals(9.0, FuelLog.level(listOf(fill(0, 0.0, true), fill(10, 2.0, false)), 11.0, 20, burned)!!, 1e-9)
    }

    @Test fun partialCantOverfill() {
        assertEquals(11.0, FuelLog.level(listOf(fill(0, 0.0, true), fill(5, 4.0, false)), 11.0, 6) { _, _ -> 0.0 }!!, 1e-9)
    }

    @Test fun pumpToPumpEconomy() {
        val e = FuelLog.economy(listOf(fill(0, 0.0, true, 1000.0), fill(5, 2.0, false), fill(9, 4.0, true, 1240.0)))
        assertEquals(40.0, e[9L]!!, 1e-9) // 240 km on 2 + 4 L
    }

    @Test fun roundTrip() {
        val l = listOf(FuelLog.Fill(5, 3.5, false, 360.0, 7544.6), FuelLog.Fill(1, 0.0, true, 0.0, null))
        assertEquals(l.sortedBy { it.time }, FuelLog.parse(FuelLog.encode(l)))
    }
}

class ParseNumberTest {
    @Test fun decimalsAndThousands() {
        assertEquals(1.5, parseNumber("1,5")!!, 0.0)
        assertEquals(1.5, parseNumber(" 1.5 ")!!, 0.0)
        assertEquals(7572.0, parseNumber("7,572")!!, 0.0)
        assertEquals(7571.7, parseNumber("7,571.7")!!, 1e-9)
        assertEquals(12.0, parseNumber("12")!!, 0.0)
    }

    @Test fun rejectsGarbage() {
        listOf("", "1..2", "-5", "NaN", "Infinity", "abc", "1,2,3").forEach { assertNull(it, parseNumber(it)) }
    }
}
