package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintenanceTest {
    private val oil = Maintenance.Item(1, "Engine oil", 3500, 120, lastOdo = 2701.0, lastDay = 1000)

    @Test fun neverEnteredHasNoStatus() {
        assertNull(Maintenance.status(oil.copy(lastOdo = -1.0), 5000.0, 1000))
        assertEquals(0, Maintenance.levels(listOf(oil.copy(lastOdo = -1.0)), 99_999.0, 99_999)[1L])
    }

    @Test fun fine() {
        val s = Maintenance.status(oil, 2701.0 + 1000, 1000 + 10)!!
        assertEquals(0, s.level)
        assertEquals(2500.0, s.kmLeft!!, 1e-9)
        assertEquals(110, s.daysLeft)
    }

    @Test fun overdueByKmOnly() {
        val s = Maintenance.status(oil, 2701.0 + 5713, 1000 + 10)!!
        assertEquals(2, s.level)
        assertTrue(s.byKm)
        assertEquals("Engine oil overdue by 2,213 km (last done at 2,701 km)", Maintenance.describe(oil, s))
    }

    @Test fun overdueByDaysOnly() {
        val s = Maintenance.status(oil, 2701.0 + 100, 1000 + 125)!!
        assertEquals(2, s.level)
        assertFalse(s.byKm)
        assertEquals("Engine oil overdue by 5 days (last done at 2,701 km)", Maintenance.describe(oil, s))
    }

    @Test fun soonAndOverdueBoundaries() {
        assertEquals(0, Maintenance.status(oil, 2701.0 + 3149, 1000)!!.level)
        assertEquals(1, Maintenance.status(oil, 2701.0 + 3150, 1000)!!.level) // 90 %
        assertEquals(1, Maintenance.status(oil, 2701.0 + 3499, 1000)!!.level)
        assertEquals(2, Maintenance.status(oil, 2701.0 + 3500, 1000)!!.level) // 0 km left
        assertEquals(2, Maintenance.status(oil, 2701.0, 1000 + 120)!!.level)  // 0 days left
    }

    @Test fun kmOnlyItemIgnoresTime() {
        val filter = oil.copy(everyDays = 0)
        val s = Maintenance.status(filter, 2701.0 + 10, 1000 + 5000)!!
        assertEquals(0, s.level)
        assertNull(s.daysLeft)
    }

    @Test fun noOdometerCountsTimeOnly() {
        val s = Maintenance.status(oil, null, 1000 + 110)!!
        assertNull(s.kmLeft)
        assertFalse(s.byKm)
        assertEquals(1, s.level)
        assertEquals("Engine oil due in 10 days (last done at 2,701 km)", Maintenance.describe(oil, s))
    }

    @Test fun alertsOncePerCrossing() {
        assertEquals(setOf(1L), Maintenance.risen(mapOf(1L to 0, 2L to 1), mapOf(1L to 1, 2L to 1)))
        assertEquals(setOf(2L), Maintenance.risen(mapOf(1L to 1, 2L to 1), mapOf(1L to 0, 2L to 2)))
        assertEquals(emptySet<Long>(), Maintenance.risen(mapOf(1L to 2), mapOf(1L to 2)))
    }

    @Test fun firstRunCarriesOldOilReminder() {
        val items = Maintenance.load("", 2701.0, 1000, 3000, 6)
        assertEquals(Maintenance.Item(1, "Engine oil", 3000, 182, 2701.0, 1000), items[0])
        assertEquals(Maintenance.Item(2, "Oil filter", 3000, 0, 2701.0, 1000), items[1])
        assertEquals(Maintenance.defaults.drop(2), items.drop(2))
        assertEquals(Maintenance.defaults, Maintenance.load("", -1.0, 0, 3000, 6))
    }

    @Test fun oldOilReminderIsCarriedToAScooterToo() {
        val aerox = Models.of("BLV8").service
        val items = Maintenance.load("", 5000.0, 1000, 3000, 6, aerox)
        assertEquals(Maintenance.Item(101, "Engine oil", 3000, 182, 5000.0, 1000), items[0])
        assertEquals(aerox.drop(1), items.drop(1)) // the final transmission oil is another job
    }

    @Test fun roundTrips() {
        val items = Maintenance.defaults.take(2) + oil.copy(id = 9, name = "100% synthetic \"oil\"")
        assertEquals(items, Maintenance.parse(Maintenance.encode(items)))
        assertEquals(emptyList<Maintenance.Item>(), Maintenance.load("[]", 2701.0, 1000, 3000, 6))
        val lv = mapOf(1L to 2, 6L to 1)
        assertEquals(lv, Maintenance.parseLevels(Maintenance.encodeLevels(lv)))
    }
}
