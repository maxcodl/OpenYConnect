package org.openyconnect

import android.content.Intent
import android.location.LocationManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.openyconnect.protocol.MapLinks
import org.openyconnect.protocol.NaviState
import org.openyconnect.ui.OpenYTheme
import org.openyconnect.ui.Settings
import java.net.HttpURLConnection
import java.net.URL

/**
 * Keyless navigation screen (no Google API key): OpenFreeMap vector tiles on MapLibre, Photon search, Valhalla routes.
 * Same flow as [NaviActivity]; guidance feeds the dash through [OsmNav].
 */
class OsmNaviActivity : ComponentActivity() {
    private val settings by lazy { Settings(getSharedPreferences("bike", MODE_PRIVATE)) }
    private lateinit var mapView: MapView
    private var map by mutableStateOf<MapLibreMap?>(null)
    private var style by mutableStateOf<Style?>(null)
    private var pick by mutableStateOf<MapLinks.Place?>(null)
    private var results by mutableStateOf<List<MapLinks.Place>>(emptyList())
    private var following by mutableStateOf(true)
    private var bearing by mutableFloatStateOf(0f)
    private var tts: android.speech.tts.TextToSpeech? = null
    private var mapBottom by mutableIntStateOf(0)
    private var lastFix = 0L
    private val me = MyLocation(this) { onMe() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MapLibre.getInstance(this)
        mapView = MapView(this).also { it.onCreate(savedInstanceState) }
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(o: LifecycleOwner) { settings.reload(); mapView.onStart(); me.start() }
            override fun onResume(o: LifecycleOwner) = mapView.onResume()
            override fun onPause(o: LifecycleOwner) = mapView.onPause()
            override fun onStop(o: LifecycleOwner) { mapView.onStop(); me.stop() }
            override fun onDestroy(o: LifecycleOwner) { mapView.onDestroy(); tts?.shutdown() }
        })
        mapView.getMapAsync { m ->
            m.uiSettings.isCompassEnabled = false // ours sits with the other map buttons
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = false // personal app: clean map
            m.addOnCameraMoveListener { bearing = m.cameraPosition.bearing.toFloat() }
            m.uiSettings.isRotateGesturesEnabled = true
            m.addOnMapLongClickListener { p -> show(MapLinks.Place(p.latitude, p.longitude, "Pinned point")); true }
            m.addOnMapClickListener { if (results.isNotEmpty() || q.isNotEmpty()) clearSearch(); false }
            m.addOnCameraMoveStartedListener { r -> if (r == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) following = false }
            map = m
        }
        tts = android.speech.tts.TextToSpeech(this) { if (it == android.speech.tts.TextToSpeech.SUCCESS) tts?.language = java.util.Locale.getDefault() }
        setContent { OpenYTheme(settings) { Screen() } }
        handle(intent)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); mapView.onSaveInstanceState(out) }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun show(p: MapLinks.Place) {
        pick = p; results = emptyList(); following = false
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lng), 16.0))
        updatePin()
    }

    private fun here() = me.loc ?: runCatching { getSystemService(LocationManager::class.java).getLastKnownLocation(LocationManager.FUSED_PROVIDER) }.getOrNull()

    private fun go(p: MapLinks.Place) {
        val l = here() ?: run { GNav.status = "Waiting for a GPS fix. Try again in a moment."; return }
        pick = null; results = emptyList(); updatePin()
        lifecycleScope.launch(Dispatchers.IO) { OsmNav.go(l, p); withContext(Dispatchers.Main) { following = true; onMe() } }
    }

    /** Voice guidance: one call-out about 250 m before a maneuver and one right at it. */
    private var spoken = ""
    private fun speak(s: org.openyconnect.protocol.Navi.Step?) {
        if (s == null || !settings.navVoice || !GNav.guiding) return
        val stage = if (s.meters <= 40) 2 else if (s.meters <= 250) 1 else 0
        val key = "${s.maneuver}|${s.instruction}|$stage"
        if (stage == 0 || key == spoken) return
        spoken = key
        val what = when (s.maneuver) {
            org.openyconnect.protocol.Navi.TURN_LEFT -> "turn left"; org.openyconnect.protocol.Navi.TURN_RIGHT -> "turn right"
            org.openyconnect.protocol.Navi.SLIGHT_LEFT -> "bear left"; org.openyconnect.protocol.Navi.SLIGHT_RIGHT -> "bear right"
            org.openyconnect.protocol.Navi.SHARP_LEFT -> "turn sharp left"; org.openyconnect.protocol.Navi.SHARP_RIGHT -> "turn sharp right"
            org.openyconnect.protocol.Navi.KEEP_LEFT -> "keep left"; org.openyconnect.protocol.Navi.KEEP_RIGHT -> "keep right"
            org.openyconnect.protocol.Navi.U_TURN_CLOCKWISE, org.openyconnect.protocol.Navi.U_TURN_COUNTERCLOCKWISE -> "make a U-turn"
            org.openyconnect.protocol.Navi.MERGE -> "merge"; org.openyconnect.protocol.Navi.DESTINATION -> "arrive at your destination"
            org.openyconnect.protocol.Navi.ROUNDABOUT_CLOCKWISE, org.openyconnect.protocol.Navi.ROUNDABOUT_COUNTERCLOCKWISE -> "enter the roundabout"
            else -> "continue"
        }
        val onto = if (s.instruction.isNotEmpty() && s.maneuver != org.openyconnect.protocol.Navi.DESTINATION) " onto ${s.instruction}" else ""
        tts?.speak(if (stage == 1) "In ${s.meters / 10 * 10} meters, $what$onto" else "$what$onto".replaceFirstChar { it.uppercase() },
            android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "nav")
    }

    private fun follow() { following = true; onMe() }

    /** Position or compass changed: move the dot, feed guidance, and (when following) the camera. */
    private fun onMe() {
        val l = me.loc ?: return
        val m = map ?: return
        if (l.time != lastFix) { lastFix = l.time; OsmNav.update(l); org.openyconnect.widget.NavWidget.poke(this) }
        style?.getSourceAs<GeoJsonSource>("me")?.setGeoJson(Feature.fromGeometry(Point.fromLngLat(l.longitude, l.latitude)).also { it.addNumberProperty("rot", me.heading) })
        if (!following) return
        val v = settings.navView
        m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(l.latitude, l.longitude))
            .zoom(if (OsmNav.route != null) 17.0 else 16.0).bearing(if (v == 1) 0.0 else me.heading.toDouble()).tilt(if (v == 0) 45.0 else 0.0).build()), 120)
    }

    private fun updatePin() {
        val p = pick
        style?.getSourceAs<GeoJsonSource>("pin")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(p?.let { Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)) })))
    }

    private fun updateRoute() {
        val r = OsmNav.route
        style?.getSourceAs<GeoJsonSource>("route")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(r?.let { Feature.fromGeometry(LineString.fromLngLats(it.pts.map { p -> Point.fromLngLat(p.second, p.first) })) })))
    }

    /** Sources and layers our overlays live in; re-created whenever the style is replaced. */
    private fun install(s: Style, color: Int) {
        s.addImage("me", MyLocation.dot(color)); s.addImage("pin", MyLocation.pin(color))
        for (id in listOf("route", "pin", "me")) s.addSource(GeoJsonSource(id))
        s.addSource(RasterSource("sat", TileSet("2.2.0", "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}")
            .also { it.attribution = "© Esri" }, 256))
        s.addLayer(RasterLayer("sat", "sat").withProperties(visibility(if (settings.navSatellite) Property.VISIBLE else Property.NONE)))
        s.addLayer(LineLayer("route-casing", "route").withProperties(lineColor(0xAA000000.toInt()), lineWidth(9f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
        s.addLayer(LineLayer("route-line", "route").withProperties(lineColor(color), lineWidth(6f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
        s.addLayer(SymbolLayer("pin", "pin").withProperties(iconImage("pin"), iconAnchor(Property.ICON_ANCHOR_BOTTOM), iconAllowOverlap(true), iconIgnorePlacement(true)))
        s.addLayer(SymbolLayer("me", "me").withProperties(iconImage("me"), iconRotate(Expression.get("rot")),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), iconAllowOverlap(true), iconIgnorePlacement(true)))
        style = s; updatePin(); updateRoute(); onMe()
    }

    private var q by mutableStateOf("")

    private fun clearSearch() { q = ""; results = emptyList(); GNav.status = "" }

    /** Pasted/shared link or coordinates → place. */
    private fun openLink(raw: String) {
        GNav.status = "Opening link"; results = emptyList()
        lifecycleScope.launch {
            val place = withContext(Dispatchers.IO) { MapLinks.resolve(raw) { OsmNav.search(it, here()).firstOrNull() } }
            if (place == null) GNav.status = "Couldn't find that place" else { q = ""; show(place); GNav.status = "" }
        }
    }

    private fun pasteLink() {
        val t = getSystemService(android.content.ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        if (t.isNullOrEmpty()) GNav.status = "Clipboard is empty" else { q = t; if (MapLinks.isLink(t)) openLink(t) }
    }

    private fun handle(i: Intent?) {
        val raw = when (i?.action) { Intent.ACTION_VIEW -> i.dataString; Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT); else -> null } ?: return
        setIntent(Intent())
        openLink(raw)
    }

    @Composable
    private fun Screen() {
        val cs = MaterialTheme.colorScheme
        val color = cs.primary.toArgb()
        val m = map
        // Map colours come from the app theme (light, dark, AMOLED); the moon button (Driving mode) strips it to roads and names on pure black.
        val pal = MapPalette.of(cs, settings.navAmoled)
        val key = listOf(pal.land, pal.road, pal.roadMajor, pal.water, pal.park, pal.building, pal.label, pal.black)
        LaunchedEffect(m, key) {
            if (m == null) return@LaunchedEffect
            if (style != null) kotlinx.coroutines.delay(300) // the theme animates colours: apply once they settle (not on first open)
            OsmStyle.dir = cacheDir
            val json = withContext(Dispatchers.IO) { runCatching { OsmStyle.json(pal) }.getOrNull() }
            if (json == null) { GNav.status = "Couldn't load the map (no internet?)"; return@LaunchedEffect }
            style = null
            m.setStyle(Style.Builder().fromJson(json)) { install(it, color) }
        }
        // Status bar icons must read against the map behind them (edge to edge).
        val view = LocalView.current
        LaunchedEffect(pal.light) { androidx.core.view.WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = pal.light }
        LaunchedEffect(style, color) {
            style?.run { addImage("me", MyLocation.dot(color)); addImage("pin", MyLocation.pin(color)); getLayer("route-line")?.setProperties(lineColor(color)) }
        }
        LaunchedEffect(OsmNav.version, style) { updateRoute() }
        LaunchedEffect(style, settings.navSatellite) {
            style?.getLayer("sat")?.setProperties(visibility(if (settings.navSatellite) Property.VISIBLE else Property.NONE))
        }
        LaunchedEffect(NaviState.step, settings.navVoice) { speak(NaviState.step) }
        LaunchedEffect(m, mapBottom) { m?.setPadding(0, 0, 0, mapBottom) }
        LaunchedEffect(settings.navView) { if (following) follow() }
        LaunchedEffect(GNav.guiding) {
            if (GNav.guiding) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        Box(Modifier.fillMaxSize()) {
            AndroidView({ mapView }, Modifier.fillMaxSize())
            Overlay()
        }
    }

    @Composable
    private fun Overlay() {
        val scope = rememberCoroutineScope()
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.activity.compose.BackHandler(results.isNotEmpty() || q.isNotEmpty()) { clearSearch(); focus.clearFocus() }
        val step = NaviState.step
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.Bottom) {
            val card = Modifier.fillMaxWidth().padding(top = 8.dp)
            val rootH = LocalView.current.rootView.height
            val edge = Modifier.onGloballyPositioned { c -> mapBottom = (rootH - c.positionInWindow().y).toInt().coerceAtLeast(0) }
            val shape = RoundedCornerShape(20.dp)
            @OptIn(ExperimentalLayoutApi::class)
            if (!WindowInsets.isImeVisible && results.isEmpty()) Controls(Modifier.align(Alignment.End))
            if (GNav.status.isNotEmpty()) Surface(card, shape, tonalElevation = 3.dp, shadowElevation = 4.dp) {
                Text(GNav.status, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            if (GNav.guiding) Surface(card.then(edge), shape, tonalElevation = 3.dp, shadowElevation = 4.dp) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (step != null) Text(step.instruction.ifEmpty { "Continue" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(GNav.destination.orEmpty() + (step?.let { " · %.1f km · %d min".format(it.destMeters / 1000.0, (it.destSeconds + 59) / 60) } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button({ OsmNav.stop() }) { Text("Stop") }
                }
            } else {
                pick?.let { p ->
                    Surface(card, shape, tonalElevation = 3.dp, shadowElevation = 4.dp) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (p.address.isNotEmpty()) Text(p.address, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton({ pick = null; updatePin() }) { Text("Cancel") }
                            Button({ go(p) }) { Icon(Icons.Rounded.Navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Go") }
                        }
                    }
                }
                if (results.isNotEmpty()) Surface(card.weight(1f, fill = false), RoundedCornerShape(24.dp), tonalElevation = 3.dp, shadowElevation = 4.dp) {
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 440.dp).padding(vertical = 6.dp)) {
                        items(results.size) { i ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 68.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            PlaceRow(results[i]) { show(results[i]); q = ""; focus.clearFocus() }
                        }
                    }
                }
                fun find() {
                    if (q.isBlank()) return clearSearch()
                    if (MapLinks.isLink(q)) return openLink(q)
                    GNav.status = "Searching"
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { OsmNav.search(q.trim(), here()) } }
                        results = r.getOrDefault(emptyList())
                        GNav.status = r.exceptionOrNull()?.let { "Search failed (${it.message}). Check internet." } ?: if (results.isEmpty()) "Nothing found for \"$q\"" else ""
                    }
                }
                Surface(card.then(edge), RoundedCornerShape(28.dp), tonalElevation = 3.dp, shadowElevation = 4.dp) {
                    TextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search · OpenStreetMap (or long-press)") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true,
                        trailingIcon = {
                            if (q.isNotEmpty() || results.isNotEmpty()) IconButton({ clearSearch(); focus.clearFocus() }) { Icon(Icons.Rounded.Close, "Clear search") }
                            else IconButton({ pasteLink() }) { Icon(Icons.Rounded.ContentPaste, "Paste a map link") }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { find() }),
                        colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                }
            }
        }
    }

    @Composable
    private fun Controls(modifier: Modifier) {
        val s = settings
        @Composable fun B(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, on: Boolean = false, click: () -> Unit) =
            FilledTonalIconButton(click, Modifier.size(48.dp), colors = if (on) IconButtonDefaults.filledIconButtonColors()
                else IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surface)) { Icon(icon, desc) }
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!following) B(Icons.Rounded.MyLocation, "Recenter", on = true) { follow() }
            CompassButton(bearing) {
                if (following) { s.navView = 1; follow() }
                else map?.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(map!!.cameraPosition).bearing(0.0).build()))
            }
            B(when (s.navView) { 1 -> Icons.Rounded.North; 2 -> Icons.Rounded.Navigation; else -> Icons.Rounded.ViewInAr },
                when (s.navView) { 1 -> "North up"; 2 -> "Heading up"; else -> "3D view" }) {
                s.navView = when (s.navView) { 0 -> 2; 2 -> 1; else -> 0 }
                follow()
            }
            B(Icons.Rounded.DarkMode, "Driving mode", s.navAmoled) { s.navAmoled = !s.navAmoled }
            B(Icons.Rounded.Layers, "Satellite", s.navSatellite) { s.navSatellite = !s.navSatellite }
            B(if (s.navVoice) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff, if (s.navVoice) "Mute voice" else "Unmute voice", s.navVoice) { s.navVoice = !s.navVoice }
        }
    }
}
