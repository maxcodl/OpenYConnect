package org.openyconnect.protocol

/**
 * Destinations handed to us by other apps: geo: URIs, google.navigation: intents and Google Maps share links
 * (after following maps.app.goo.gl redirects). Either coordinates or, failing that, text to geocode.
 */
object MapLinks {
    /** A destination. The extra fields come from Google Places search and are blank for links and geocoder results. */
    data class Place(
        val lat: Double, val lng: Double, val title: String,
        val address: String = "", val kind: String = "",
        val rating: Double = 0.0, val ratings: Int = 0, val openNow: Boolean? = null,
        val meters: Int = -1,   // from the rider when searched
    )

    private const val NUM = """(-?\d{1,3}(?:\.\d+)?)"""
    // Most exact first: !3d!4d is the place pin, q=/daddr= the requested point, @ and #map= only the map viewport centre.
    private val PATTERNS = listOf(
        Regex("""!3d$NUM!4d$NUM"""),
        Regex("""[?&](?:q|ll|daddr|destination|query|center|sll)=$NUM\s*(?:,|%2C)\s*$NUM""", RegexOption.IGNORE_CASE),
        Regex("""[?&]mlat=$NUM&(?:amp;)?mlon=$NUM"""),
        Regex("""[?&]lat=$NUM&(?:amp;)?lon=$NUM"""),
        Regex("""^(?:geo|google\.navigation):(?:q=)?$NUM\s*,\s*$NUM"""),
        Regex("""@$NUM,$NUM"""),
        Regex("""#map=\d+(?:\.\d+)?/$NUM/$NUM"""),
        Regex("""^\s*\(?$NUM\s*[,;]\s*$NUM\)?\s*$"""),
        Regex("""^\s*\(?(-?\d{1,3}\.\d+)\s+(-?\d{1,3}\.\d+)\)?\s*$"""), // "12.97 77.59": decimals both, so "7 11" stays a search
    )
    private val DMS = Regex("""(\d{1,3})\s*[°º]\s*(?:(\d{1,2})\s*['′]\s*)?(?:(\d{1,2}(?:\.\d+)?)\s*(?:"|″|'')\s*)?([NSEW])""", RegexOption.IGNORE_CASE)
    val URL = Regex("""https?://\S+""")

    private fun dms(s: String): Pair<Double, Double>? {
        val v = DMS.findAll(s).map { m ->
            val d = m.groupValues[1].toDouble() + (m.groupValues[2].toDoubleOrNull() ?: 0.0) / 60 + (m.groupValues[3].toDoubleOrNull() ?: 0.0) / 3600
            m.groupValues[4].uppercase() to if (m.groupValues[4].uppercase() in listOf("S", "W")) -d else d
        }.toList()
        val lat = v.firstOrNull { it.first == "N" || it.first == "S" } ?: return null
        val lng = v.firstOrNull { it.first == "E" || it.first == "W" } ?: return null
        return lat.second to lng.second
    }

    fun coords(s: String): Pair<Double, Double>? = (PATTERNS.firstNotNullOfOrNull { p ->
        p.find(s)?.let { m -> m.groupValues[1].toDouble() to m.groupValues[2].toDouble() }
    } ?: dms(s))?.takeIf { (lat, lng) -> lat in -90.0..90.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0) }

    /** Something a user can paste instead of a search: a URL or bare coordinates. */
    fun isLink(s: String) = URL.containsMatchIn(s) || coords(s) != null

    private fun dec(s: String) = runCatching { java.net.URLDecoder.decode(s, "UTF-8").trim() }.getOrDefault(s).ifEmpty { null }

    /** Text to geocode when a link has no coordinates: ?q=Some+Place, /maps/place/Some+Place/, or the shared text minus its URL. */
    fun query(s: String): String? {
        Regex("""[?&](?:q|query)=([^&]+)""").find(s)?.let { m -> dec(m.groupValues[1])?.let { return it } }
        Regex("""/maps/(?:place|search)/([^/@?]+)""").find(s)?.let { m -> dec(m.groupValues[1])?.let { return it } }
        return s.replace(URL, " ").lines().map { it.trim() }.firstOrNull { it.isNotEmpty() }
    }

    /**
     * Pasted or shared text → a place. Coordinates in the text win; short links are followed (≤5 redirects) and
     * checked at every hop; otherwise the name in the link or text goes to [search]. Blocking: call on IO.
     */
    fun resolve(raw: String, search: (String) -> Place?): Place? {
        var title = query(raw)
        coords(raw)?.let { return Place(it.first, it.second, title?.takeUnless { t -> URL.containsMatchIn(t) || coords(t) != null } ?: "Pinned point") }
        var url = URL.find(raw)?.value?.trimEnd(')', '.', ',')
        repeat(6) {
            val u = url ?: return@repeat
            coords(u)?.let { return Place(it.first, it.second, title ?: "Shared place") }
            url = runCatching {
                (java.net.URL(u).openConnection() as java.net.HttpURLConnection).run {
                    instanceFollowRedirects = false; connectTimeout = 8000; readTimeout = 8000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) OpenYConnect")
                    try { getHeaderField("Location")?.let { loc -> java.net.URL(java.net.URL(u), loc).toString() } } finally { disconnect() }
                }
            }.getOrNull()?.let { n -> // EU consent interstitial wraps the real link in ?continue=
                if ("consent." in n) Regex("""[?&]continue=([^&]+)""").find(n)?.let { m -> dec(m.groupValues[1]) } ?: n else n
            }
            url?.let { n -> Regex("""/maps/place/([^/@?]+)""").find(n)?.let { m -> dec(m.groupValues[1]) }?.let { t -> title = t } }
        }
        val name = title?.takeUnless { URL.containsMatchIn(it) } ?: return null
        return runCatching { search(name) }.getOrNull()
    }
}
