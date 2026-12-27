package org.openyconnect.protocol

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Turn-by-turn to the dash: message 0x60 group 5 (stock MessageId0x60_Groups0x05 + RealDataRepository),
 * sent every second while navigating.
 *   0592: [state<<4 | roundaboutExit, icon, dist(2), icon2, dist2(2), unit<<6 | unit2<<4]
 *   0593: [destMinutes(12 bit) | destUnit<<2, destDist(2), transit (same layout, unused)]
 *   0594: weather (see [Weather]);  0595: 0x00 + 15-char instruction UTF-16BE (60 bytes);  0598: 8 × 0x55.
 * Distances are ×10 in the given unit (0 m, 1 km, 2 ft, 3 mi). State 1 = navigating, 3 = stopped, 0 = idle.
 */
object Navi {
    const val MSG = 0x60
    const val INTERVAL_MS = 1000L

    /** Google Turn-by-Turn Maneuver constant (index) → dash icon (stock NaviUtil.MANEUVER). 40 = unknown. */
    val ICON = intArrayOf(255, 40, 36, 73, 74, 7, 4, 1, 42, 43, 3, 0, 5, 2, 41, 6, 46, 47, 48, 44, 45, 18, 22, 21, 20, 19,
        51, 52, 22, 21, 54, 53, 23, 27, 26, 25, 24, 55, 56, 27, 26, 58, 57, 62, 61, 71, 10, 65, 16, 66, 12, 67, 17, 69, 11,
        68, 15, 70, 13, 72, 14, 64, 63, 59, 60, 75)

    // Google Maneuver constants used by the notification parser.
    const val STRAIGHT = 5; const val TURN_LEFT = 6; const val TURN_RIGHT = 7; const val KEEP_LEFT = 8; const val KEEP_RIGHT = 9
    const val SLIGHT_LEFT = 10; const val SLIGHT_RIGHT = 11; const val SHARP_LEFT = 12; const val SHARP_RIGHT = 13
    const val U_TURN_CLOCKWISE = 14; const val U_TURN_COUNTERCLOCKWISE = 15; const val MERGE = 16; const val DESTINATION = 2
    const val ROUNDABOUT_CLOCKWISE = 43; const val ROUNDABOUT_COUNTERCLOCKWISE = 44
    const val UNKNOWN = 0

    data class Step(
        val maneuver: Int,          // Google Maneuver constant
        val meters: Int,            // to this maneuver
        val instruction: String = "",
        val roundaboutExit: Int = 0,
        val destMeters: Int = 0,
        val destSeconds: Int = 0,
        val next: Pair<Int, Int>? = null, // (maneuver, meters) of the one after
    ) {
        /** For the log: no road names. */
        val brief get() = "maneuver $maneuver in $meters m"
    }

    /** Stock NaviUtil rounding: <100 m in 10 m, <600 m in 50 m, <10 km in 0.1 km, then whole km. Returns (value×10, unit). */
    fun metric(m: Int): Pair<Int, Int> = when {
        m < 100 -> (m.coerceAtLeast(0) / 10 * 10) * 10 to 0
        m < 600 -> (m / 50 * 50) * 10 to 0
        m < 10_000 -> (m / 100) to 1          // tenths of a km, already ×10
        else -> (m / 1000) * 10 to 1
    }

    /** Idle (state 0), what the stock app sends when no route is active. */
    fun idle(counter: Int) = frame(null, counter, state = 0)

    fun frame(step: Step?, counter: Int, state: Int = if (step == null) 3 else 1): ByteArray {
        val icon = step?.let { ICON.getOrElse(it.maneuver) { 40 } } ?: 0
        val (d, u) = metric(step?.meters ?: 0)
        val (d2, u2) = step?.next?.let { metric(it.second) } ?: (0 to 0)
        val icon2 = step?.next?.let { ICON.getOrElse(it.first) { 40 } } ?: 0
        val l0592 = byteArrayOf(((state and 15) shl 4 or ((step?.roundaboutExit ?: 0).coerceIn(0, 15))).toByte(), icon.toByte(),
            (d shr 8).toByte(), d.toByte(), icon2.toByte(), (d2 shr 8).toByte(), d2.toByte(), ((u and 3) shl 6 or ((u2 and 3) shl 4)).toByte())
        val mins = ((step?.destSeconds ?: 0) + 59) / 60
        val (dd, du) = metric(step?.destMeters ?: 0)
        val l0593 = byteArrayOf((mins shr 4).toByte(), ((mins and 15) shl 4 or ((du and 3) shl 2)).toByte(), (dd shr 8).toByte(), dd.toByte(), 0, 0, 0, 0)
        val l0594 = Weather.bytes()
        val text = (step?.instruction ?: "").take(30).toByteArray(Charsets.UTF_16BE).copyInto(ByteArray(60))
        val l0598 = ByteArray(8) { 0x55 }
        return Codec.encode(MSG, counter, Local(0x0592, l0592), Local(0x0593, l0593), Local(0x0594, l0594),
            Local(0x0595, byteArrayOf(0) + text), Local(0x0598, l0598))
    }
}

