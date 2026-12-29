package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class PairingTest {
    /** R15M units advertise YCCU_, an Aerox 155 unit (Y08U-A00) advertises YSCCU_. */
    @Test fun looksForBothUnitNames() =
        assertEquals(listOf("YCCU_00000000000001", "YSCCU_00000000000001"), Pairing.advertisedNames("00000000000001"))
}
