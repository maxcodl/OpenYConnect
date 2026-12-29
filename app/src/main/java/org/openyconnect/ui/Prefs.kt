package org.openyconnect.ui

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import org.openyconnect.protocol.Maintenance
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * User settings backed by SharedPreferences "bike", each one a Compose state so the UI reacts
 * immediately. The look is split into independent layers (colors, mode, background, panel
 * material, shape, layout, gauge, motion) so any combination works; presets just set them.
 */
class Settings(private val p: SharedPreferences) {
    private val registry = mutableListOf<Pref<*>>()

    /** Re-reads everything from disk: another activity's copy of Settings may have changed it. */
    fun reload() = registry.forEach { it.reload() }

    init {
        // Older versions wrote every look default to disk, which would pin the R15M's rpm scale on any vehicle.
        if (!p.contains("modelDefaults")) p.edit().apply { if (p.getInt("gaugeMax", 0) == 12000) remove("gaugeMax") }.putBoolean("modelDefaults", true).apply()
    }

    /** Defaults that depend on the paired vehicle, used until the rider sets a value. Call [reload] when the model changes. */
    private fun modelDefault(key: String): Any? = org.openyconnect.Bike.model.let { m ->
        when (key) { "tankL" -> m.tankL; "lowFuelL" -> m.lowFuelL; "shiftRpm" -> m.redRpm; "gaugeMax" -> m.maxRpm; else -> null }
    }

