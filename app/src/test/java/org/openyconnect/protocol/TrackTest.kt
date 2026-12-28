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

    @Test fun loneFixesDrawNothing() {
        assertEquals(emptyList<Int>(), sizes(trip(at(0, 0), at(200, 900))))
        assertEquals(emptyList<Int>(), sizes(trip()))
    }
}
