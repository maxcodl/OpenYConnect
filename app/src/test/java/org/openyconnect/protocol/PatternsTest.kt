package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PatternsTest {
    /** North along one road at 10 m/s from [fromM], a fix every 2 s; bumps at these metres, each fix [offM] to the side. */
    private fun ride(n: Int, vararg bumpsAtM: Int, fromM: Int = 0, toM: Int = 1000, offM: Double = 0.0): Trip {
        fun s(m: Int) = (m - fromM) / 10
        val track = (fromM..toM step 20).map { intArrayOf(s(it), 1_300_000 + Math.round(it / 1.11).toInt(), 7_700_000 + Math.round(offM / 1.08).toInt()) }
        return Trip(n * 1000L, n * 1000L + 1, 1.0, 30.0, 100.0, 100.0, 36, 5000, 84, null, track = track,
            events = bumpsAtM.map { intArrayOf(s(it), JoltWatch.BUMP, 80, 36) })
    }
    private fun spots(vararg t: Trip) = Patterns.spots(t.toList()).map { Math.round((it.lat - 13.0) * 1e5 * 1.11 / 50) * 50 to (it.hits to it.passes) }

    @Test fun aBumpOnSeveralRidesIsASpot() =
        assertEquals(listOf(400L to (3 to 3)), spots(ride(1, 400), ride(2, 410, offM = 6.0), ride(3, 390, 800, offM = -5.0)))

    @Test fun oneRideAloneProvesNothing() = assertEquals(emptyList<Any>(), spots(ride(1, 400, 410, 420), ride(2, 800)))

    @Test fun aSpotMostRidesPassWithoutAKnockIsDropped() =
        assertEquals(emptyList<Any>(), spots(ride(1, 400), ride(2, 400), ride(3), ride(4), ride(5)))

    @Test fun ridesElsewhereDoNotCountAsPasses() =
        assertEquals(listOf(400L to (2 to 2)), spots(ride(1, 400), ride(2, 400), ride(3, fromM = 2000, toM = 3000), ride(4, fromM = 2000, toM = 3000), ride(5, fromM = 2000, toM = 3000)))

    @Test fun neighbouringBumpsStaySeparate() =
        assertEquals(listOf(400L to (2 to 2), 500L to (2 to 2)), spots(ride(1, 400, 500), ride(2, 400, 500)).sortedBy { it.first })

    @Test fun brakingIsNoBump() = assertEquals(emptyList<Any>(),
        spots(*(1..3).map { n -> ride(n, 400).let { it.copy(events = it.events.map { e -> intArrayOf(e[0], JoltWatch.BRAKE, 30, 40) }) } }.toTypedArray()))

    /** Minutes of standing (0), slow (1) or fast (2) riding. */
    private fun mixed(minutes: List<Int>, seed: Int = 1): Trip {
        val r = Random(seed)
        val rows = minutes.flatMapIndexed { m, kind -> (0 until 30).map { i ->
            val v = when (kind) { 0 -> 0; 1 -> r.nextInt(10, 22); else -> r.nextInt(38, 50) }
            intArrayOf((m * 30 + i) * 2, v, 3000, 84, 100, 30, 141, 40, when (kind) { 0 -> 35; 1 -> 60; else -> 120 })
        } }
        return Trip(seed.toLong(), 0, 5.0, 100.0, 60.0, 60.0, 50, 5000, 84, null, rows)
    }

    @Test fun findsTheKindsOfRidingWithoutBeingTold() {
        val order = (0 until 100).map { if (it % 10 == 0) 0 else if (it % 10 < 5) 1 else 2 } // 10, 40 and 50 minutes
        val s = Patterns.styles(listOf(mixed(order.shuffled(Random(3)))))!!
        // Slowest first. The very last minute is a reading short and left out.
        listOf(0.10, 0.40, 0.50).zip(s).forEach { (want, got) -> assertEquals(want, got.time, 0.015) }
        assertEquals(3, s.size)
        assertTrue("$s", s[0].standing > 0.9 && s[1].kmh in 14.0..18.0 && s[2].kmh in 41.0..46.0)
        assertTrue("$s", s[2].kmPerL > s[1].kmPerL)
    }

    @Test fun givesTheSameAnswerEveryTime() {
        val t = listOf(mixed((0 until 90).map { it % 3 }))
        assertEquals(Patterns.styles(t), Patterns.styles(t))
    }

    @Test fun oneKindOfRidingIsNotCutIntoThree() = assertNull(Patterns.styles(listOf(mixed(List(100) { 2 }))))
    @Test fun needsAnHour() = assertNull(Patterns.styles(listOf(mixed((0 until 40).map { it % 3 }))))
}