    private inner class Pref<T>(val key: String, val def: T, val look: Boolean) : ReadWriteProperty<Any?, T> {
        private val state = mutableStateOf(read())
        init { registry += this }
        @Suppress("UNCHECKED_CAST")
        fun read(): T = when (val def = modelDefault(key) ?: def) {
            is Int -> p.getInt(key, def); is Float -> p.getFloat(key, def); is Boolean -> p.getBoolean(key, def)
            is String -> p.getString(key, def); else -> error("type")
        } as T
        fun reload() { state.value = read() }
        fun json(): Any = state.value as Any
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state.value = value
            p.edit().also { put(it, value) }.apply()
            // Any manual look tweak means the saved look no longer matches.
            if (look && key != "preset") registry.first { it.key == "preset" }.let { r -> if (r.json() != "") { p.edit().putString("preset", "").apply(); r.reload() } }
        }
        fun put(e: SharedPreferences.Editor, v: Any?) {
            when (v) { is Int -> e.putInt(key, v); is Float -> e.putFloat(key, v); is Boolean -> e.putBoolean(key, v); is String -> e.putString(key, v) }
        }
    }
    private fun <T> look(key: String, def: T) = Pref(key, def, true)
    private fun <T> pref(key: String, def: T) = Pref(key, def, false)

    // Colors
    var palette by look("palette", "racing")       // racing | neutral | mono | monet | seed
    var seed by look("seed", 0xFF1F5BFF.toInt())   // custom palette source color
    var mode by look("mode", "dark")               // system | light | dark | amoled
    var accent by look("accent", 0)                // 0 = palette accent
    var warnColor by look("warnColor", 0)
    var dangerColor by look("dangerColor", 0)
    var goodColor by look("goodColor", 0)

    // Background
    var bg by look("bg", "solid")                  // solid | glow | gradient | image
    var glowA by look("glowA", 0)                  // 0 = from palette
    var glowB by look("glowB", 0)
    var glowC by look("glowC", 0)
    var gradA by look("gradA", 0xFF0A2A8C.toInt())
    var gradB by look("gradB", 0xFF050B1E.toInt())
    var gradC by look("gradC", 0xFF00B8D9.toInt())
    var gradAngle by look("gradAngle", 135f)
    var bgBlur by look("bgBlur", 0f)
    var bgDim by look("bgDim", 0.35f)
    var wallVer by pref("wallVer", 0)              // bumps when the wallpaper file changes

    // Panels
    var material by look("material", "solid")      // solid | frosted | liquid
    var panelTint by look("panelTint", "surface")  // surface | frost | smoke | accent | custom
    var tintColor by look("tintColor", 0xFF1F5BFF.toInt())
    var panelOpacity by look("panelOpacity", 1f)
    var panelBlur by look("panelBlur", 24f)        // dp
    var radius by look("radius", 24f)              // dp
    var border by look("border", "none")           // none | line | glass
    var shadow by look("shadow", 0f)               // 0..1
    var refraction by look("refraction", 16f)      // dp, how far in from the edge the glass bends
    var refractAmount by look("refractAmount", 32f) // dp, how strongly it bends
    var depth by look("depth", true)
    var dispersion by look("dispersion", false)    // chromatic aberration at the edges
    var highlight by look("highlight", 0.6f)       // specular edge light 0..1
    var vibrancy by look("vibrancy", 1.4f)         // saturation of what's behind the glass

    // Layout and type
    var gap by look("gap", 12f)
    var textScale by look("textScale", 1f)
    var numFont by look("numFont", "condensed")    // condensed | regular | mono
    var nav by look("nav", "docked")               // docked | floating
    var navLabels by look("navLabels", "all")      // all | selected | none
    var navMaterial by look("navMaterial", "panels") // panels (same as panels) | solid | frosted | liquid
    var navTint by look("navTint", "panels")       // panels | surface | frost | smoke | accent
    var navOpacity by look("navOpacity", 0.16f)    // used when navTint isn't "panels"
    // Nav bar glass/shape overrides; -1 = same as the panels.
    var navBlur by look("navBlur", -1f)
    var navVibrancy by look("navVibrancy", -1f)
    var navHighlight by look("navHighlight", -1f)
    var navShadow by look("navShadow", -1f)
    var navRefraction by look("navRefraction", -1f)
    var navRefractAmount by look("navRefractAmount", -1f)
    var navRadius by look("navRadius", -1f)
    var navDepth by look("navDepth", -1)           // -1 like panels, 0 off, 1 on
    var navDispersion by look("navDispersion", -1)

    // Gauge and motion
    var tileDials by look("tileDials", true)         // small dial on the value tiles
    var gaugeStyle by look("gaugeStyle", "arc")       // arc (compact) | large | bar | digital
    var gaugeThickness by look("gaugeThickness", 0.065f)
    var gaugeSweep by look("gaugeSweep", 240f)
    var gaugeMax by look("gaugeMax", 12000)
    var gaugeTicks by look("gaugeTicks", true)
    var gaugeNumbers by look("gaugeNumbers", true)
    var animations by look("animations", true)

    var preset by look("preset", "")              // name of the saved look in use, "" after any manual change
    var userPresets by pref("userPresets", "{}")   // name → look snapshot JSON

    // Ride
    var shiftRpm by pref("shiftRpm", 9500)
    var findBumps by pref("findBumps", true)
    var shiftBuzz by pref("shiftBuzz", false)
    var keepOn by pref("keepOn", true)
    var widgets by pref("widgets", "")
    var linkAdded by pref("linkAdded", false) // the Connect/Stop widget was added to the saved layout once
    var startTab by pref("startTab", "RIDE")

    // Units
    var speedUnit by pref("speedUnit", "kmh")      // kmh | mph
    var tempUnit by pref("tempUnit", "c")          // c | f
    var econUnit by pref("econUnit", "kml")        // kml | l100 | mpg

    // Fuel
    var currency by pref("currency", "")          // ISO code; "" = from SIM country
    var fuelPrice by pref("fuelPrice", 0f)
    var naviMaps by pref("naviMaps", true)       // forward Google Maps turn-by-turn to the dash
    var mapEngine by pref("mapEngine", "auto")    // auto (Google when a key is set) | google | osm
    var navKey by pref("navKey", "")            // user's own Google Navigation SDK key (full backups only)
    var navView by pref("navView", 0)             // GoogleMap.CameraPerspective: 0 3D, 2 heading-up, 1 north-up
    var navTraffic by pref("navTraffic", true)
    var navSatellite by pref("navSatellite", false)
    var navAmoled by pref("navAmoled", false)     // map screen only: pitch-black map to save battery
    var navVoice by pref("navVoice", true)        // spoken guidance (to the Bluetooth headset when connected)
    var weather by pref("weather", true)         // dash weather page from Open-Meteo
    var autoReply by pref("autoReply", false)    // text a saved contact back when you cut their call with the bike's button
    var tankL by pref("tankL", 11f)
    var fills by pref("fills", "[]")               // FuelLog fill-ups (JSON)
    var lowFuelL by pref("lowFuelL", 1.5f)         // warn below this many litres left; 0 = off

    // Pairing / notifications (kept here so the UI can observe them)
    var bikeName by pref("bikeName", "")
    // Old single oil reminder: only read once, to seed the engine-oil and filter items of [service].
    var oilOdo by pref("oilOdo", -1f)
    var oilDay by pref("oilDay", 0)
    var oilEveryKm by pref("oilEveryKm", 3000)
    var oilEveryMonths by pref("oilEveryMonths", 6)
    var service by pref("service", "")             // Maintenance items (JSON), "" = never saved
    var serviceSeen by pref("serviceSeen", "{}")   // level per item the full-screen warning was dismissed at (JSON)
    var serviceItems: List<Maintenance.Item>
        get() = Maintenance.load(service, oilOdo.toDouble(), oilDay, oilEveryKm, oilEveryMonths, org.openyconnect.Bike.model.service)
        set(v) { service = Maintenance.encode(v) }
    var odoCal by pref("odoCal", "")             // "ecuKm:dashKm;…" rider-entered dash readings (OdoCal)
    var qr by pref("qr", "")
    var appCount by pref("appCount", p.getStringSet("apps", emptySet())!!.size)

    val units get() = Units(speedUnit == "mph", tempUnit == "f", econUnit)

    /** Current look as JSON (for saved looks). */
    fun snapshot() = JSONObject().apply { registry.filter { it.look && it.key != "preset" }.forEach { put(it.key, it.json()) } }

    /** Writes only the given look settings (one mix-and-match axis); everything else stays. */
    fun merge(values: Map<String, Any>) {
        val e = p.edit()
        for (r in registry.filter { it.look && it.key in values }) r.put(e, coerce(values.getValue(r.key), r.def))
        e.putString("preset", "")
        e.apply()
        registry.forEach { it.reload() }
    }

    /** True when every key of [values] matches the current setting (highlights the active chip). */
    fun matches(values: Map<String, Any>) = values.all { (k, v) ->
        registry.firstOrNull { it.key == k }?.let { r -> r.json() == coerce(v, r.def) } ?: false
    }

    /** Restores a saved look in full: unlisted settings go back to defaults. */
    fun applySaved(name: String, json: JSONObject) {
        val values = json.keys().asSequence().associateWith { json.get(it) }
        val e = p.edit()
        for (r in registry.filter { it.look }) values[r.key]?.let { r.put(e, coerce(it, r.def)) } ?: e.remove(r.key)
        e.putString("preset", name)
        e.apply()
        registry.forEach { it.reload() }
    }

    fun resetLook() = applySaved("", JSONObject())

    /** Navbar glass/shape follow the panels again. */
    fun navLikePanels() {
        navMaterial = "panels"; navTint = "panels"
        navBlur = -1f; navVibrancy = -1f; navHighlight = -1f; navShadow = -1f
        navRefraction = -1f; navRefractAmount = -1f; navRadius = -1f; navDepth = -1; navDispersion = -1
    }

    // JSON numbers come back as Int/Double; match the pref's stored type.
    private fun coerce(v: Any, def: Any?): Any = when (def) {
        is Float -> (v as Number).toFloat(); is Int -> (v as Number).toInt(); else -> v
    }

    fun savedLooks(): Map<String, JSONObject> = runCatching {
        val o = JSONObject(userPresets); o.keys().asSequence().associateWith { o.getJSONObject(it) }
    }.getOrDefault(emptyMap())

    fun saveLook(name: String) { userPresets = JSONObject(userPresets).put(name, snapshot()).toString(); preset = name }
    fun deleteLook(name: String) { userPresets = JSONObject(userPresets).apply { remove(name) }.toString(); preset = "" }
}

