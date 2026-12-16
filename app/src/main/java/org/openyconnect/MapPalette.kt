package org.openyconnect

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb

/**
 * Map colours taken from the app theme, so both maps look like the rest of the app in light, dark and AMOLED.
 * [black] is the pitch-black riding mode: everything black except roads and a few labels.
 */
class MapPalette(val land: Color, val road: Color, val roadMajor: Color, val water: Color, val park: Color,
                 val building: Color, val label: Color, val halo: Color, val black: Boolean) {
    val light get() = land.luminance() > 0.5f

    companion object {
        /**
         * [driving] = Driving mode (manual toggle): everything pitch black except roads and names, to save battery.
         * Otherwise the map follows the theme, with enough contrast that buildings, water and parks show on AMOLED too.
         */
        fun of(cs: ColorScheme, driving: Boolean): MapPalette {
            if (driving) return MapPalette(Color.Black, lerp(Color.Black, cs.onSurface, 0.30f), lerp(Color.Black, cs.primary, 0.55f),
                Color.Black, Color.Black, Color.Black, lerp(Color.Black, cs.onSurface, 0.5f), Color.Black, true)
            val light = cs.background.luminance() > 0.5f
            // Pure black leaves no room to draw darker-than-land shapes, so lift the land a touch.
            // An AMOLED theme has a pure-black background: the map must not follow it (Driving mode is the black map),
            // or buildings, water and parks vanish. Start from a raised surface instead.
            val base = if (!light && cs.background.luminance() < 0.02f) cs.surfaceContainerHighest else cs.background
            val land = if (light) cs.background else lerp(base, cs.onSurface, 0.05f)
            return MapPalette(land,
                road = if (light) lerp(land, Color.White, 0.85f) else lerp(land, cs.onSurface, 0.30f),
                roadMajor = lerp(land, cs.primary, if (light) 0.45f else 0.55f),
                water = lerp(land, cs.secondary, if (light) 0.32f else 0.34f),
                park = lerp(land, cs.tertiary, if (light) 0.22f else 0.22f),
                building = lerp(land, cs.onSurface, if (light) 0.08f else 0.14f),
                label = cs.onSurfaceVariant, halo = land, black = false)
        }
    }
}

internal fun Color.hex() = "#%06X".format(toArgb() and 0xFFFFFF)

/** Google Maps style JSON for [p]. */
internal fun googleStyle(p: MapPalette): String {
    fun g(c: Color) = """[{"color":"${c.hex()}"}]"""
    val hide = """[{"visibility":"off"}]"""
    val rules = mutableListOf(
        """{"elementType":"geometry","stylers":${g(p.land)}}""",
        """{"elementType":"labels.text.fill","stylers":${g(p.label)}}""",
        """{"elementType":"labels.text.stroke","stylers":${g(p.halo)}}""",
        """{"featureType":"landscape.man_made","elementType":"geometry","stylers":${g(p.building)}}""",
        """{"featureType":"poi.park","elementType":"geometry","stylers":${g(p.park)}}""",
        """{"featureType":"road","elementType":"geometry","stylers":${g(p.road)}}""",
        """{"featureType":"road.arterial","elementType":"geometry","stylers":${g(p.road)}}""",
        """{"featureType":"road.highway","elementType":"geometry","stylers":${g(p.roadMajor)}}""",
        """{"featureType":"transit","elementType":"geometry","stylers":${g(p.building)}}""",
        """{"featureType":"water","elementType":"geometry","stylers":${g(p.water)}}""",
    )
    if (p.black) rules += listOf("landscape.man_made", "poi", "transit", "administrative.land_parcel", "administrative.neighborhood")
        .map { """{"featureType":"$it","stylers":$hide}""" } + """{"elementType":"labels.icon","stylers":$hide}"""
    return rules.joinToString(",", "[", "]")
}
