package org.openyconnect

import android.location.Location
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.json.JSONObject
import org.openyconnect.protocol.MapLinks
import org.openyconnect.protocol.Navi
import org.openyconnect.protocol.NaviState
import org.openyconnect.protocol.Notify
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.max

/**
 * Keyless fallback when no Google API key is set: Photon (search) and Valhalla (routing) on OpenStreetMap's public
 * servers, plus a small guidance loop that feeds the dash through [NaviState] exactly like [GNav] does.
 */
object OsmNav {
    private const val UA = "OpenYConnect/1.0 (Android; personal Y-Connect companion)"
    private const val VALHALLA = "https://valhalla1.openstreetmap.de/route"

    class Maneuver(val type: Int, val text: String, val beginIdx: Int, val seconds: Double, val exit: Int = 0)
    class Route(val pts: List<Pair<Double, Double>>, val cum: DoubleArray, val steps: List<Maneuver>, val seconds: Double)

    @Volatile var route: Route? = null; private set
    /** Bumps whenever the route changes, so the map redraws its line. */
    var version by androidx.compose.runtime.mutableIntStateOf(0); private set
    @Volatile private var rerouting = false
    private val requests = RouteRequests() // guarded by this
    private var dest: MapLinks.Place? = null
    private var lastIdx = 0
    private var offCount = 0
    private var lastFixAt = 0L

    private fun get(url: String, body: String? = null): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000; c.readTimeout = 15000; c.setRequestProperty("User-Agent", UA)
            if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    private fun photonLang() = java.util.Locale.getDefault().language.takeIf { it in setOf("en", "de", "fr", "it") } ?: "en"

    /** Nominatim: better at street addresses and house numbers than Photon. Max 1 request/s on the public server. */
    private fun nominatim(q: String, here: Location?): List<MapLinks.Place> {
        val view = here?.let { "&viewbox=${it.longitude - 2},${it.latitude + 2},${it.longitude + 2},${it.latitude - 2}" }.orEmpty()
        val a = org.json.JSONArray(get("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&addressdetails=0&q=${URLEncoder.encode(q, "UTF-8")}$view"))
        return (0 until a.length()).map { a.getJSONObject(it) }.mapNotNull { o ->
            val lat = o.optString("lat").toDoubleOrNull() ?: return@mapNotNull null
            val lng = o.optString("lon").toDoubleOrNull() ?: return@mapNotNull null
            val full = o.optString("display_name")
            val name = o.optString("name").ifEmpty { full.substringBefore(',') }
            val r = FloatArray(1)
            val m = here?.let { Location.distanceBetween(it.latitude, it.longitude, lat, lng, r); r[0].toInt() } ?: -1
            MapLinks.Place(lat, lng, name, full.substringAfter(", ", ""), kind = o.optString("type").replace('_', ' ').replaceFirstChar { c -> c.uppercase() }, meters = m)
        }
    }

    /** Photon text search biased to the rider (no hard box: far hits stay reachable), Nominatim when Photon finds little. */
    fun search(q: String, here: Location?): List<MapLinks.Place> {
        val bias = here?.let { "&lat=${it.latitude}&lon=${it.longitude}&location_bias_scale=0.6&zoom=12" }.orEmpty()
        val url = "https://photon.komoot.io/api/?q=${URLEncoder.encode(q, "UTF-8")}$bias&lang=${photonLang()}&limit=10"
        val f = runCatching { JSONObject(get(url)).optJSONArray("features")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty() }
        val photon = f.getOrDefault(emptyList()).let { list -> placesOf(list, here) }
        if (photon.size >= 3) return photon
        val nom = runCatching { nominatim(q, here) }
        if (photon.isEmpty() && f.isFailure && nom.isFailure) throw (f.exceptionOrNull() ?: nom.exceptionOrNull()!!)
        return (photon + nom.getOrDefault(emptyList())).distinctBy { "%.4f,%.4f".format(it.lat, it.lng) }.take(8)
    }

    private fun placesOf(f: List<JSONObject>, here: Location?): List<MapLinks.Place> {
        return f.take(8).mapNotNull { o ->
            val c = o.getJSONObject("geometry").getJSONArray("coordinates"); val p = o.getJSONObject("properties")
            val lat = c.getDouble(1); val lng = c.getDouble(0)
            val line = listOf(p.optString("street").let { s -> if (s.isNotEmpty()) s + p.optString("housenumber").let { n -> if (n.isEmpty()) "" else " $n" } else "" },
                p.optString("district"), p.optString("city"), p.optString("state"), p.optString("country")).filter { it.isNotEmpty() }.distinct()
            val name = p.optString("name").ifEmpty { line.firstOrNull() ?: return@mapNotNull null }
            val r = FloatArray(1)
            val m = here?.let { Location.distanceBetween(it.latitude, it.longitude, lat, lng, r); r[0].toInt() } ?: -1
            MapLinks.Place(lat, lng, name, line.filter { it != name }.joinToString(", "), kind = p.optString("osm_value").replace('_', ' ').replaceFirstChar { it.uppercase() }, meters = m)
        }
    }

