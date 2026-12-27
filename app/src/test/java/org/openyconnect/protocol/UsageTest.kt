package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageTest {
    private val starts = listOf<Long>(0, 0, 0, 0, 0, 10, 30, 0, 60, 0, 0, 0)

    @Test fun onlyTheRangesInUseAreShown() = // a gap inside stays, the empty ends go
        assertEquals(listOf<Long>(10, 30, 0, 60), Usage.used(starts))

    @Test fun warmestShare() = assertEquals(60, Usage.warmestPct(starts))

    @Test fun ridesAreGroupedByDistance() = // <2, 2-5, 5-10, 10-20, 20+
        assertEquals(listOf(2, 1, 0, 1, 2), Usage.byDistance(listOf(0.4, 1.99, 2.0, 10.0, 20.0, 85.0)))

    @Test fun nothingRecordedYet() {
        assertEquals(emptyList<Long>(), Usage.used(List(12) { 0L }))
        assertNull(Usage.warmestPct(List(12) { 0L }))
        assertEquals(listOf(0, 0, 0, 0, 0), Usage.byDistance(emptyList()))
    }
}
