package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapLinksTest {
    @Test fun placePinBeatsViewport() = assertEquals(12.9716 to 77.5946,
        MapLinks.coords("https://www.google.com/maps/place/Cubbon+Park/@12.9763,77.5929,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d12.9716!4d77.5946"))

    @Test fun geoUri() = assertEquals(19.076 to 72.8777, MapLinks.coords("geo:19.076,72.8777?z=15"))

    @Test fun navigationIntent() = assertEquals(28.6139 to 77.209, MapLinks.coords("google.navigation:q=28.6139,77.209&mode=l"))

    @Test fun queryCoords() = assertEquals(-33.8688 to 151.2093, MapLinks.coords("https://maps.google.com/?q=-33.8688,151.2093"))

    @Test fun geoZeroFallsBackToQuery() {
        assertNull(MapLinks.coords("geo:0,0?q=MG+Road+Metro"))
        assertEquals("MG Road Metro", MapLinks.query("geo:0,0?q=MG+Road+Metro"))
    }

    @Test fun sharedTextQuery() = assertEquals("Cubbon Park", MapLinks.query("Cubbon Park\nhttps://maps.app.goo.gl/AbCdEf123"))

    @Test fun osmLinks() {
        assertEquals(12.97 to 77.59, MapLinks.coords("https://www.openstreetmap.org/#map=17/12.97/77.59"))
        assertEquals(12.97 to 77.59, MapLinks.coords("https://www.openstreetmap.org/?mlat=12.97&mlon=77.59#map=16/12.9/77.5"))
    }

    @Test fun bareCoordinates() {
        assertEquals(12.9716 to 77.5946, MapLinks.coords("12.9716, 77.5946"))
        assertEquals(12.9716 to 77.5946, MapLinks.coords("12.9716 77.5946"))
        assertNull(MapLinks.coords("7 11"))
    }

    @Test fun dms() {
        val (lat, lng) = MapLinks.coords("12°58'18\"N 77°35'41\"E")!!
        assertEquals(12.9717, lat, 0.001); assertEquals(77.5947, lng, 0.001)
    }

    @Test fun placeNameFromPath() = assertEquals("Cubbon Park", MapLinks.query("https://www.google.com/maps/place/Cubbon+Park/data=!4m2"))
}