/** One choice on a mix-and-match axis: a name, a swatch for the chip, and the settings it writes. */
data class LookOption(val name: String, val values: Map<String, Any>)

/** Panel styles: one tap sets material, tint, edge and glass defaults together. */
object Looks {
    val colors = listOf(
        LookOption("Racing", mapOf("palette" to "racing", "mode" to "dark")),
        LookOption("Racing light", mapOf("palette" to "racing", "mode" to "light")),
        LookOption("Neutral", mapOf("palette" to "neutral", "mode" to "dark")),
        LookOption("AMOLED", mapOf("palette" to "racing", "mode" to "amoled")),
        LookOption("Mono", mapOf("palette" to "mono", "mode" to "amoled")),
        LookOption("Monet", mapOf("palette" to "monet", "mode" to "system")),
        LookOption("Monet AMOLED", mapOf("palette" to "monet", "mode" to "amoled")),
    )
    val styles = listOf(
        LookOption("Solid", mapOf("material" to "solid", "panelTint" to "surface", "panelOpacity" to 1f, "border" to "none", "shadow" to 0f)),
        LookOption("Outlined", mapOf("material" to "solid", "panelTint" to "surface", "panelOpacity" to 1f, "border" to "line", "shadow" to 0f)),
        // Dark tint keeps white text readable over any backdrop.
        LookOption("Frosted", mapOf("material" to "frosted", "panelTint" to "smoke", "panelOpacity" to 0.24f, "panelBlur" to 28f,
            "vibrancy" to 1.3f, "highlight" to 0.5f, "border" to "glass", "shadow" to 0f)),
        LookOption("Liquid glass", mapOf("material" to "liquid", "panelTint" to "smoke", "panelOpacity" to 0.16f, "panelBlur" to 8f,
            "vibrancy" to 1.4f, "highlight" to 0.8f, "refraction" to 18f, "refractAmount" to 36f, "dispersion" to true,
            "depth" to true, "border" to "none", "shadow" to 0.4f)),
        // For light themes: white frost with dark text.
        LookOption("Light frost", mapOf("material" to "frosted", "panelTint" to "frost", "panelOpacity" to 0.55f, "panelBlur" to 28f,
            "vibrancy" to 1.2f, "highlight" to 0.6f, "border" to "line", "shadow" to 0f)),
    )
}

