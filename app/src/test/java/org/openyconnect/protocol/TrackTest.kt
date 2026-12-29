package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackTest {
    // [seconds, lat x 1e5, lon x 1e5]; 100 units of latitude are about 111 m.
    private fun at(s: Int, lat: Int, lon: Int = 0) = intArrayOf(s, lat, lon)
    private fun trip(vararg track: IntArray) = Trip(0, 0, 0.0, 0.0, 0.0, 0.0, 0, 0, 0, null, track = track.toList())
    private fun sizes(t: Trip) = t.trackParts().map { it.size }

    @Test fun aSteadyTrackStaysWhole() = assertEquals(listOf(3), sizes(trip(at(0, 0), at(2, 20), at(4, 40))))

    @Test fun theLineBreaksWhereGpsWasOffWhileRiding() =
        assertEquals(listOf(2, 2), sizes(trip(at(0, 0), at(2, 20), at(180, 900), at(182, 920))))

    @Test fun waitingAtALightIsNotAGap() = // no fixes while standing still
        assertEquals(listOf(3), sizes(trip(at(0, 0), at(2, 20), at(120, 30))))

    @Test fun aRouteCoveringOnlyPartOfTheRideIsIncomplete() {
        val route = arrayOf(at(0, 0), at(2, 20), at(4, 40))
        fun ridingUntil(s: Int) = trip(*route).copy(trace = (0..s step 5).map { intArrayOf(it, 30, 4000, 80) })
        assertEquals(false, ridingUntil(20).routeIncomplete)
        assertEquals(true, ridingUntil(300).routeIncomplete)
        assertEquals(true, trip(at(0, 0), at(2, 20), at(180, 900), at(182, 920)).routeIncomplete)
    }

    @Test fun aMomentOfTheRideHasAPlace() {
        val t = trip(at(0, 0), at(4, 40, 80), at(180, 900), at(182, 920))
        assertEquals(20e-5, t.placeAt(2)!!.first, 1e-9); assertEquals(40e-5, t.placeAt(2)!!.second, 1e-9)
        assertEquals(null, t.placeAt(90)) // GPS was off
        assertEquals(null, t.placeAt(500)); assertEquals(null, trip().placeAt(0))
    }

    @Test fun loneFixesDrawNothing() {
        assertEquals(emptyList<Int>(), sizes(trip(at(0, 0), at(200, 900))))
        assertEquals(emptyList<Int>(), sizes(trip()))
    }

    @Test fun theRouteIsColouredBySpeed() { // bands of 20 km/h, as in the speed chart
        val t = trip(at(0, 0), at(5, 20), at(10, 60), at(15, 120), at(20, 180))
            .copy(trace = listOf(at(0, 10), at(5, 10), at(10, 50), at(15, 50), at(20, 50)))
        // Runs share their end points, so the line has no holes.
        assertEquals(listOf(0 to 0..1, 1 to 1..2, 2 to 2..4), t.speedRuns(t.trackParts()[0]))
    }

    @Test fun aRideWithoutSpeedsGetsOnePlainRun() {
        val t = trip(at(0, 0), at(2, 20), at(4, 40))
        assertEquals(listOf(null to 0..2), t.speedRuns(t.trackParts()[0]))
    }
}
