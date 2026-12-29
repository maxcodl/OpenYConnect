package org.openyconnect.ui

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.openyconnect.Bike
import org.openyconnect.NotifListener
import org.openyconnect.protocol.OdoCal
import org.openyconnect.protocol.Maintenance
import org.openyconnect.protocol.parseNumber
import org.openyconnect.protocol.Trip
import org.osmdroid.config.Configuration
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------- Map

/**
 * A route drawn straight on a Compose Canvas: no map view, no tiles, no network. Cards in lists use this
 * (a live MapView per card cost ~20 ms of frame time while the tab moved); the tap opens the real map.
 */
@Composable
fun RouteSketch(routes: List<Leg>, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val pal = org.openyconnect.MapPalette.of(MaterialTheme.colorScheme, false)
    val line = MaterialTheme.colorScheme.primary
    val dim = pal.label.copy(alpha = 0.10f)
    val path = remember(routes) {
        // Equirectangular: longitude shrinks with cos(latitude), so the shape isn't stretched.
        val pts = routes.flatMap { it.points }
        if (pts.size < 2) return@remember null
        val lat0 = pts.sumOf { it.latitude } / pts.size
        val kx = kotlin.math.cos(Math.toRadians(lat0))
        routes.flatMap { leg ->
            val step = leg.points.size / 400 + 1
            leg.runs.map { (band, range) -> band to range.filter { (it - range.first) % step == 0 || it == range.last }
                .map { leg.points[it].let { p -> (p.longitude * kx).toFloat() to (-p.latitude).toFloat() } } }
        }
    }
    val marks = remember(routes) {
        val pts = routes.flatMap { it.points }
        val kx = if (pts.isEmpty()) 1.0 else kotlin.math.cos(Math.toRadians(pts.sumOf { it.latitude } / pts.size))
        routes.flatMap { it.marks }.map { (p, kind) -> ((p.longitude * kx).toFloat() to (-p.latitude).toFloat()) to kind }
    }
    Canvas(modifier.clip(tileShape).background(pal.land)
        // Offscreen = rasterised once into a texture and re-used while the card moves (strokes were re-tessellated every frame).
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.let { if (onClick != null) it.clickable(onClick = onClick) else it }) {
        val rs = path ?: return@Canvas
        // Faint grid so the card reads as a map, not an empty box.
        val g = 28.dp.toPx()
        var x = g; while (x < size.width) { drawLine(dim, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 1f); x += g }
        var y = g; while (y < size.height) { drawLine(dim, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f); y += g }
        val all = rs.flatMap { it.second }
        val minX = all.minOf { it.first }; val maxX = all.maxOf { it.first }
        val minY = all.minOf { it.second }; val maxY = all.maxOf { it.second }
        val pad = 24.dp.toPx()
        val w = (maxX - minX).coerceAtLeast(1e-6f); val h = (maxY - minY).coerceAtLeast(1e-6f)
        val sc = minOf((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val ox = (size.width - w * sc) / 2; val oy = (size.height - h * sc) / 2
        fun pt(p: Pair<Float, Float>) = androidx.compose.ui.geometry.Offset(ox + (p.first - minX) * sc, oy + (p.second - minY) * sc)
        val casing = androidx.compose.ui.graphics.drawscope.Stroke(8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val top = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val paths = rs.map { (band, r) -> (band?.let(SPEED_COLORS::get) ?: line) to androidx.compose.ui.graphics.Path().apply { r.forEachIndexed { i, p -> val o = pt(p); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } } }
        paths.forEach { (_, it) -> drawPath(it, pal.land.copy(alpha = 0.9f), style = casing) }
        paths.forEach { (color, it) -> drawPath(it, color, style = top) }
        marks.forEach { (p, kind) -> EVENT_MARKS[kind]?.let { (color, _) ->
            drawCircle(androidx.compose.ui.graphics.Color.White, 5.dp.toPx(), pt(p)); drawCircle(color, 4.dp.toPx(), pt(p)) } }
        // Start and end of the (single) ride.
        if (routes.size == 1) {
            val first = all.first(); val last = all.last()
            drawCircle(androidx.compose.ui.graphics.Color.White, 6.dp.toPx(), pt(first)); drawCircle(line, 4.dp.toPx(), pt(first))
            drawCircle(androidx.compose.ui.graphics.Color.White, 6.dp.toPx(), pt(last)); drawCircle(pal.label, 4.dp.toPx(), pt(last))
        }
    }
}

/**
 * OpenStreetMap preview: a track line, or a pin when [pin] (parking). Static: it never takes touches,
 * so the screen around it still scrolls; [onClick] opens something bigger instead.
 */
@Composable
/** [routes]: several rides drawn together (a day's trips); [points] is the pin's position. */
fun OsmMap(points: List<GeoPoint>, modifier: Modifier = Modifier, pin: Boolean = false, onClick: (() -> Unit)? = null,
           routes: List<Leg> = emptyList(), interactive: Boolean = false) {
    val dark = !LocalStyle.current.light
    val line = MaterialTheme.colorScheme.primary.toArgb()
    val pal = org.openyconnect.MapPalette.of(MaterialTheme.colorScheme, false) // follows the theme: Monet, AMOLED, racing...
    val density = LocalContext.current.resources.displayMetrics.density
    Box(modifier.clip(tileShape)) {
        AndroidView(factory = { c ->
            Configuration.getInstance().apply {
                userAgentValue = c.packageName // OSM tile policy: identify the app
                osmdroidBasePath = File(c.cacheDir, "osm"); osmdroidTileCache = File(c.cacheDir, "osm/tiles")
                // Faster first paint: more parallel downloads, a deeper in-memory cache, and no revalidation for a week.
                tileDownloadThreads = 8; tileFileSystemThreads = 8; tileDownloadMaxQueueSize = 80
                cacheMapTileCount = 48; expirationOverrideDuration = 7L * 24 * 3600 * 1000
            }
            MapView(c).apply {
                setTileSource(org.osmdroid.tileprovider.tilesource.TileSourceFactory.MAPNIK)
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                isTilesScaledToDpi = true
                setMultiTouchControls(interactive) // pinch + drag in the full-screen map only
            }
        }, Modifier.matchParentSize(), onRelease = { it.onDetach() }, update = { m ->
            // OSM tiles restyled on the GPU: a plain invert gave purple parks, neon rivers and glowing labels,
            // so drop the colour first, then invert and dim to a neutral dark grey (light theme: just muted).
            // (CARTO's dark style now needs an API key for apps.)
            // Recomposition alone (scrolling, polling) must not rebuild overlays and re-fit the camera.
            val key = listOf(routes, points, pin, dark, line, pal.land, pal.label)
            if (m.tag == key) return@AndroidView
            m.tag = key
            m.overlayManager.tilesOverlay.apply {
                setColorFilter(tileFilter(pal.land, pal.label))
                // Not the stock grey "loading" grid: empty tiles already look like the map's land.
                loadingBackgroundColor = pal.land.toArgb(); loadingLineColor = pal.land.toArgb()
            }
            m.setBackgroundColor(pal.land.toArgb())
            m.overlays.clear()
            fun route(pts: List<GeoPoint>, color: Int, width: Float) = Polyline(m).apply {
                setPoints(pts); outlinePaint.color = color; outlinePaint.strokeWidth = width * density
                outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND; outlinePaint.strokeJoin = android.graphics.Paint.Join.ROUND
            }
            routes.forEach { leg -> leg.runs.forEach { (band, r) ->
                m.overlays += route(leg.points.subList(r.first, r.last + 1), band?.let { SPEED_COLORS[it].toArgb() } ?: line, 3.5f)
            } }
            fun dot(at: GeoPoint, color: Int, dp: Int, ring: Int) = Marker(m).apply {
                position = at; setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); setInfoWindow(null)
                icon = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(color)
                    setStroke((ring * density).toInt(), android.graphics.Color.WHITE); setSize((dp * density).toInt(), (dp * density).toInt())
                }
            }
            routes.flatMap { it.marks }.forEach { (p, kind) -> EVENT_MARKS[kind]?.let { m.overlays += dot(p, it.first.toArgb(), 14, 2) } }
            if (pin && points.isNotEmpty()) m.overlays += dot(points.first(), line, 20, 3)
            // Not zoomToBoundingBox: with a tiny/zero-size view or a degenerate box it hands osmdroid's
            // Projection.getCloserPixel a bad zoom, which loops forever on the main thread (0.10 ANRs).
            val all = routes.flatMap { it.points }.ifEmpty { points }
            fun fit() {
                val points = all
                if (points.isEmpty()) return
                val pad = (32 * density).toInt()
                val bb = BoundingBox.fromGeoPoints(points)
                val w = m.width - 2 * pad; val h = m.height - 2 * pad
                val z = if (points.size < 2 || w <= 0 || h <= 0) 17.0 else MapView.getTileSystem().getBoundingBoxZoom(bb, w, h)
                // Whole zoom levels only: in between, tiles are stretched and labels go soft and oversized.
                m.controller.setZoom(if (z.isFinite()) kotlin.math.floor(z.coerceIn(3.0, 17.0)) else 17.0)
                m.controller.setCenter(if (points.size < 2) points[0] else bb.centerWithDateLine)
            }
            if (m.isLayoutOccurred) fit() else m.addOnFirstLayoutListener { _, _, _, _, _ -> fit() }
            m.invalidate()
        })
        // Swallows touches before the map sees them (without consuming, so parent scroll still works).
        if (!interactive) Box(Modifier.matchParentSize().let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } })
        // OSM's licence needs visible credit on the map; kept as small and quiet as that allows.
        Text("© OSM", Modifier.align(Alignment.BottomEnd).padding(horizontal = 6.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f))
    }
}

