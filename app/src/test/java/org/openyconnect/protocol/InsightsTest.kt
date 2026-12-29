package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class InsightsTest {
    /** A made-up scooter: fuel follows speed and acceleration, times [thirst]. */
    private fun ride(n: Int, minutes: Int = 10, oddRange: Boolean = false, thirst: Double = 1.0, load: Double = 1.0, coolant: Int = 84, volts: Int = 141, full: Boolean = true): Trip {
        val rnd = Random(n); var v = 0.0; var aim = 10.0
        val trace = ArrayList<IntArray>(); var last = 0.0; var km = 0.0; var ml = 0.0
        for (i in 0..minutes * 30) {
            if (i % 12 == 0) aim = if (rnd.nextInt(6) == 0) 0.0 else rnd.nextDouble(4.0, 16.0)
            v += (aim - v).coerceIn(-2.4, 2.0); val a = (v - last) / 2; last = v
            val f = (0.095 + 0.011 * v + 0.00005 * v * v * v + 0.024 * maxOf(a, 0.0) * v - 0.012 * maxOf(-a, 0.0) * v).coerceAtLeast(0.02) * thirst * (if (oddRange && v in 6.0..9.0) 3.0 else 1.0)
            km += v * 2 / 1000; ml += f * 2
            val row = intArrayOf(i * 2, Math.round(v * 3.6).toInt(), 1600 + (v * 300).toInt(), coolant, 200, 35, volts, ((25 + 2 * v + 6 * maxOf(a, 0.0)) * load).toInt(), Math.round(f * 360).toInt())
            trace += if (full) row else row.copyOf(4)
        }
        return Trip(n * 1_000_000L, n * 1_000_000L + minutes * 60_000L, km, ml, minutes * 60.0, minutes * 55.0, 57, 6000, coolant, null, trace)
    }
    private fun rides(n: IntRange) = n.map { ride(it) }

    @Test fun fuelIsSplitByWhatTheScooterWasDoing() {
        // 10 s each: standing, speeding up, steady, slowing; at 1, 4, 2 and 0.5 L/h.
        fun row(s: Int, kmh: Int, lph: Int) = intArrayOf(s, kmh, 3000, 84, 0, 30, 141, 40, lph)
        val rows = (0..10 step 2).map { row(it, 0, 100) } + (12..20 step 2).map { row(it, (it - 10) * 4, 400) } +
            (22..30 step 2).map { row(it, 40, 200) } + (32..40 step 2).map { row(it, 40 - (it - 30) * 4, 50) }
        val s = Insights.split(listOf(ride(1).copy(trace = rows)))!!
        assertEquals(listOf(25, 25, 25, 25), s.map { Math.round(it.time * 100).toInt() })
        assertEquals(1.0, s.sumOf { it.fuel }, 1e-9)
        assertEquals(Insights.Doing.SPEEDING_UP, s.maxBy { it.fuel }.doing)
        assertTrue(s.first { it.doing == Insights.Doing.STANDING }.fuel in 0.10..0.20)
    }

    @Test fun nothingWithoutFuelReadings() {
        assertNull(Insights.split(listOf(ride(1, full = false)))); assertNull(Insights.split(emptyList()))
        val r = Insights.report(rides(1..8).map { it.copy(trace = it.trace.map { x -> x.copyOf(4) }) })
        assertEquals(0.0, r.knownKm, 0.0); assertNull(r.fuelError); assertNull(r.best); assertEquals(emptyMap<Long, Double>(), r.fuelVsUsual)
    }

    @Test fun learnsTheFuelARideNeeds() {
        val r = Insights.report(rides(1..8))
        assertTrue("error ${r.fuelError}", r.fuelError!! < 0.03)
        assertTrue("${r.fuelVsUsual}", r.fuelVsUsual.size == 8 && r.fuelVsUsual.values.all { it in -0.05..0.05 })
    }

    @Test fun theFormulaStaysWhileTreesAreNoBetter() {
        val r = Insights.report(rides(1..8))
        assertEquals(false, r.byTrees); assertEquals(r.formulaError!!, r.fuelError!!, 0.0)
        assertTrue("${r.treesError}", r.treesError!! < 0.08) // but they learned too
    }

    @Test fun treesTakeOverWhenTheyAreClearlyBetter() {
        // Three times as thirsty between 22 and 32 km/h only: no formula in speed and acceleration has that shape.
        val r = Insights.report((1..12).map { ride(it, minutes = 3 + it, oddRange = true) })
        assertTrue("trees ${r.treesError} formula ${r.formulaError}", r.byTrees && r.treesError!! < 0.9 * r.formulaError!!)
        assertEquals(r.treesError!!, r.fuelError!!, 0.0)
        assertEquals(r.treesError!!, r.fuelVsUsual.values.map { Math.abs(it) }.average(), 1e-9)
    }

    @Test fun aThirstyRideStandsOutAndDoesNotTeachItself() {
        val r = Insights.report(rides(1..8) + ride(9, thirst = 1.3))
        assertEquals(0.3, r.fuelVsUsual.getValue(9_000_000L), 0.05)
    }

    @Test fun staysQuietWithTooFewRides() {
        val r = Insights.report(rides(1..4))
        assertNull(r.fuelError); assertEquals(emptyMap<Long, Double>(), r.fuelVsUsual)
    }

    @Test fun staysQuietWhenItGuessesBadly() {
        val r = Insights.report((1..8).map { ride(it, thirst = if (it % 2 == 0) 0.6 else 1.5) })
        assertNull(r.fuelError); assertEquals(emptyMap<Long, Double>(), r.fuelVsUsual)
    }

    @Test fun findsTheSpeedsThatNeedLeastFuel() {
        val b = Insights.report(rides(1..12)).best!!
        assertTrue("$b", b.from <= 40 && b.to in 40..60 && b.kmPerL > (b.fastKmPerL ?: 0.0))
    }

    private fun drifts(vararg last: Trip) = Insights.report((1..40).map { ride(it) } + last).let { assertEquals(0.0, it.learnKm, 0.0); it.drifts.map { d -> d.kind } }

    @Test fun aHealthyScooterGetsNoWarning() = assertEquals(emptyList<Insights.Kind>(), drifts(ride(41), ride(42), ride(43)))

    @Test fun lastingChangesAreReported() {
        assertEquals(listOf(Insights.Kind.FUEL), drifts(ride(41, thirst = 1.25), ride(42, thirst = 1.25), ride(43, thirst = 1.25)))
        assertEquals(listOf(Insights.Kind.LOAD), drifts(ride(41, load = 1.25), ride(42, load = 1.25), ride(43, load = 1.25)))
        assertEquals(listOf(Insights.Kind.COOLANT), drifts(ride(41, coolant = 93), ride(42, coolant = 92), ride(43, coolant = 93)))
        assertEquals(listOf(Insights.Kind.VOLTS), drifts(ride(41, volts = 135), ride(42, volts = 134), ride(43, volts = 135)))
    }

    @Test fun oneOddRideIsNoWarning() = assertEquals(emptyList<Insights.Kind>(), drifts(ride(41), ride(42, thirst = 1.5, coolant = 98), ride(43)))

    @Test fun aChangeForTheBetterIsNoWarning() = assertEquals(emptyList<Insights.Kind>(),
        drifts(ride(41, thirst = 0.7, load = 0.7, volts = 147), ride(42, thirst = 0.7, load = 0.7, volts = 147), ride(43, thirst = 0.7, load = 0.7, volts = 147)))

    @Test fun saysHowMuchIsStillToLearn() {
        val r = Insights.report(rides(1..10))
        assertEquals(emptyList<Insights.Drift>(), r.drifts)
        assertEquals(Insights.LEARN_KM - r.knownKm, r.learnKm, 1e-9); assertTrue(r.learnKm > 0)
    }
}
