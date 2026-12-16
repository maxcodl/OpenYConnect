package org.openyconnect

import org.json.JSONObject
import java.net.URL

/** OpenFreeMap's Positron style (no key), recoloured layer by layer from the app theme's [MapPalette]. */
object OsmStyle {
    private const val STYLE_URL = "https://tiles.openfreemap.org/styles/positron"
    // Layers dropped in the pitch-black riding mode: only roads, their names and place names stay.
    private val STRIP = Regex("poi|building|park|landcover|landuse|aeroway|housenumber|wood|grass|ice|sand|pitch|cemetery|boundary|ferry|rail|transit|aerialway|mountain")
    private val ROAD = Regex("road|street|motorway|trunk|primary|secondary|tertiary|minor|service|path|track|bridge|tunnel|link|highway")

    /** Where the downloaded style is kept; set by the screen. */
    var dir: java.io.File? = null

    private fun download(): String {
        val c = java.net.URL(STYLE_URL).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000
        return try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    }

    /** The style is the same every time, so keep it: opening the map no longer waits for the network. Refreshed in the background after 3 days. */
    private fun raw(): String {
        val f = dir?.let { java.io.File(it, "positron.json") }
        if (f != null && f.exists()) {
            if (System.currentTimeMillis() - f.lastModified() > 3L * 24 * 3600 * 1000)
                Thread { runCatching { download().also { f.writeText(it) } } }.start()
            return f.readText()
        }
        return download().also { t -> runCatching { f?.writeText(t) } }
    }

    /** Style JSON for [p]. May hit the network the first time: run off the main thread. */
    fun json(p: MapPalette): String {
        val st = JSONObject(raw())
        val layers = st.getJSONArray("layers")
        for (i in 0 until layers.length()) {
            val l = layers.getJSONObject(i)
            val id = l.optString("id").lowercase(); val type = l.optString("type")
            if (p.black && STRIP.containsMatchIn(id)) {
                (l.optJSONObject("layout") ?: JSONObject().also { l.put("layout", it) }).put("visibility", "none"); continue
            }
            val paint = l.optJSONObject("paint") ?: JSONObject().also { l.put("paint", it) }
            when (type) {
                "background" -> paint.put("background-color", p.land.hex())
                "fill" -> paint.put("fill-color", when {
                    "water" in id -> p.water
                    "park" in id || "wood" in id || "grass" in id || "landcover" in id -> p.park
                    else -> p.building
                }.hex()).remove("fill-outline-color")
                "fill-extrusion" -> paint.put("fill-extrusion-color", p.building.hex())
                "line" -> paint.put("line-color", when {
                    "waterway" in id || "water" in id -> p.water
                    "casing" in id -> p.land
                    "motorway" in id || "trunk" in id || "primary" in id -> p.roadMajor
                    ROAD.containsMatchIn(id) -> p.road
                    else -> p.building
                }.hex())
                "symbol" -> { paint.put("text-color", p.label.hex()); paint.put("text-halo-color", p.halo.hex()) }
            }
        }
        return st.toString()
    }
}