/** Greyscale OSM tiles remapped onto the theme: text (luma 0) → label colour, land (luma ~0.94) → land colour. */
private fun tileFilter(land: androidx.compose.ui.graphics.Color, label: androidx.compose.ui.graphics.Color): android.graphics.ColorMatrixColorFilter {
    fun a(l: Float, t: Float) = (l - t) / 0.94f
    val m = android.graphics.ColorMatrix().apply { setSaturation(0f) }
    m.postConcat(android.graphics.ColorMatrix(floatArrayOf(
        a(land.red, label.red), 0f, 0f, 0f, label.red * 255f,
        0f, a(land.green, label.green), 0f, 0f, label.green * 255f,
        0f, 0f, a(land.blue, label.blue), 0f, label.blue * 255f,
        0f, 0f, 0f, 1f, 0f)))
    return android.graphics.ColorMatrixColorFilter(m)
}

/** Full-screen, zoomable map of one or more routes. */
@Composable
fun MapDialog(routes: List<Leg>, title: String, units: Units, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onClose, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            OsmMap(emptyList(), Modifier.fillMaxSize(), routes = routes, interactive = true)
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClose) { Icon(Icons.Rounded.Close, "Close") }
                Spacer(Modifier.width(10.dp))
                Text(title, Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)).padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleSmall)
            }
            // What the colours mean, up to the fastest one on this map.
            routes.flatMap { it.runs }.mapNotNull { it.first }.maxOrNull()?.let { fastest ->
                val kinds = routes.flatMap { it.marks }.map { it.second }
                Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (kinds.isNotEmpty()) EventLegend(kinds, Modifier.padding(bottom = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                    org.openyconnect.protocol.Usage.speedLabels(units::speed).take(fastest + 1).forEachIndexed { i, label ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            Spacer(Modifier.height(4.dp))
                            Box(Modifier.size(38.dp, 5.dp).clip(androidx.compose.foundation.shape.CircleShape).background(SPEED_COLORS[i]))
                        }
                    }
                    Text(units.speedLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Slow to fast, one per speed band ([org.openyconnect.protocol.Usage.band]); the speed chart uses the same. */
val SPEED_COLORS = listOf(0xFF4C8DFF, 0xFF2EC4D6, 0xFF4CC66B, 0xFFF2C744, 0xFFFF7A3D, 0xFFF0453A).map { androidx.compose.ui.graphics.Color(it) }

/** Not in a ride's own events: places from [org.openyconnect.protocol.Patterns.spots]. */
const val REPEAT_BUMP = 100

/** Strong braking and acceleration ([org.openyconnect.protocol.JoltWatch]) and bumps ([org.openyconnect.protocol.BumpWatch]) on the map: kind to colour and name. */
val EVENT_MARKS = mapOf(
    org.openyconnect.protocol.JoltWatch.BRAKE to (androidx.compose.ui.graphics.Color(0xFFFF4FA3) to "Strong braking"),
    org.openyconnect.protocol.JoltWatch.ACCEL to (androidx.compose.ui.graphics.Color(0xFF7C4DFF) to "Strong acceleration"),
    org.openyconnect.protocol.JoltWatch.BUMP to (androidx.compose.ui.graphics.Color(0xFF8D5524) to "Possible bump"),
    REPEAT_BUMP to (androidx.compose.ui.graphics.Color(0xFFD50000) to "Bump on several rides"))

/** "● 2 Strong braking" per kind that occurs in [kinds]. */
@Composable
fun EventLegend(kinds: List<Int>, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EVENT_MARKS.forEach { (kind, look) ->
            val n = kinds.count { it == kind }
            if (n > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(look.first))
                Spacer(Modifier.width(5.dp))
                Text("$n ${look.second.lowercase()}", style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

/** A stretch of route with GPS; [runs] says which points were ridden in which speed band, [marks] where something happened. */
class Leg(val points: List<GeoPoint>, val runs: List<Pair<Int?, IntRange>>, val marks: List<Pair<GeoPoint, Int>> = emptyList())

fun Trip.geo() = trackParts().map { part -> Leg(part.map { GeoPoint(it[1] / 1e5, it[2] / 1e5) }, speedRuns(part),
    events.filter { it[0] in part.first()[0]..part.last()[0] }.mapNotNull { e -> placeAt(e[0])?.let { GeoPoint(it.first, it.second) to e[1] } }) }

/** Battery saver on most phones cuts GPS with the screen off, and an app can't get around it. */
private fun saverCutsGps(c: Context) = c.getSystemService(PowerManager::class.java).locationPowerSaveMode in setOf(
    PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF, PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF,
    PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF)

@Composable
fun GpsWarning(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val cut by polled(::saverCutsGps)
    if (!cut) return
    Panel(modifier, onClick = { runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_BATTERY_SAVER_SETTINGS)) } }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.LocationOff, null, tint = LocalStyle.current.warn)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Routes will have gaps", style = MaterialTheme.typography.titleMedium)
                Text("Power saving turns GPS off when the screen is off. Tap to switch it off before you ride.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Rounded.ChevronRight, null)
        }
    }
}

// ---------------------------------------------------------------- Parking

private val parkFmt = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())

@Composable
fun ParkingCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val p = Bike.parking
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(30_000) } }
    Panel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.LocalParking, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp)); Label("Parking spot")
        }
        Spacer(Modifier.height(10.dp))
        when {
            p == null -> Text("Saved each time you switch the bike off.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Bike.status == "Connected" -> Text("Riding now. The spot is saved when you switch off.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                Text(parkFmt.format(Date(p.time)), style = MaterialTheme.typography.titleMedium)
                Text("Parked ${since(now - p.time)} ago", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (p.lat != null && p.lon != null) {
                    // Directions URL works with Google Maps or any browser.
                    val open = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${p.lat},${p.lon}&travelmode=walking"))) }
                    Spacer(Modifier.height(12.dp))
                    OsmMap(listOf(GeoPoint(p.lat, p.lon)), Modifier.fillMaxWidth().height(150.dp), pin = true, onClick = open)
                    Spacer(Modifier.height(10.dp))
                    FilledTonalButton(open, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.DirectionsWalk, null); Spacer(Modifier.width(6.dp)); Text("Walk to the bike") }
                } else Text("No GPS fix when parked. Allow location for the app to save the spot.",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun since(ms: Long): String {
    val m = ms / 60_000; val h = m / 60; val d = h / 24
    return when { d > 0 -> "${d} d ${h % 24} h"; h > 0 -> "${h} h ${m % 60} min"; else -> "$m min" }
}

// ---------------------------------------------------------------- Maintenance

private fun today() = LocalDate.now().toEpochDay()

private fun shownOdo(s: Settings) = Bike.ecuOdo()?.let { OdoCal.shown(it, OdoCal.parse(s.odoCal)) }

@Composable
private fun levelColor(level: Int) = when (level) {
    2 -> LocalStyle.current.danger; 1 -> LocalStyle.current.warn; else -> MaterialTheme.colorScheme.primary
}

/** Service items with progress bars. With [limit] (home widget) only the ones closest to due. */
@Composable
fun ServiceCard(s: Settings, modifier: Modifier = Modifier, limit: Int = Int.MAX_VALUE) {
    val odo = shownOdo(s)
    val today = today()
    val items = s.serviceItems
    var editing by remember { mutableStateOf<Maintenance.Item?>(null) }
    Panel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Build, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp)); Label("Maintenance", Modifier.weight(1f))
            Icon(Icons.Rounded.Add, "Add item", Modifier.size(22.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .clickable { editing = Maintenance.Item(System.currentTimeMillis(), "", 0, 0) }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        val shown = if (items.size <= limit) items
            else items.sortedByDescending { Maintenance.status(it, odo, today)?.used ?: -1.0 }.take(limit)
        shown.forEach { i -> ServiceRow(i, Maintenance.status(i, odo, today), s.units) { editing = i } }
        if (items.size > shown.size) Text("+${items.size - shown.size} more", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    editing?.let { ServiceDialog(s, it, odo) { editing = null } }
}

@Composable
private fun ServiceRow(i: Maintenance.Item, st: Maintenance.Status?, u: Units, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(tileShape).clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(i.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(when (st?.level) { null -> "Not set"; 2 -> "Overdue"; 1 -> "Due soon"; else -> "OK" }, style = MaterialTheme.typography.bodySmall,
                color = if (st == null) MaterialTheme.colorScheme.onSurfaceVariant else levelColor(st.level))
        }
        if (st == null) {
            Text("Tap to enter the last service", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator({ st.used.toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(6.dp).clip(tileShape), color = levelColor(st.level),
            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f), drawStopIndicator = {})
        Spacer(Modifier.height(6.dp))
        Text(listOfNotNull(
            st.kmLeft?.let { if (it >= 0) "%,.0f %s left".format(u.dist(it), u.distLabel) else "%,.0f %s over".format(u.dist(-it), u.distLabel) },
            st.daysLeft?.let { if (it >= 0) "$it days left" else "${-it} days over" },
        ).joinToString(" · ").ifEmpty { "Waiting for the odometer" }, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServiceDialog(s: Settings, item: Maintenance.Item, odo: Double?, onClose: () -> Unit) {
    val isNew = s.serviceItems.none { it.id == item.id }
    var name by remember { mutableStateOf(item.name) }
    var km by remember { mutableStateOf(if (item.lastOdo >= 0) "%.0f".format(item.lastOdo) else odo?.let { "%.0f".format(it) } ?: "") }
    var day by remember { mutableLongStateOf(if (item.lastOdo >= 0) item.lastDay.toLong() else today()) }
    var everyKm by remember { mutableIntStateOf(item.everyKm) }
    var everyDays by remember { mutableIntStateOf(item.everyDays) }
    var pickDate by remember { mutableStateOf(false) }
    val valid = name.isNotBlank() && (everyKm > 0 || everyDays > 0)
    fun save(lastOdo: Double, lastDay: Long) {
        val i = Maintenance.Item(item.id, name.trim(), everyKm, everyDays, lastOdo, lastDay.toInt())
        val all = s.serviceItems
        s.serviceItems = if (isNew) all + i else all.map { if (it.id == i.id) i else it }
        onClose()
    }
    AlertDialog(onDismissRequest = onClose, title = { Text(if (isNew) "New maintenance item" else item.name) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") }, shape = tileShape)
                Spacer(Modifier.height(12.dp)); Label("Last done"); Spacer(Modifier.height(4.dp))
                Text("From the service sticker, or tap Done now if you just did it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(km, { km = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Odometer") }, suffix = { Text("km") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), shape = tileShape)
                Spacer(Modifier.height(8.dp))
                OutlinedButton({ pickDate = true }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.CalendarMonth, null); Spacer(Modifier.width(6.dp)); Text(LocalDate.ofEpochDay(day).toString())
                }
                Spacer(Modifier.height(12.dp)); Label("Remind every (empty = no limit)"); Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("km", everyKm.toFloat(), Modifier.weight(1f)) { everyKm = it.toInt().coerceAtLeast(0) }
                    NumberField("days", everyDays.toFloat(), Modifier.weight(1f)) { everyDays = it.toInt().coerceAtLeast(0) }
                }
                if (!isNew) {
                    Spacer(Modifier.height(8.dp))
                    TextButton({ s.serviceItems = s.serviceItems.filter { it.id != item.id }; onClose() }) {
                        Icon(Icons.Rounded.Delete, null, tint = LocalStyle.current.danger); Spacer(Modifier.width(6.dp))
                        Text("Delete item", color = LocalStyle.current.danger)
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (odo != null) TextButton({ save(odo, today()) }, enabled = valid) { Text("Done now") }
                TextButton({ save(parseNumber(km) ?: -1.0, day) }, enabled = valid) { Text("Save") }
            }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } })
    if (pickDate) {
        // The last change can't be in the future.
        val state = rememberDatePickerState(day * 86_400_000L, selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / 86_400_000L <= today()
            override fun isSelectableYear(year: Int) = year <= LocalDate.now().year
        })
        DatePickerDialog(onDismissRequest = { pickDate = false },
            confirmButton = { TextButton({ state.selectedDateMillis?.let { day = it / 86_400_000L }; pickDate = false }) { Text("OK") } },
            dismissButton = { TextButton({ pickDate = false }) { Text("Cancel") } }) {
            DatePicker(state)
        }
    }
}

/**
 * Full-screen warning when an item turns due soon or overdue. Once per crossing: dismissing stores each
 * item's level in [Settings.serviceSeen]; a service lowers the level, so the next crossing warns again.
 */
@Composable
fun ServiceAlert(s: Settings) {
    val odo = shownOdo(s)
    val today = today()
    val items = s.serviceItems
    val now = Maintenance.levels(items, odo, today)
    val seen = Maintenance.parseLevels(s.serviceSeen)
    // Without the odometer only time counts: don't lower anything on that partial view.
    LaunchedEffect(now, seen, odo == null) {
        if (odo != null && seen.any { (id, l) -> l > (now[id] ?: 0) })
            s.serviceSeen = Maintenance.encodeLevels(seen.mapValues { (id, l) -> minOf(l, now[id] ?: 0) })
    }
    val due = items.filter { (now[it.id] ?: 0) > (seen[it.id] ?: 0) }
    if (due.isEmpty()) return
    val dismiss = { s.serviceSeen = Maintenance.encodeLevels(seen + now) }
    val worst = due.maxOf { now[it.id] ?: 0 }
    val col = levelColor(worst)
    val u = s.units
    androidx.compose.ui.window.Dialog(dismiss, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(48.dp))
                Icon(Icons.Rounded.Warning, null, Modifier.size(80.dp), tint = col)
                Spacer(Modifier.height(12.dp))
                Text(if (worst == 2) "Service overdue" else "Service due soon", style = MaterialTheme.typography.headlineMedium, color = col)
                Spacer(Modifier.height(24.dp))
                due.forEach { i ->
                    val st = Maintenance.status(i, odo, today) ?: return@forEach
                    Panel(Modifier.fillMaxWidth().padding(bottom = 12.dp), padding = 16.dp) {
                        Text(Maintenance.describe(i, st, { u.dist(it) }, u.distLabel), style = MaterialTheme.typography.bodyLarge)
                        if (odo != null) TextButton({
                            s.serviceItems = s.serviceItems.map { if (it.id == i.id) it.copy(lastOdo = odo, lastDay = today.toInt()) else it }
                        }) { Text("Done now") }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(dismiss, Modifier.fillMaxWidth()) { Text("Got it") }
            }
        }
    }
}

// ---------------------------------------------------------------- Stars

@Composable
fun Stars(rating: Int, size: androidx.compose.ui.unit.Dp = 18.dp, onRate: ((Int) -> Unit)? = null) {
    Row {
        for (i in 1..5) Icon(if (i <= rating) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (onRate != null) "$i stars" else null,
            Modifier.size(size).let { m -> onRate?.let { r -> m.clip(androidx.compose.foundation.shape.CircleShape).clickable { r(if (rating == i) 0 else i) } } ?: m },
            tint = if (i <= rating) LocalStyle.current.warn else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
    }
}

// ---------------------------------------------------------------- Fuel history

/** Fuel per day of a month, or per month of a year, with that period's totals (stock app's Fuel Consumption screen). */
@Composable
fun FuelHistory(trips: List<Trip>, u: Units, modifier: Modifier = Modifier) {
    var byYear by remember { mutableStateOf(false) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    val zone = ZoneId.systemDefault()
    fun date(t: Trip) = java.time.Instant.ofEpochMilli(t.start).atZone(zone).toLocalDate()
    val inPeriod = trips.filter { date(it).let { d -> d.year == month.year && (byYear || d.monthValue == month.monthValue) } }
    val slots = if (byYear) 12 else month.lengthOfMonth()
    val liters = FloatArray(slots)
    inPeriod.forEach { t -> val d = date(t); liters[(if (byYear) d.monthValue else d.dayOfMonth) - 1] += (t.fuelMl / 1000).toFloat() }
    val km = inPeriod.sumOf { it.distanceKm }; val l = inPeriod.sumOf { it.fuelMl } / 1000

    Panel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ month = if (byYear) month.minusYears(1) else month.minusMonths(1) }) { Icon(Icons.Rounded.ChevronLeft, "Previous") }
            Text(if (byYear) "${month.year}" else month.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy")),
                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton({ month = if (byYear) month.plusYears(1) else month.plusMonths(1) }, enabled = month < YearMonth.now() && (!byYear || month.year < YearMonth.now().year)) {
                Icon(Icons.Rounded.ChevronRight, "Next")
            }
        }
        Segmented(listOf("m" to "Month", "y" to "Year"), if (byYear) "y" else "m") { byYear = it == "y" }
        Spacer(Modifier.height(14.dp))
        Label("Fuel used, L")
        Spacer(Modifier.height(8.dp))
        val labels = if (byYear) listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")
            else (1..slots).map { if (it == 1 || it % 5 == 0) "$it" else "" }
        Bars(liters.toList(), labels, MaterialTheme.colorScheme.primary, Modifier.fillMaxWidth().height(130.dp))
        Spacer(Modifier.height(14.dp))
        Row {
            Stat("Average", fmt(u.econ(if (l > 0) km / l else null), 1), u.econLabel, Modifier.weight(1f))
            Stat("Distance", fmt(u.dist(km), 1), u.distLabel, Modifier.weight(1f))
            Stat("Fuel", fmt(l, 2), "L", Modifier.weight(1f))
        }
    }
}

/** Re-reads [check] every 2 s while on screen, so it follows changes made in Settings or the quick panel. */
@Composable
private fun <T> polled(check: (Context) -> T): State<T> {
    val ctx = LocalContext.current
    val shown = LocalTabShown.current
    return produceState(check(ctx), shown) { while (shown) { value = check(ctx); delay(2000) } }
}

private fun appSettings(ctx: Context) =
    Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))

