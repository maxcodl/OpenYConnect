package org.openyconnect.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetRowsTest {
    private fun rows(vararg w: Pair<String, Boolean>) = Widgets.rows(w.map { WidgetCfg(it.first, it.second) }).map { r -> r.map { it.id } }

    @Test fun halvesPairUpInOrderAndWideOnesStandAlone() = assertEquals(
        listOf(listOf("gauge"), listOf("coolant", "battery"), listOf("fuel"), listOf("trip"), listOf("load")),
        rows("gauge" to true, "coolant" to false, "battery" to false, "fuel" to false, "trip" to true, "load" to false))

    @Test fun nothingToShow() = assertEquals(emptyList<List<String>>(), rows())

    @Test fun defaultDashboardShowsEngineLoadAndLeavesNoGaps() {
        val rows = Widgets.rows(Widgets.default)
        assertEquals(listOf("load"), rows.flatten().map { it.id }.filter { it == "load" })
        assertEquals(emptyList<String>(), rows.filter { it.size == 1 && !it[0].wide }.map { it[0].id })
    }
}