/** Display conversions. Data is stored metric; only formatting changes. */
class Units(private val mph: Boolean, private val fahrenheit: Boolean, private val econ: String) {
    fun speed(kmh: Double) = if (mph) kmh / 1.609344 else kmh
    val speedLabel get() = if (mph) "mph" else "km/h"
    fun dist(km: Double) = if (mph) km / 1.609344 else km
    val distLabel get() = if (mph) "mi" else "km"
    fun temp(c: Int) = if (fahrenheit) (c * 9 / 5.0 + 32).toInt() else c
    val tempLabel get() = if (fahrenheit) "°F" else "°C"
    /** Converts km/L; null stays null. */
    fun econ(kmPerL: Double?) = kmPerL?.let { when (econ) { "l100" -> if (it > 0) 100 / it else 0.0; "mpg" -> it * 2.35215; else -> it } }
    val econLabel get() = when (econ) { "l100" -> "L/100km"; "mpg" -> "mpg"; else -> "km/L" }
}

/** One dashboard widget: id, full width or half, optional accent (0 = theme). */
data class WidgetCfg(val id: String, val wide: Boolean, val color: Int = 0)

object Widgets {
    /** Dashboard rows: wide widgets take one, half-width ones pair up in order. */
    fun rows(l: List<WidgetCfg>): List<List<WidgetCfg>> {
        val out = ArrayList<List<WidgetCfg>>()
        for (w in l) {
            val last = out.lastOrNull()
            if (!w.wide && last?.size == 1 && !last[0].wide) out[out.lastIndex] = last + w else out += listOf(w)
        }
        return out
    }

    /** id → (title, can be half width). */
    val catalog = linkedMapOf(
        "gauge" to ("Tachometer + speed" to false),
        "coolant" to ("Coolant" to true), "intake" to ("Intake temp" to true),
        "battery" to ("Battery" to true), "throttle" to ("Throttle" to true),
        "fuel" to ("Fuel flow" to true), "economy" to ("Economy now" to true),
        "load" to ("Engine load" to true), "ignition" to ("Ignition timing" to true),
        "map" to ("Intake pressure" to true), "clock" to ("Clock" to true),
        "trip" to ("This ride" to false), "odometer" to ("Odometer" to true),
        "lastride" to ("Last ride" to false), "parking" to ("Parking spot" to false), "oil" to ("Maintenance" to false),
        "weather" to ("Weather" to true),
        "navi" to ("Navigation" to true),
        "fuelleft" to ("Fuel left" to true),
        "phone" to ("Phone status" to false),
        "link" to ("Connect / Stop" to true),
    )
    val default = listOf(
        WidgetCfg("gauge", true), WidgetCfg("link", true), WidgetCfg("coolant", false), WidgetCfg("intake", false),
        WidgetCfg("battery", false), WidgetCfg("throttle", false), WidgetCfg("load", false), WidgetCfg("fuel", false),
        WidgetCfg("economy", false), WidgetCfg("odometer", false), WidgetCfg("trip", true),
        WidgetCfg("oil", true), WidgetCfg("parking", true), WidgetCfg("phone", true),
    )

    fun decode(s: String): List<WidgetCfg> = runCatching {
        val a = JSONArray(s.replace("\"perms\"", "\"phone\"")) // the short-lived "perms" widget became "phone"
        (0 until a.length()).map { a.getJSONObject(it) }.filter { it.getString("id") in catalog }
            .map { WidgetCfg(it.getString("id"), it.getBoolean("wide") || catalog[it.getString("id")]!!.second.not(), it.optInt("color")) }
    }.getOrNull() ?: default

    fun encode(l: List<WidgetCfg>) = JSONArray().apply { l.forEach { put(JSONObject().put("id", it.id).put("wide", it.wide).put("color", it.color)) } }.toString()
}
