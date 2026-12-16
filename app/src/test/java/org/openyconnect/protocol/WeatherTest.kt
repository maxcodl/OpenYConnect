package org.openyconnect.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WeatherTest {
    @Test fun noDataIsStockUnknown() {
        // Stock initialzeWeatherInformation: icon 63, rain 150/10, wind 15, temp 64+63. Zeros showed a sun and -63 °C.
        assertArrayEquals(byteArrayOf((63 shl 2).toByte(), 0xFF.toByte(), 0, (127 shl 1).toByte(), 0x55, 0x55, 0x55, 0x55), Weather.bytes(null))
    }

    @Test fun encodesLikeStock() {
        val b = Weather.bytes(Weather.Now(icon = 16, rainPct = 47, windMs = 3, tempC = 29))
        assertEquals(16 shl 2, b[0].toInt() and 0xFF)
        assertEquals(4 shl 4 or 3, b[1].toInt() and 0xFF)
        assertEquals((29 + 63) shl 1, b[3].toInt() and 0xFF)
    }

    @Test fun parsesOpenMeteo() {
        val json = """{"current":{"temperature_2m":28.6,"weather_code":61,"wind_speed_10m":3.4,"is_day":1},
            "hourly":{"precipitation_probability":[20,55]}}"""
        assertEquals(Weather.Now(icon = 16, rainPct = 55, windMs = 3, tempC = 29), Weather.parse(json))
    }
}
