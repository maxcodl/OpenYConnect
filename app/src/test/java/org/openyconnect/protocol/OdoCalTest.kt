package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class OdoCalTest {
    @Test fun oneReadingShiftsTheOdometer() = assertEquals(1010.0, OdoCal.shown(1060.0, listOf(1050.0 to 1000.0)), 1e-9)

    /** The dash shows whole km: over 100 km that alone is a 1 % error, as large as the drift being corrected. */
    @Test fun theRateNeedsTwoHundredKm() {
        assertEquals(null, OdoCal.rate(listOf(1000.0 to 1000.0, 1199.0 to 1195.0)))
        assertEquals(0.98, OdoCal.rate(listOf(1000.0 to 1000.0, 1200.0 to 1196.0))!!, 1e-9)
    }

    @Test fun theDriftIsCorrectedFromTheLatestReading() =
        assertEquals(1294.0, OdoCal.shown(1300.0, listOf(1000.0 to 1000.0, 1200.0 to 1196.0)), 1e-9)
}