/** One thing the app needs from Android: what it unlocks, how to check it, where to fix it (null = app's settings page). */
private class Perm(val name: String, val why: String, val settings: String?, val granted: (Context) -> Boolean)

private fun runtime(vararg p: String): (Context) -> Boolean = { c -> p.all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } }

private val PERMS = listOf(
    Perm("Nearby devices", "Find and connect to the bike", null, runtime(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)),
    Perm("Notifications", "Connection status and alerts", null, runtime(Manifest.permission.POST_NOTIFICATIONS)),
    Perm("Phone", "Calls on the dash", null, runtime(Manifest.permission.READ_PHONE_STATE)),
    Perm("Contacts", "Names for incoming calls", null, runtime(Manifest.permission.READ_CONTACTS)),
    Perm("Call control", "Answer and end calls from the handlebar", null, runtime(Manifest.permission.ANSWER_PHONE_CALLS)),
    Perm("Call log", "Caller's number, so saved names show instead of caller-ID names", null, runtime(Manifest.permission.READ_CALL_LOG)),
    Perm("SMS","Auto-reply when you cut a call from the bike", null, runtime(Manifest.permission.SEND_SMS)),
    Perm("Location", "Ride tracks, parking spot, weather", null, runtime(Manifest.permission.ACCESS_FINE_LOCATION)),
    Perm("Notification access", "Messages, caller names, navigation, music", AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS, ::notifAccess),
)

