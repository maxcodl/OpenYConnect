package org.openyconnect.protocol

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Dash weather page, local 0594 in the 0x60 frame (stock LocalId0x0594 + RealDataRepository):
 *   byte0 = icon<<2 | music (1 playing, see [Music]), byte1 = rain%/10 <<4 | wind m/s, byte2 = point<<4 (0 = here), byte3 = (°C + 63)<<1, then 4 × 0x55.
 * No data = stock initialzeWeatherInformation (icon 63, rain 15, wind 15, temp 127), which the dash shows as blank.
 * Stock pulls OpenWeatherMap through Yamaha's servers; we use Open-Meteo (free, no key).
 */
object Weather {
    data class Now(val icon: Int, val rainPct: Int, val windMs: Int, val tempC: Int)

    @Volatile var now: Now? = null

    fun bytes(w: Now? = now, music: Int = if (Music.playing) 1 else 0): ByteArray {
        val icon = w?.icon ?: 63
        val rain = w?.let { (it.rainPct / 10).coerceIn(0, 10) } ?: 15
        val wind = w?.windMs?.coerceIn(0, 15) ?: 15
        val temp = w?.let { (it.tempC + 63).coerceIn(0, 127) } ?: 127
        return byteArrayOf((icon shl 2 or (music and 3)).toByte(), (rain shl 4 or wind).toByte(), 0, (temp shl 1).toByte(), 0x55, 0x55, 0x55, 0x55)
    }

    /** WMO weather code (Open-Meteo) → dash icon, via the stock OpenWeatherMap → icon table (getWeatherIconNo). */
    fun icon(wmo: Int, day: Boolean): Int = when (wmo) {
        0 -> if (day) 0 else 48
        1 -> if (day) 1 else 49
        2 -> if (day) 2 else 50
        3 -> 22
        45, 48 -> 8
        51, 53, 61 -> 16
        55, 63 -> 3
        65 -> 17
        56, 57, 66, 67 -> 7
        71, 77, 85 -> 18
        73 -> 4
        75, 86 -> 19
        80, 81, 82 -> 13
        95, 96, 99 -> 6
        else -> 63
    }

    fun parse(json: String): Now {
        val o = JSONObject(json)
        val c = o.getJSONObject("current")
        // Stock uses hourly[1].pop: chance of rain in the next hour.
        val pop = o.optJSONObject("hourly")?.optJSONArray("precipitation_probability")
        // Rain chance: the worse of this hour and the next, so a shower starting in minutes isn't missed.
        val rain = if (pop == null) 0 else (0 until minOf(pop.length(), 2)).maxOf { pop.optInt(it, 0) }
        return Now(icon(c.getInt("weather_code"), c.optInt("is_day", 1) == 1), rain,
            Math.round(c.getDouble("wind_speed_10m")).toInt(), Math.round(c.getDouble("temperature_2m")).toInt())
    }

    /** Locality for the weather label: the phone's Geocoder, else OpenStreetMap's Nominatim (position only, rounded to ~1 km). Blank if both fail. Blocking. */
    fun placeName(ctx: android.content.Context, lat: Double, lon: Double): String {
        runCatching {
            @Suppress("DEPRECATION")
            android.location.Geocoder(ctx, Locale.getDefault()).getFromLocation(lat, lon, 1)?.firstOrNull()
                ?.let { it.subLocality ?: it.locality ?: it.subAdminArea }
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        return runCatching {
            val url = URL(String.format(Locale.US, "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=14&lat=%.2f&lon=%.2f", lat, lon))
            val c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 8_000; c.readTimeout = 8_000
            c.setRequestProperty("User-Agent", "OpenYConnect-Android")
            try {
                val a = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONObject("address")
                listOf("suburb", "neighbourhood", "city_district", "village", "town", "city", "county").firstNotNullOfOrNull { a.optString(it).takeIf(String::isNotBlank) }
            } finally { c.disconnect() }
        }.getOrNull().orEmpty()
    }

    /** Blocking; call off the main thread. Position rounded to ~1 km. */
    fun fetch(lat: Double, lon: Double): Now {
        val url = URL(String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
            "&current=temperature_2m,weather_code,wind_speed_10m,is_day&hourly=precipitation_probability" +
            "&wind_speed_unit=ms&forecast_hours=2&timezone=auto", lat, lon))
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 10_000
        try { return parse(c.inputStream.bufferedReader().use { it.readText() }) } finally { c.disconnect() }
    }
}
