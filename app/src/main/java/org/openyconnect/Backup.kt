package org.openyconnect

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One JSON file. "full" = every preference (incl. pairing), ECU records, trips and the wallpaper;
 * "settings" = look, units and ride preferences only, without pairing secrets, merged on restore.
 */
object Backup {
    private const val APP = "OpenYConnect"
    private const val VERSION = 1
    /** Pairing secrets and per-device state: only in full backups. */
    /** Pairing secrets, the Google API key and personal data (parking spot): full backups only. */
    private fun isPairing(key: String) = key == "qr" || key == "phoneUuid" || key == "navKey" || key.startsWith("mac_") || key.startsWith("park")

    fun wallpaper(ctx: Context) = File(ctx.filesDir, "wallpaper.jpg")

    fun export(ctx: Context, full: Boolean): String {
        // An empty or partial history must not pass for a good backup.
        check(!full || !TripStore.loadFailed) { "Your rides couldn't be read" }
        val o = JSONObject().put("app", APP).put("version", VERSION).put("type", if (full) "full" else "settings")
            .put("created", System.currentTimeMillis())
        o.put("prefs", prefsToJson(ctx.getSharedPreferences("bike", Context.MODE_PRIVATE)) { full || !isPairing(it) })
        if (full) {
            o.put("ecu", prefsToJson(ctx.getSharedPreferences("ecu", Context.MODE_PRIVATE)) { true })
            o.put("trips", TripStore.toJson(Bike.trips))
            o.put("burned", JSONObject().apply { Bike.burned.forEach { (start, ml) -> put(start.toString(), ml) } })
            wallpaper(ctx).takeIf { it.exists() }?.let { o.put("wallpaper", Base64.encodeToString(it.readBytes(), Base64.NO_WRAP)) }
        }
        return o.toString()
    }

    /** Applies a backup and returns a one-line summary. Throws IllegalArgumentException if the file isn't ours. */
    fun import(ctx: Context, text: String): String {
        val o = runCatching { JSONObject(text) }.getOrNull()
        require(o != null && o.optString("app") == APP) { "Not an OpenYConnect backup" }
        require(o.optInt("version") <= VERSION) { "Backup is from a newer app version" }
        val full = o.optString("type") == "full"
        // Parse everything before writing anything: a damaged file must not leave a half-restored app
        // (bike prefs, pairing included, are cleared on a full restore).
        fun <T> parse(block: () -> T): T = try { block() } catch (e: Exception) { throw IllegalArgumentException("Backup file is damaged. Nothing was changed.", e) }
        val bike = parse { jsonToPrefs(o.getJSONObject("prefs"), ctx.getSharedPreferences("bike", Context.MODE_PRIVATE), clear = full) }
        if (!full) { bike.commit(); return "Settings restored" }
        val ecu = parse { o.optJSONObject("ecu")?.let { jsonToPrefs(it, ctx.getSharedPreferences("ecu", Context.MODE_PRIVATE), clear = true) } }
        val trips = parse { TripStore.fromJson(o.optJSONArray("trips") ?: JSONArray()) }
        val wpBytes = parse { o.optString("wallpaper").takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.NO_WRAP) } }
        val burned = parse { o.optJSONObject("burned")?.let { b -> b.keys().asSequence().associate { it.toLong() to b.getDouble(it) } }.orEmpty() }
        TripStore.replaceAll(ctx, trips, burned) // first: it can fail (disk full), and then nothing has changed
        bike.commit(); ecu?.commit()
        val wp = wallpaper(ctx)
        wpBytes?.let { wp.writeBytes(it) } ?: wp.delete()
        Bike.reload(ctx)
        return "Restored ${trips.size} rides and all settings"
    }

    // Typed so restore writes the same SharedPreferences types back.
    private fun prefsToJson(p: SharedPreferences, keep: (String) -> Boolean) = JSONObject().apply {
        for ((k, v) in p.all) if (keep(k)) put(k, when (v) {
            is Int -> JSONObject().put("i", v); is Long -> JSONObject().put("l", v); is Float -> JSONObject().put("f", v.toDouble())
            is Boolean -> JSONObject().put("b", v); is String -> JSONObject().put("s", v)
            is Set<*> -> JSONObject().put("set", JSONArray(v.toList()))
            else -> continue
        })
    }

    /** Uncommitted edit; the caller commits (synchronously: the activity recreates right after). */
    private fun jsonToPrefs(o: JSONObject, p: SharedPreferences, clear: Boolean): SharedPreferences.Editor {
        val e = p.edit()
        if (clear) e.clear()
        for (k in o.keys()) {
            val v = o.getJSONObject(k)
            when {
                v.has("i") -> e.putInt(k, v.getInt("i")); v.has("l") -> e.putLong(k, v.getLong("l"))
                v.has("f") -> e.putFloat(k, v.getDouble("f").toFloat()); v.has("b") -> e.putBoolean(k, v.getBoolean("b"))
                v.has("s") -> e.putString(k, v.getString("s"))
                v.has("set") -> e.putStringSet(k, v.getJSONArray("set").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
            }
        }
        return e
    }
}