/** Settings: app permissions, collapsed to a summary line until tapped. */
@Composable
fun PermsCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val granted by polled { c -> PERMS.map { it.granted(c) } }
    var open by remember { mutableStateOf(false) }
    val missing = granted.count { !it }
    Panel(modifier.animateContentSize(), onClick = { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, null, tint = if (missing == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("App permissions", style = MaterialTheme.typography.titleSmall)
                Text(if (missing == 0) "All granted" else "$missing of ${PERMS.size} missing", style = MaterialTheme.typography.bodySmall,
                    color = if (missing == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Collapse" else "Expand")
        }
        if (open) {
            Spacer(Modifier.height(8.dp))
            PERMS.forEachIndexed { i, p ->
                val ok = granted[i]
                // Runtime permissions go to the app's page: Android stops showing the request dialog after two denials.
                Row(Modifier.fillMaxWidth().clip(tileShape).clickable(enabled = !ok) {
                    ctx.startActivity(p.settings?.let(::Intent) ?: appSettings(ctx))
                }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel, if (ok) "Granted" else "Not granted",
                        Modifier.size(18.dp), tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyMedium)
                        Text(p.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!ok) Text("Allow", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/**
 * A phone setting the ride depends on: label for the good and bad state, and where to fix it.
 * [soft] = only degrades things (battery saver), so the bad state is shown muted instead of in the error color.
 */
private class Toggle(val name: String, val icon: ImageVector, val good: String, val bad: String, val soft: Boolean = false,
                     val fix: (Context) -> Intent, val ok: (Context) -> Boolean)

private fun open(action: String): (Context) -> Intent = { Intent(action) }

private val TOGGLES = listOf(
    Toggle("Bluetooth", Icons.Rounded.Bluetooth, "On", "Off", fix = open(AndroidSettings.ACTION_BLUETOOTH_SETTINGS)) {
        it.getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true
    },
    Toggle("Location", Icons.Rounded.LocationOn, "On", "Off", fix = open(AndroidSettings.ACTION_LOCATION_SOURCE_SETTINGS)) {
        it.getSystemService(LocationManager::class.java).isLocationEnabled
    },
    Toggle("Internet", Icons.Rounded.Wifi, "On", "Off", fix = open(AndroidSettings.Panel.ACTION_INTERNET_CONNECTIVITY)) {
        val cm = it.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    },
    // Both directions: reading other apps' notifications (dash) and posting our own (connection status).
    Toggle("Notifications", Icons.Rounded.Notifications, "On", "Off", fix = { c ->
        if (!notifAccess(c)) Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        else Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, c.packageName)
    }) { notifAccess(it) && it.getSystemService(NotificationManager::class.java).areNotificationsEnabled() },
    // Battery optimisation can stop the bike service mid-ride on aggressive OEMs.
    Toggle("Background", Icons.Rounded.BatteryChargingFull, "Allowed", "Limited", fix = open(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) {
        it.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(it.packageName)
    },
    Toggle("Battery saver", Icons.Rounded.BatterySaver, "Off", "On", soft = true, fix = open(AndroidSettings.ACTION_BATTERY_SAVER_SETTINGS)) {
        !it.getSystemService(PowerManager::class.java).isPowerSaveMode
    },
)

private fun notifAccess(c: Context) =
    c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(c, NotifListener::class.java))

/** Ride widget: is the phone set up to ride. Colors come from the theme (primary = fine, error = needs fixing). Tap a tile to fix it. */
@Composable
fun PhoneCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val ok by polled { c -> TOGGLES.map { it.ok(c) } }
    val cs = MaterialTheme.colorScheme
    Panel(modifier, padding = 12.dp) {
        TOGGLES.withIndex().chunked(3).forEach { row ->
            Row {
                row.forEach { (i, t) ->
                    val c = when { ok[i] -> cs.primary; t.soft -> cs.onSurfaceVariant; else -> cs.error }
                    Column(Modifier.weight(1f).clip(tileShape).clickable { runCatching { ctx.startActivity(t.fix(ctx)) } }.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(t.icon, null, Modifier.size(22.dp), tint = c)
                        Spacer(Modifier.height(4.dp))
                        Text(t.name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        Text(if (ok[i]) t.good else t.bad, style = MaterialTheme.typography.labelMedium, color = c)
                    }
                }
            }
        }
    }
}
