package org.openyconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBackupTest {
    private val day = 86_400_000L

    @Test fun dueWeekly() {
        assertTrue(AutoBackup.due(now = 100 * day, last = 0))
        assertFalse(AutoBackup.due(now = 100 * day, last = 94 * day))
        assertTrue(AutoBackup.due(now = 100 * day, last = 93 * day))
    }

    @Test fun dueWhenTheClockWentBackwards() = assertTrue(AutoBackup.due(now = 10 * day, last = 50 * day))

    @Test fun removesOnlyTheOldestAutomaticBackups() {
        val names = listOf("OpenYConnect-auto-20260105-0900.json", "OpenYConnect-auto-20260126-0900.json", "OpenYConnect-auto-20260112-0900.json",
            "OpenYConnect-auto-20260119-0900.json", "OpenYConnect-auto-20260202-0900.json", "OpenYConnect-full-20250101.json", "holiday.json",
            "OpenYConnect-auto-20250101-0900 (my copy).json")
        assertEquals(listOf("OpenYConnect-auto-20260105-0900.json"), AutoBackup.expired(names))
    }

    @Test fun removesNothingWhileTheRideHistoryIsDamaged() =
        assertEquals(emptyList<String>(), AutoBackup.expired((1..9).map { "OpenYConnect-auto-2026010$it-0900.json" }, keepAll = true))

    @Test fun keepsEverythingUpToTheLimit() =
        assertEquals(emptyList<String>(), AutoBackup.expired(listOf("OpenYConnect-auto-20260105-0900.json")))
}