/** Current guidance shared between the notification reader and the BLE link. */
object NaviState {
    /** Step being shown; null when not navigating. Snapshot state so the navigation screen and Ride widget follow it. */
    var step by mutableStateOf<Navi.Step?>(null)
    /** After guidance ends, send "stopped" a few times so the dash clears, then idle like the stock app. */
    @Volatile private var stopsLeft = 0
    private var wasActive = false

    @Synchronized fun frame(counter: Int): ByteArray {
        val s = step
        if (s != null) { wasActive = true; stopsLeft = 3 }
        else if (wasActive) { wasActive = false }
        val stateFrame = if (s == null && stopsLeft > 0) { stopsLeft--; Navi.frame(null, counter) } else null
        return stateFrame ?: if (s != null) Navi.frame(s, counter) else Navi.idle(counter)
    }
}

/**
 * Reads Google Maps' turn-by-turn notification ("250 m" / "Turn right onto MG Road" / "12 min · 4.2 km").
 * Field placement varies between Maps versions, so every text field is searched.
 */
object MapsParser {
    private val DIST = Regex("""(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft)\b""", RegexOption.IGNORE_CASE)
    private val MINS = Regex("""(?:(\d+)\s*h(?:r|our)?s?\s*)?(\d+)\s*min""", RegexOption.IGNORE_CASE)
    private val EXIT = Regex("""(\d+)(?:st|nd|rd|th)\s+exit""", RegexOption.IGNORE_CASE)

    fun meters(value: String, unit: String): Int {
        val v = value.replace(',', '.').toDouble()
        return when (unit.lowercase()) { "km" -> v * 1000; "mi" -> v * 1609.344; "ft" -> v * 0.3048; else -> v }.toInt()
    }

    /** India and other left-hand-traffic countries go round roundabouts and U-turns clockwise. */
    fun maneuver(text: String, leftHandTraffic: Boolean = true): Int {
        val t = text.lowercase()
        fun side(l: Int, r: Int) = if ("left" in t) l else r
        return when {
            "u-turn" in t || "u turn" in t || "make a u" in t -> if (leftHandTraffic) Navi.U_TURN_CLOCKWISE else Navi.U_TURN_COUNTERCLOCKWISE
            "roundabout" in t || "rotary" in t || "traffic circle" in t -> if (leftHandTraffic) Navi.ROUNDABOUT_CLOCKWISE else Navi.ROUNDABOUT_COUNTERCLOCKWISE
            "destination" in t || "arrive" in t || "your destination" in t -> Navi.DESTINATION
            "sharp" in t -> side(Navi.SHARP_LEFT, Navi.SHARP_RIGHT)
            "slight" in t || "bear" in t -> side(Navi.SLIGHT_LEFT, Navi.SLIGHT_RIGHT)
            "keep" in t || "fork" in t || "exit" in t -> side(Navi.KEEP_LEFT, Navi.KEEP_RIGHT)
            "merge" in t -> Navi.MERGE
            "turn left" in t || t.startsWith("left") -> Navi.TURN_LEFT
            "turn right" in t || t.startsWith("right") -> Navi.TURN_RIGHT
            "left" in t -> Navi.TURN_LEFT
            "right" in t -> Navi.TURN_RIGHT
            else -> Navi.STRAIGHT
        }
    }

    /** [fields] = title, text, subtext, big text… in any order. Null if nothing looks like guidance. */
    fun parse(fields: List<String>): Navi.Step? {
        val all = fields.filter { it.isNotBlank() }
        // Instruction = the field with words in it that isn't the ETA line.
        val eta = all.firstOrNull { MINS.containsMatchIn(it) && DIST.containsMatchIn(it) && it != all.firstOrNull() }
        val instr = all.filter { it != eta }.maxByOrNull { it.count(Char::isLetter) } ?: return null
        val distField = all.firstOrNull { it != eta && DIST.containsMatchIn(it) } ?: return null
        val d = DIST.find(distField)!!
        val etaDist = eta?.let { DIST.find(it) }
        val etaMin = eta?.let { MINS.find(it) }?.let { (it.groupValues[1].toIntOrNull() ?: 0) * 60 + it.groupValues[2].toInt() }
        val clean = instr.replace(DIST, "").replace(Regex("""^\s*[·•,-]+\s*|\s*[·•,-]+\s*$"""), "").trim()
        return Navi.Step(
            maneuver = maneuver(clean), meters = meters(d.groupValues[1], d.groupValues[2]), instruction = clean,
            roundaboutExit = EXIT.find(clean)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 15) ?: 0,
            destMeters = etaDist?.let { meters(it.groupValues[1], it.groupValues[2]) } ?: 0,
            destSeconds = (etaMin ?: 0) * 60,
        )
    }
}