    /** Valhalla route; motorcycle costing first, car if the server refuses it. */
    private fun fetch(from: Location, to: MapLinks.Place): Route {
        fun req(costing: String) = JSONObject(get(VALHALLA, JSONObject().put("costing", costing).put("units", "kilometers").put("locations",
            org.json.JSONArray().put(JSONObject().put("lat", from.latitude).put("lon", from.longitude))
                .put(JSONObject().put("lat", to.lat).put("lon", to.lng))).toString())).getJSONObject("trip")
        val trip = runCatching { req("motorcycle") }.getOrElse { req("auto") }
        val leg = trip.getJSONArray("legs").getJSONObject(0)
        val pts = decode(leg.getString("shape"))
        val cum = DoubleArray(pts.size); val r = FloatArray(1)
        for (i in 1 until pts.size) { Location.distanceBetween(pts[i - 1].first, pts[i - 1].second, pts[i].first, pts[i].second, r); cum[i] = cum[i - 1] + r[0] }
        val ms = leg.getJSONArray("maneuvers")
        val steps = (0 until ms.length()).map { ms.getJSONObject(it) }.map { m ->
            val street = m.optJSONArray("street_names")?.optString(0).orEmpty()
            Maneuver(m.getInt("type"), street.ifEmpty { m.optString("instruction") }, m.getInt("begin_shape_index"), m.optDouble("time"), m.optInt("roundabout_exit_count"))
        }
        return Route(pts, cum, steps, trip.getJSONObject("summary").getDouble("time"))
    }

    /** Valhalla polyline, 6 decimals. */
    private fun decode(s: String): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>(); var i = 0; var lat = 0; var lng = 0
        fun next(): Int { var r = 0; var sh = 0; var b: Int; do { b = s[i++].code - 63; r = r or ((b and 31) shl sh); sh += 5 } while (b >= 32); return if (r and 1 != 0) (r shr 1).inv() else r shr 1 }
        while (i < s.length) { lat += next(); lng += next(); out += lat / 1e6 to lng / 1e6 }
        return out
    }

    /** Valhalla maneuver type → Google Maneuver constant (the dash icon table is indexed by those). */
    private fun maneuver(t: Int) = when (t) {
        1, 2, 3, 7, 8, 17, 22, 27 -> Navi.STRAIGHT
        4, 5, 6 -> Navi.DESTINATION
        9 -> Navi.SLIGHT_RIGHT; 10 -> Navi.TURN_RIGHT; 11 -> Navi.SHARP_RIGHT
        12 -> Navi.U_TURN_CLOCKWISE; 13 -> Navi.U_TURN_COUNTERCLOCKWISE
        14 -> Navi.SHARP_LEFT; 15 -> Navi.TURN_LEFT; 16 -> Navi.SLIGHT_LEFT
        18, 20, 23 -> Navi.KEEP_RIGHT; 19, 21, 24 -> Navi.KEEP_LEFT
        25, 37, 38 -> Navi.MERGE
        26 -> Navi.ROUNDABOUT_CLOCKWISE // we ride on the left, so roundabouts run clockwise
        else -> Navi.UNKNOWN
    }

    /** Routes from the rider's position and starts guidance. Network work: call off the main thread. */
    fun go(from: Location, to: MapLinks.Place) = go(from, to, synchronized(this) { requests.begin() })

    /** [id] from [requests]: a result that arrives after a stop or a newer request is dropped. */
    private fun go(from: Location, to: MapLinks.Place, id: Int) {
        synchronized(this) { if (!requests.isCurrent(id)) return; GNav.status = "Finding a route" }
        val result = runCatching { fetch(from, to) }
        synchronized(this) {
            if (!requests.isCurrent(id)) return
            result.onSuccess {
                route = it; dest = to; lastIdx = 0; offCount = 0; lastFixAt = 0; version++
                GNav.setOsm(true, to.title); GNav.status = ""
                Notify.onEvent?.invoke("Navi: OSM route started")
                update(from)
            }.onFailure { GNav.status = if (it is java.io.IOException) "No internet" else "No route found" }
        }
    }

    @Synchronized fun stop() {
        requests.cancel()
        route = null; dest = null; version++; GNav.setOsm(false, null); GNav.status = ""; NaviState.step = null
    }

    /** Feeds one location: snaps to the route, publishes the next maneuver, reroutes when well off the line. */
    @Synchronized fun update(l: Location) {
        val r = route ?: return
        // The service and the map screen both feed fixes; ignore one that follows another within a second.
        if (kotlin.math.abs(l.time - lastFixAt) < 900) return
        lastFixAt = l.time
        var best = lastIdx; var bd = Double.MAX_VALUE; val t = FloatArray(1)
        for (i in lastIdx until minOf(r.pts.size, lastIdx + 300)) {
            Location.distanceBetween(l.latitude, l.longitude, r.pts[i].first, r.pts[i].second, t)
            if (t[0] < bd) { bd = t[0].toDouble(); best = i }
        }
        if (bd > 60) {
            if (++offCount >= 5 && !rerouting) {
                offCount = 0; val d = dest ?: return; rerouting = true; GNav.status = "Rerouting"
                val id = requests.begin() // taken here, so a stop before the thread runs still cancels it
                Thread { try { go(l, d, id) } finally { rerouting = false } }.start()
            }
            return
        }
        offCount = 0; lastIdx = best
        val progress = r.cum[best]; val total = r.cum.last()
        val left = (total - progress).toInt()
        if (left < 25) { stop(); return }
        val i = r.steps.indexOfFirst { it.beginIdx > best }.takeIf { it >= 0 } ?: return
        val s = r.steps[i]; val n = r.steps.getOrNull(i + 1)
        val prev = NaviState.step
        NaviState.step = Navi.Step(maneuver(s.type), (r.cum[s.beginIdx] - progress).toInt(), s.text, s.exit.coerceIn(0, 15), left,
            max(1.0, r.seconds * left / max(total, 1.0)).toInt(),
            n?.let { maneuver(it.type) to (r.cum[it.beginIdx] - r.cum[s.beginIdx]).toInt() })
        if (prev?.instruction != s.text || prev.maneuver != maneuver(s.type)) Notify.onEvent?.invoke("Navi ← OSM: ${NaviState.step?.brief}")
    }
}
