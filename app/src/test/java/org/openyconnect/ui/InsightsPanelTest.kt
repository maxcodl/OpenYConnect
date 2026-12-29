package org.openyconnect.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import org.openyconnect.protocol.Insights

class InsightsPanelTest {
    private fun report(error: Double?, off: Double?) = Insights.Report(50.0, error, off?.let { mapOf(1L to it) }.orEmpty(), null, emptyList(), false, 150.0)

    @Test fun onlyClearDifferencesAreCalledOut() {
        assertTrue(rideText(report(0.07, 0.10), 1).startsWith("Fuel use was normal"))
        assertTrue(rideText(report(0.07, 0.20), 1).startsWith("Took about 20% more"))
        assertTrue(rideText(report(0.07, -0.20), 1).startsWith("Took about 20% less"))
    }

    @Test fun saysWhyItCannotCompare() {
        assertTrue(rideText(report(null, null), 1).contains("needs more rides"))
        assertTrue(rideText(report(0.07, null), 1).startsWith("Too short"))
    }
}
