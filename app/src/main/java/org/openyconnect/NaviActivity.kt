package org.openyconnect

import android.content.Intent
import android.location.Address
import android.location.Geocoder
import android.location.LocationManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.ui.text.withStyle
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.libraries.navigation.ForceNightMode
import com.google.android.libraries.navigation.Navigator
import com.google.android.libraries.navigation.StylingOptions
import com.google.android.libraries.navigation.SupportNavigationFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openyconnect.protocol.MapLinks
import org.openyconnect.protocol.NaviState
import org.openyconnect.ui.OpenYTheme
import org.openyconnect.ui.Settings
import java.net.HttpURLConnection
import java.net.URL

/**
 * Google navigation screen: search (or a place shared from Google Maps / a geo: link, or a long-press on the map),
 * route, guide. Guidance keeps running in the background and feeds the dash through [GNav].
 */
class NaviActivity : FragmentActivity() {
    private val settings by lazy { Settings(getSharedPreferences("bike", MODE_PRIVATE)) }
    private var fragment: SupportNavigationFragment? = null
    /** Candidate destination waiting for "Go" (from search, a share or a long-press). */
    private var pick by mutableStateOf<MapLinks.Place?>(null)
    private var results by mutableStateOf<List<MapLinks.Place>>(emptyList())
    private var map by mutableStateOf<GoogleMap?>(null)
    /** Camera follows the rider; a pan or zoom by hand stops that until Recenter. */
    private var following by mutableStateOf(true)
    private var bearing by mutableFloatStateOf(0f)
    /** Pixels from the bottom of the screen to the top of our lowest card. */
    private var mapBottom by mutableIntStateOf(0)
    private val me = MyLocation(this) { onMe() }
    private var meMarker: Marker? = null
    private var pinMarker: Marker? = null
    private var insetTop = 0
    private fun hostPad() { findViewById<android.view.View>(HOST)?.setPadding(0, if (GNav.guiding) insetTop else 0, 0, 0) }
    private var dotColor = 0xFF2196F3.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // OpenStreetMap (MapLibre, Photon, Valhalla) when chosen, or on auto without a Google key.
        val engine = getSharedPreferences("bike", MODE_PRIVATE).getString("mapEngine", "auto")
        val noKey = GNav.key(this).isEmpty()
        if (engine == "osm" || noKey) {
            if (engine == "google") android.widget.Toast.makeText(this, "Add a Google API key in Settings to use Google Maps", android.widget.Toast.LENGTH_LONG).show()
            startActivity(Intent(intent).setClass(this, OsmNaviActivity::class.java)); finish(); return
        }
        enableEdgeToEdge()
        val root = FrameLayout(this)
        root.addView(FrameLayout(this).apply {
            id = HOST
            // Edge to edge: the map runs under the status bar; Google's turn header (only while guiding) starts below it.
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { _, ins ->
                insetTop = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars()).top; hostPad(); ins
            }
        })
        root.addView(ComposeView(this).apply { setContent { OpenYTheme(settings) { Overlay() } } })
        setContentView(root)
        start()
    }

    /** Starts Google navigation (again, after an error: the status card retries). */
    private fun start() = GNav.init(this) {
        fragment = supportFragmentManager.findFragmentById(HOST) as? SupportNavigationFragment
            ?: SupportNavigationFragment.newInstance().also { supportFragmentManager.beginTransaction().replace(HOST, it).commitNow() }
        fragment?.apply {
            setEtaCardEnabled(false)         // our bottom bar shows ETA plus Stop
            setRecenterButtonEnabled(false)  // ours works with and without a route
            setSpeedometerEnabled(true)
            setSpeedLimitIconEnabled(true)
            setReportIncidentButtonEnabled(false) // sat on top of our map buttons
            getMapAsync { m ->
                m.setOnMapLongClickListener { p -> show(MapLinks.Place(p.latitude, p.longitude, "Pinned point")) }
                m.setOnMapClickListener { if (results.isNotEmpty() || q.isNotEmpty()) clearSearch() }
                m.setOnCameraMoveStartedListener { r -> if (r == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) following = false }
                m.uiSettings.isMyLocationButtonEnabled = false
                m.uiSettings.isCompassEnabled = false // ours sits with the other map buttons
                m.setOnCameraMoveListener { bearing = m.cameraPosition.bearing }
                map = m
                follow()
            }
        }
        findViewById<android.view.View>(HOST)?.let { root ->
            root.viewTreeObserver.addOnGlobalLayoutListener { hideLogo(root) }
        }
        handle(intent)
    }

    /** The SDK offers no switch for its logo (an unlabelled ImageView, about 60x24 dp, bottom-left): find it by shape and hide it. */
    private fun hideLogo(v: android.view.View) {
        if (v is android.view.ViewGroup) { for (i in 0 until v.childCount) hideLogo(v.getChildAt(i)); return }
        if (v !is android.widget.ImageView || v.alpha == 0f || !v.contentDescription.isNullOrEmpty()) return
        val dm = resources.displayMetrics; val loc = IntArray(2); v.getLocationOnScreen(loc)
        val w = v.width / dm.density; val h = v.height / dm.density
        if (w in 40f..90f && h in 12f..32f && loc[0] < 120 * dm.density && loc[1] > dm.heightPixels * 0.6f) v.alpha = 0f
    }

    override fun onStart() { super.onStart(); settings.reload(); me.start() }
    override fun onStop() { super.onStop(); me.stop() }

    /** A candidate destination: remember it and fly the camera there. */
    private fun show(p: MapLinks.Place) {
        pick = p; results = emptyList(); following = false
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lng), 16f))
    }

    /** While guiding, Google's own follow camera; otherwise our camera driven by GPS and the compass. */
    private fun follow() {
        val m = map ?: return
        following = true
        if (GNav.guiding) m.followMyLocation(settings.navView) else onMe()
    }

    /** Position or compass changed: move the dot and, when following, the camera (north-up keeps bearing 0). */
    private fun onMe() {
        val m = map ?: return
        val l = me.loc ?: return
        val ll = LatLng(l.latitude, l.longitude)
        meMarker = (meMarker ?: m.addMarker(MarkerOptions().position(ll).flat(true).anchor(0.5f, 0.5f).zIndex(2f)
            .icon(BitmapDescriptorFactory.fromBitmap(MyLocation.dot(dotColor)))))?.also {
            it.position = ll; it.rotation = me.heading; it.isVisible = !GNav.guiding
        }
        if (!following || GNav.guiding) return
        val v = settings.navView
        m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(ll).zoom(16f)
            .bearing(if (v == 1) 0f else me.heading).tilt(if (v == 0) 45f else 0f).build()), 120, null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** geo: / google.navigation: links and text shared from Google Maps ("Name\nhttps://maps.app.goo.gl/..."). */
    private var q by mutableStateOf("")

    private fun clearSearch() { q = ""; results = emptyList(); GNav.status = "" }

    /** Pasted/shared link or coordinates → place. */
    private fun openLink(raw: String) {
        GNav.status = "Opening link"; results = emptyList()
        lifecycleScope.launch {
            val place = withContext(Dispatchers.IO) { MapLinks.resolve(raw) { search(it).firstOrNull() } }
            if (place == null) GNav.status = "Couldn't find that place" else { q = ""; show(place); GNav.status = "" }
        }
    }

    private fun pasteLink() {
        val t = getSystemService(android.content.ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        if (t.isNullOrEmpty()) GNav.status = "Clipboard is empty" else { q = t; if (MapLinks.isLink(t)) openLink(t) }
    }

    private fun handle(i: Intent?) {
        val raw = when (i?.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        setIntent(Intent()) // don't re-handle on rotation
        openLink(raw)
    }

    /** Google Places text search with the user's key (businesses and landmarks), else the on-device Geocoder (addresses). */
    private fun search(q: String): List<MapLinks.Place> {
        val here = me.loc ?: runCatching { getSystemService(LocationManager::class.java).getLastKnownLocation(LocationManager.FUSED_PROVIDER) }.getOrNull()
        return runCatching { places(q, here, restrict = true).ifEmpty { places(q, here, restrict = false) } }.onFailure { android.util.Log.w("OYC-Nav", "places search failed", it) }
            .getOrNull()?.takeIf { it.isNotEmpty() } ?: geocode(q, here)
    }

    /** Places API (New) Text Search, biased to 30 km around the rider. Free up to 5,000 searches a month. */
    private fun places(q: String, here: android.location.Location?, restrict: Boolean): List<MapLinks.Place> {
        val body = org.json.JSONObject().put("textQuery", q).put("pageSize", 6)
        // A bias still ranks famous same-name places abroad first, so try a hard ~55 km box around the rider before the soft bias.
        if (here != null && restrict) body.put("locationRestriction", org.json.JSONObject().put("rectangle", org.json.JSONObject()
            .put("low", org.json.JSONObject().put("latitude", here.latitude - 0.5).put("longitude", here.longitude - 0.5))
            .put("high", org.json.JSONObject().put("latitude", here.latitude + 0.5).put("longitude", here.longitude + 0.5))))
        else if (here != null) body.put("locationBias", org.json.JSONObject().put("circle", org.json.JSONObject()
            .put("center", org.json.JSONObject().put("latitude", here.latitude).put("longitude", here.longitude)).put("radius", 30000.0)))
        val c = URL("https://places.googleapis.com/v1/places:searchText").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("X-Goog-Api-Key", GNav.key(this))
            // rating/hours put this in the Enterprise SKU: 1,000 free searches a month, plenty for one rider.
            c.setRequestProperty("X-Goog-FieldMask", "places.displayName,places.formattedAddress,places.shortFormattedAddress,places.location," +
                "places.primaryTypeDisplayName,places.rating,places.userRatingCount,places.currentOpeningHours.openNow")
            // Lets an "Android apps" key restriction accept this plain HTTPS call.
            c.setRequestProperty("X-Android-Package", packageName)
            certSha1()?.let { c.setRequestProperty("X-Android-Cert", it) }
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode != 200) error("Places HTTP ${c.responseCode}: ${c.errorStream?.bufferedReader()?.readText()?.take(300)}")
            val a = org.json.JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("places") ?: return emptyList()
            return (0 until a.length()).map { a.getJSONObject(it) }.map { p ->
                val loc = p.getJSONObject("location")
                val lat = loc.getDouble("latitude"); val lng = loc.getDouble("longitude")
                val name = p.optJSONObject("displayName")?.optString("text").orEmpty()
                val addr = p.optString("shortFormattedAddress").ifEmpty { p.optString("formattedAddress") }.removePrefix("$name, ")
                MapLinks.Place(lat, lng, name.ifEmpty { addr }, addr,
                    kind = p.optJSONObject("primaryTypeDisplayName")?.optString("text").orEmpty(),
                    rating = p.optDouble("rating", 0.0), ratings = p.optInt("userRatingCount"),
                    openNow = p.optJSONObject("currentOpeningHours")?.let { if (it.has("openNow")) it.getBoolean("openNow") else null },
                    meters = metersFrom(here, lat, lng))
            }
        } finally { c.disconnect() }
    }

    private fun metersFrom(here: android.location.Location?, lat: Double, lng: Double): Int {
        if (here == null) return -1
        val r = FloatArray(1)
        android.location.Location.distanceBetween(here.latitude, here.longitude, lat, lng, r)
        return r[0].toInt()
    }

    private fun certSha1(): String? = runCatching {
        val info = packageManager.getPackageInfo(packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
        val cert = info.signingInfo!!.apkContentsSigners[0].toByteArray()
        java.security.MessageDigest.getInstance("SHA-1").digest(cert).joinToString("") { "%02X".format(it) }
    }.getOrNull()

    /** On-device Geocoder: near the rider first, then anywhere. */
    @Suppress("DEPRECATION")
    private fun geocode(q: String, here: android.location.Location?): List<MapLinks.Place> {
        val g = Geocoder(this)
        fun List<Address>?.places() = orEmpty().map { a ->
            val line = (0..a.maxAddressLineIndex).joinToString(", ") { a.getAddressLine(it) }
            val name = a.featureName?.takeIf { it.isNotBlank() && !it.all { c -> c.isDigit() || c == '+' } } ?: q
            MapLinks.Place(a.latitude, a.longitude, name, line.removePrefix("$name, "), meters = metersFrom(here, a.latitude, a.longitude))
        }
        return runCatching {
            here?.let { g.getFromLocationName(q, 6, it.latitude - 0.5, it.longitude - 0.5, it.latitude + 0.5, it.longitude + 0.5).places() }
                ?.takeIf { it.isNotEmpty() } ?: g.getFromLocationName(q, 6).places()
        }.getOrDefault(emptyList())
    }

    @Composable
    private fun Overlay() {
        val scope = rememberCoroutineScope()
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.activity.compose.BackHandler(results.isNotEmpty() || q.isNotEmpty()) { clearSearch(); focus.clearFocus() }
        val step = NaviState.step
        MapLook()
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.Bottom) {
            val card = Modifier.fillMaxWidth().padding(top = 8.dp)
            // The bottom-most card sets the map's bottom edge, so the Google logo sits right on top of it.
            val rootH = androidx.compose.ui.platform.LocalView.current.rootView.height
            val edge = Modifier.onGloballyPositioned { c -> mapBottom = (rootH - c.positionInWindow().y).toInt().coerceAtLeast(0) }
            val shape = RoundedCornerShape(20.dp)
            // Like Google Maps: map buttons step aside while typing or picking a search result.
            @OptIn(ExperimentalLayoutApi::class)
            if (!WindowInsets.isImeVisible && results.isEmpty()) MapControls(Modifier.align(Alignment.End))
            if (GNav.status.isNotEmpty()) Surface(card.clickable(enabled = GNav.navigator == null) { start() }, shape, tonalElevation = 3.dp, shadowElevation = 4.dp) {
                Text(GNav.status, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            if (GNav.guiding) Surface(card.then(edge), shape, tonalElevation = 3.dp, shadowElevation = 4.dp) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(GNav.destination.orEmpty(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (step != null) Text("%.1f km · %d min".format(step.destMeters / 1000.0, (step.destSeconds + 59) / 60),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button({ GNav.stop() }) { Text("Stop") }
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
                            TextButton({ pick = null }) { Text("Cancel") }
                            Button({ GNav.go(p.lat, p.lng, p.title); pick = null; results = emptyList() }, enabled = GNav.navigator != null) {
                                Icon(Icons.Rounded.Navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Go")
                            }
                        }
                    }
                }
                // weight(fill = false): the list shrinks to the space above the keyboard instead of running under the status bar.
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
                        results = withContext(Dispatchers.IO) { search(q.trim()) }
                        GNav.status = if (results.isEmpty()) "Nothing found for \"$q\"" else ""
                    }
                }
                Surface(card.then(edge), RoundedCornerShape(28.dp), tonalElevation = 3.dp, shadowElevation = 4.dp) {
                    TextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search · Google Maps (or long-press)") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true,
                        trailingIcon = {
                            if (q.isNotEmpty() || results.isNotEmpty()) IconButton({ clearSearch(); focus.clearFocus() }) { Icon(Icons.Rounded.Close, "Clear search") }
                            else IconButton({ pasteLink() }) { Icon(Icons.Rounded.ContentPaste, "Paste a map link") }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { find() }),
                        colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface, focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent))
                }
            }
        }
    }

    /** Applies the map settings and the app theme (dark app = night map, AMOLED = pure black style). */
    @Composable
    private fun MapLook() {
        val m = map
        val s = settings
        val cs = MaterialTheme.colorScheme
        val panel = cs.surfaceColorAtElevation(3.dp).toArgb()
        val panel2 = cs.surfaceColorAtElevation(8.dp).toArgb()
        LaunchedEffect(m, panel, cs.primary, cs.onSurface, s.navAmoled) {
            window.decorView.setBackgroundColor(if (settings.navAmoled) 0xFF000000.toInt() else cs.background.toArgb())
            // Google's turn header in the app's colors instead of its own green.
            fragment?.setStylingOptions(StylingOptions()
                .primaryDayModeThemeColor(panel).primaryNightModeThemeColor(panel)
                .secondaryDayModeThemeColor(panel2).secondaryNightModeThemeColor(panel2)
                .headerLargeManeuverIconColor(cs.primary.toArgb()).headerSmallManeuverIconColor(cs.primary.toArgb())
                .headerInstructionsTextColor(cs.onSurface.toArgb()).headerNextStepTextColor(cs.onSurface.toArgb())
                .headerDistanceValueTextColor(cs.onSurface.toArgb()).headerDistanceUnitsTextColor(cs.onSurfaceVariant.toArgb())
                .headerGuidanceRecommendedLaneColor(cs.primary.toArgb()))
        }
        // Map colours come from the app theme (light, dark, AMOLED); the moon button (Driving mode) strips it to roads and names on pure black.
        val pal = MapPalette.of(cs, s.navAmoled)
        val styleJson = googleStyle(pal)
        LaunchedEffect(m, styleJson) {
            if (m == null) return@LaunchedEffect
            kotlinx.coroutines.delay(300) // the theme animates colours: apply once they settle
            fragment?.setForceNightMode(if (pal.light) ForceNightMode.FORCE_DAY else ForceNightMode.FORCE_NIGHT)
            // Always an explicit style: setMapStyle(null) did not clear an earlier custom style.
            m.setMapStyle(MapStyleOptions(styleJson))
            m.isBuildingsEnabled = !pal.black
        }
        // Status bar icons must read against the map behind them (edge to edge).
        val view = androidx.compose.ui.platform.LocalView.current
        LaunchedEffect(pal.light) { androidx.core.view.WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = pal.light }
        LaunchedEffect(m, s.navTraffic, s.navSatellite) {
            if (m == null) return@LaunchedEffect
            m.isTrafficEnabled = s.navTraffic
            m.mapType = if (s.navSatellite) GoogleMap.MAP_TYPE_HYBRID else GoogleMap.MAP_TYPE_NORMAL
        }
        LaunchedEffect(m, s.navView, GNav.guiding) {
            hostPad()
            if (m == null) return@LaunchedEffect
            runCatching { m.isMyLocationEnabled = GNav.guiding } // Google's chevron while guiding, our dot otherwise
            meMarker?.isVisible = !GNav.guiding
            if (following) follow()
        }
        val dot = cs.primary.toArgb()
        LaunchedEffect(m, dot) {
            dotColor = dot
            meMarker?.setIcon(BitmapDescriptorFactory.fromBitmap(MyLocation.dot(dot)))
            pinMarker?.setIcon(BitmapDescriptorFactory.fromBitmap(MyLocation.pin(dot)))
        }
        LaunchedEffect(m, pick) {
            pinMarker?.remove(); pinMarker = null
            val p = pick ?: return@LaunchedEffect
            pinMarker = m?.addMarker(MarkerOptions().position(LatLng(p.lat, p.lng)).anchor(0.5f, 1f)
                .icon(BitmapDescriptorFactory.fromBitmap(MyLocation.pin(dotColor))))
        }
        LaunchedEffect(GNav.guiding, s.navVoice) {
            GNav.navigator?.setAudioGuidance(if (s.navVoice) Navigator.AudioGuidance.VOICE_ALERTS_AND_GUIDANCE or Navigator.AudioGuidance.BLUETOOTH_AUDIO
                else Navigator.AudioGuidance.SILENT)
            if (GNav.guiding) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        // Map content stays above our bottom card; the Google logo (bottom-left, ~40 dp) tucks in behind it.
        val logo = with(androidx.compose.ui.platform.LocalDensity.current) { 40.dp.roundToPx() }
        LaunchedEffect(m, mapBottom) { m?.setPadding(0, 0, 0, (mapBottom - logo).coerceAtLeast(0)) }
    }

    @Composable
    private fun MapControls(modifier: Modifier) {
        val s = settings
        @Composable fun B(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, on: Boolean = false, click: () -> Unit) =
            FilledTonalIconButton(click, Modifier.size(48.dp), colors = if (on) IconButtonDefaults.filledIconButtonColors()
                else IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surface)) { Icon(icon, desc) }
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!following) B(Icons.Rounded.MyLocation, "Recenter", on = true) { follow() }
            CompassButton(bearing) {
                if (following) { s.navView = 1; follow() }
                else map?.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(map!!.cameraPosition).bearing(0f).build()))
            }
            B(when (s.navView) { 1 -> Icons.Rounded.North; 2 -> Icons.Rounded.Navigation; else -> Icons.Rounded.ViewInAr },
                when (s.navView) { 1 -> "North up"; 2 -> "Heading up"; else -> "3D view" }) {
                s.navView = when (s.navView) { 0 -> 2; 2 -> 1; else -> 0 }
                follow()
            }
            B(Icons.Rounded.DarkMode, "Driving mode", s.navAmoled) { s.navAmoled = !s.navAmoled }
            B(Icons.Rounded.Traffic, "Traffic", s.navTraffic) { s.navTraffic = !s.navTraffic }
            B(Icons.Rounded.Layers, "Satellite", s.navSatellite) { s.navSatellite = !s.navSatellite }
            B(if (s.navVoice) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff, if (s.navVoice) "Mute voice" else "Unmute voice", s.navVoice) {
                s.navVoice = !s.navVoice
            }
        }
    }

    private companion object {
        const val HOST = 0x0E0A1
    }
}
