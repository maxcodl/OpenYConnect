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

    // FF67 with made-up numbers: seconds stopped, then per 20 km/h band.
    private val ff67 = ("0000753000015F90000111700000753000001F40000005DC000001F4" + "00".repeat(42))
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun lifetimeSpeedIsReadFromTheEcu() {
        val s = Usage.speeds(ff67)!!
        assertEquals(30000L, s.stoppedS)
        assertEquals(listOf<Long>(90000, 70000, 30000, 8000, 1500, 500), s.bandS)
        assertEquals(80, s.below40Pct)
    }

    @Test fun noSpeedChartWithoutRidingTime() {
        assertNull(Usage.speeds(ByteArray(70)))
        assertNull(Usage.speeds(ff67.copyOf(20)))
    }

    @Test fun speedBandLabelsFollowTheUnit() {
        assertEquals(listOf("1-20", "20-40", "40-60", "60-80", "80-100", "100+"), Usage.speedLabels { it })
        assertEquals(listOf("1-12", "12-25", "25-37", "37-50", "50-62", "62+"), Usage.speedLabels { it / 1.609344 })
    }

    @Test fun startRangesAreNamedByTemperature() {
        val temps = mapOf(5 to 20, 6 to 30, 7 to 45, 8 to 85)
        assertEquals(listOf("~20°", "~30°", "~45°", "~85°"), Usage.startLabels(listOf(0, 0, 0, 0, 0, 1, 2, 0, 3, 0, 0, 0), temps) { it })
        assertEquals(listOf("~68°"), Usage.startLabels(listOf(0, 0, 0, 0, 0, 1), temps) { it * 9 / 5 + 32 })
    }

    @Test fun aRangeWithoutKnownTemperatureNamesNone() {
        assertNull(Usage.startLabels(starts, mapOf(5 to 20, 6 to 30)) { it })
        assertNull(Usage.startLabels(List(12) { 0L }, mapOf(5 to 20)) { it })
    }

    @Test fun shortTimes() =
        assertEquals(listOf("25h", "2.2h", "25m", "1m", "0"), listOf<Long>(90000, 8000, 1500, 20, 0).map(Usage::shortTime))
}
