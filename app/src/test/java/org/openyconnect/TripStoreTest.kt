package org.openyconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.openyconnect.protocol.Trip
import java.io.File

class TripStoreTest {
    @get:Rule val dir = TemporaryFolder()
    private fun file() = File(dir.root, "trips.json")

    @Test fun unreadableHistoryIsSetAsideNotLost() {
        file().writeText("[{\"start\":12")
        assertEquals(emptyList<Trip>(), TripStore.read(file(), now = 42))
        assertFalse(file().exists())
        assertEquals("[{\"start\":12", File(dir.root, "trips.json.bad-42").readText())
    }

    @Test fun missingHistoryIsEmptyWithNothingSetAside() {
        assertEquals(emptyList<Trip>(), TripStore.read(file(), now = 42))
        assertTrue(dir.root.list()!!.isEmpty())
    }

    @Test fun goodHistoryLoadsAndStaysInPlace() {
        file().writeText(TripStore.toJson(listOf(Trip(1, 2, 3.0, 4.0, 5.0, 6.0, 7, 8, 9, null))).toString())
        assertEquals(listOf(1L), TripStore.read(file(), now = 42).map { it.start })
        assertTrue(file().exists())
    }
}
