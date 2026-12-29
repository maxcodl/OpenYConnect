package org.openyconnect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteRequestsTest {
    @Test fun resultArrivingAfterStopIsStale() {
        val r = RouteRequests()
        val id = r.begin()
        r.cancel()
        assertFalse(r.isCurrent(id))
    }

    @Test fun newerRequestReplacesOlder() {
        val r = RouteRequests()
        val old = r.begin()
        val new = r.begin()
        assertFalse(r.isCurrent(old))
        assertTrue(r.isCurrent(new))
    }
}
