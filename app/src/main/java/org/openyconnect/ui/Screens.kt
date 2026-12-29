package org.openyconnect.ui

import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.openyconnect.Bike
import org.openyconnect.protocol.Navi
import org.openyconnect.protocol.NaviState
import org.openyconnect.protocol.parseNumber
import org.openyconnect.protocol.FuelLog
import org.openyconnect.protocol.OdoCal
import org.openyconnect.protocol.Pairing
import kotlinx.coroutines.launch
import org.openyconnect.protocol.Trip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Callbacks into the activity (Android APIs the screens shouldn't touch directly). */
class Actions(
    val scanQr: () -> Unit, val saveQr: (String) -> Unit, val connect: () -> Unit, val stop: () -> Unit,
    val pickApps: () -> Unit, val copyLog: () -> Unit, val shareLog: () -> Unit, val notifAccess: () -> Boolean,
    val pickWallpaper: () -> Unit, val backup: (full: Boolean) -> Unit, val restore: () -> Unit,
)

@Composable
fun Screen(title: String, trailing: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) = run {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold))
            trailing()
        }
        content()
        Spacer(Modifier.height(24.dp + LocalBottomInset.current))
    }
}

/**
 * [Screen] for long lists: only the rows on screen are composed and drawn. A plain scrolling Column keeps every
 * item (and its render nodes) alive, which cost ~30 ms of render thread per frame while the Trips tab moved.
 */
@Composable
fun LazyScreen(title: String, trailing: @Composable () -> Unit = {}, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item(key = "title") {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold))
                trailing()
            }
        }
        content()
        item(key = "end") { Spacer(Modifier.height(24.dp + LocalBottomInset.current)) }
    }
}

@Composable
private fun Pair2(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = gap), horizontalArrangement = Arrangement.spacedBy(gap)) {
        a(Modifier.weight(1f)); b(Modifier.weight(1f))
    }
}

@Composable
fun Stat(label: String, value: String, unit: String = "", modifier: Modifier = Modifier) {
    Column(modifier) {
        Label(label)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MaterialTheme.typography.headlineSmall)
            if (unit.isNotEmpty()) Text(" $unit", Modifier.padding(bottom = 3.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- Ride

@Composable
fun RideScreen(s: Settings, acts: Actions, onPair: () -> Unit) {
    val u = s.units
    var edit by remember { mutableStateOf(false) }
    var layout by remember {
        var l = Widgets.decode(s.widgets)
        // Existing layouts get the Connect / Stop widget once, right under the gauge; removing it later sticks.
        if (!s.linkAdded) {
            s.linkAdded = true
            if (l.none { it.id == "link" }) { l = l.toMutableList().apply { add(minOf(1, size), WidgetCfg("link", true)) }; s.widgets = Widgets.encode(l) }
        }
        mutableStateOf(l)
    }
    fun save(l: List<WidgetCfg>) { layout = l; s.widgets = Widgets.encode(l) }
    var adding by remember { mutableStateOf(false) }
    var coloring by remember { mutableStateOf<WidgetCfg?>(null) }
    BackHandler(edit) { edit = false }

    // Shift light buzz: once each time the shift point is crossed.
    val ctx = LocalContext.current
    // Derived, so the screen root recomposes only when these flip, not on every telemetry update.
    val atShift by remember { derivedStateOf { Bike.t.rpm >= s.shiftRpm } }
    LaunchedEffect(atShift) {
        if (atShift && s.shiftBuzz && Bike.model.gears) ctx.getSystemService(VibratorManager::class.java).defaultVibrator
            .vibrate(VibrationEffect.createWaveform(longArrayOf(0, 60, 50, 60), -1))
    }
    // ECU gear needs throttle + speed; hold the last real gear while coasting, N when stopped.
    val gearMem = remember { arrayOf("N") } // plain memory, not state: updated while composing
    val lastGear by remember { derivedStateOf {
        val t = Bike.t
        t.gear.let { g -> if (t.kmh == 0) gearMem[0] = "N" else if (g != "–") gearMem[0] = g }
        gearMem[0]
    } }

    // Sideways: the gauge stays put on the left, everything else scrolls beside it. Editing keeps the single column.
    if (landscape() && !edit) return Cockpit(layout, s, acts, u, lastGear.takeIf { Bike.model.gears }) {
        Row(Modifier.fillMaxWidth().padding(bottom = gap), verticalAlignment = Alignment.CenterVertically) {
            Text(bikeTitle(s), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton({ edit = true }) { Icon(Icons.Rounded.Edit, "Edit dashboard", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            StatusPill(Bike.status)
        }
        if (s.qr.isEmpty()) PairPanel(onPair) else GpsWarning(Modifier.fillMaxWidth().padding(bottom = gap))
        if (layout.isEmpty()) EmptyState(Icons.Rounded.Dashboard, "Empty dashboard", "Tap the pencil, then Add, to put widgets back.")
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(bikeTitle(s), Modifier.weight(1f), style = Wordmark, color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (edit) {
                TextButton({ adding = true }) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(4.dp)); Text("Add") }
                Button({ edit = false }) { Text("Done") }
            } else {
                IconButton({ edit = true }) { Icon(Icons.Rounded.Edit, "Edit dashboard", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                StatusPill(Bike.status)
            }
        }
        if (s.qr.isEmpty() && !edit) PairPanel(onPair)
        if (!edit && s.qr.isNotEmpty()) GpsWarning(Modifier.fillMaxWidth().padding(bottom = 12.dp))
        if (edit) Text("Move, resize, recolor or remove widgets. Changes save as you go.",
            Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Widgets.rows(layout).forEachIndexed { i, row ->
            Row(Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else gap), horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (w in row) {
                    val idx = layout.indexOf(w)
                    Column((if (w.wide) Modifier.fillMaxWidth() else Modifier.weight(1f)).reveal(idx)) {
                        Accent(w.color) { RideWidget(w, s, acts, u, lastGear.takeIf { Bike.model.gears }, Modifier.fillMaxWidth()) }
                        if (edit) EditBar(
                            canUp = idx > 0, canDown = idx < layout.lastIndex,
                            canResize = Widgets.catalog[w.id]!!.second,
                            onUp = { save(layout.toMutableList().apply { add(idx - 1, removeAt(idx)) }) },
                            onDown = { save(layout.toMutableList().apply { add(idx + 1, removeAt(idx)) }) },
                            onResize = { save(layout.map { if (it === w) it.copy(wide = !it.wide) else it }) },
                            onColor = { coloring = w },
                            onRemove = { save(layout - w) },
                        )
                    }
                }
                if (row.size == 1 && !row[0].wide) Spacer(Modifier.weight(1f))
            }
        }
        if (layout.isEmpty()) EmptyState(Icons.Rounded.Dashboard, "Empty dashboard", "Tap Add to put widgets back.")
        if (edit) TextButton({ save(Widgets.default) }, Modifier.align(Alignment.CenterHorizontally).padding(top = gap)) { Text("Reset to default layout") }
        Spacer(Modifier.height(24.dp + LocalBottomInset.current))
    }

    if (adding) AddWidgetDialog(layout.map { it.id }.toSet(), { adding = false }) { id ->
        save(layout + WidgetCfg(id, !Widgets.catalog[id]!!.second)); adding = false
    }
    coloring?.let { w ->
        ColorPickerDialog(if (w.color != 0) Color(w.color) else MaterialTheme.colorScheme.primary, allowDefault = true, onDismiss = { coloring = null }) { c ->
            save(layout.map { if (it === w) it.copy(color = c?.toArgb() ?: 0) else it }); coloring = null
        }
    }
}

@Composable
fun landscape() = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

@Composable
private fun PairPanel(onPair: () -> Unit) = Panel(Modifier.fillMaxWidth().padding(bottom = 12.dp), onClick = onPair) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.QrCodeScanner, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Pair your bike", style = MaterialTheme.typography.titleMedium)
            Text("Scan the QR code on the Y-Connect module", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Rounded.ChevronRight, null)
    }
}

/** The ride history is missing or incomplete: says so instead of looking like a fresh install. */
@Composable
private fun RidesProblem() {
    val ctx = LocalContext.current
    Panel(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(if (Bike.ridesUnread) "Your rides couldn't be read" else "Your ride history was damaged", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        Text(if (Bike.ridesUnread) "Close the app fully and open it again. Backups are paused until the rides can be read."
            else "The damaged file is kept on this phone, and older automatic backups won't be deleted. Restore a backup in Settings to get your rides back.",
            Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!Bike.ridesUnread) TextButton({ Bike.acceptLoss(ctx) }, Modifier.align(Alignment.End)) { Text("Continue without them") }
    }
}

/** Two halves like a motorcycle's display: speed, rpm and the ride on the left, the other widgets on the right. A large gauge gets the left to itself. */
@Composable
private fun Cockpit(widgets: List<WidgetCfg>, s: Settings, acts: Actions, u: Units, gear: String?, header: @Composable ColumnScope.() -> Unit) {
    val gauge = widgets.firstOrNull { it.id == "gauge" }
    val large = LocalStyle.current.gaugeStyle == "large"
    val left = if (large) listOfNotNull(gauge) else widgets.filter { it.id in setOf("gauge", "link", "trip") }.sortedBy { it.id != "gauge" }
    Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
        if (gauge != null && large) BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(bottom = 8.dp + LocalBottomInset.current), contentAlignment = Alignment.Center) {
            // The dial is 1.25 times as wide as high (plus the panel's 12 dp edges): fit whichever side runs out first.
            val w = minOf(maxWidth, (maxHeight - 24.dp) * 1.25f + 24.dp)
            Accent(gauge.color) { RideWidget(gauge, s, acts, u, gear, Modifier.width(w)) }
        }
        else if (left.isNotEmpty()) Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(gap)) {
            for (w in left) Accent(w.color) { RideWidget(w.copy(wide = true), s, acts, u, gear, Modifier.fillMaxWidth()) }
            Spacer(Modifier.height(LocalBottomInset.current))
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            header()
            Widgets.rows(widgets - left.toSet()).forEachIndexed { i, row ->
                Row(Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else gap), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (w in row) Box(Modifier.weight(1f)) { Accent(w.color) { RideWidget(w, s, acts, u, gear, Modifier.fillMaxWidth()) } }
                    if (row.size == 1 && !row[0].wide) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(8.dp + LocalBottomInset.current))
        }
    }
}

/** The dashboard for a car's screen: a fixed set that fits without scrolling. */
@Composable
fun CarCockpit(s: Settings) {
    val none = remember { Actions({}, {}, {}, {}, {}, {}, {}, { false }, {}, {}, {}) }
    val widgets = remember { listOf(WidgetCfg("gauge", true)) + listOf("coolant", "battery", "economy", "fuel").map { WidgetCfg(it, false) } + WidgetCfg("trip", true) }
    val gear = Bike.t.gear.takeIf { Bike.model.gears }
    Cockpit(widgets, s, none, s.units, gear) { Row(Modifier.padding(bottom = gap)) { StatusPill(Bike.status) } }
}

/** Gives one widget its own accent without touching the rest of the theme. */
@Composable
private fun Accent(color: Int, content: @Composable () -> Unit) {
    if (color == 0) return content()
    val c = Color(color)
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(primary = c, onPrimary = onColor(c)), typography = MaterialTheme.typography, content = content)
}

@Composable
private fun EditBar(canUp: Boolean, canDown: Boolean, canResize: Boolean, onUp: () -> Unit, onDown: () -> Unit,
                    onResize: () -> Unit, onColor: () -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
        horizontalArrangement = Arrangement.SpaceEvenly) {
        @Composable fun B(icon: ImageVector, desc: String, enabled: Boolean = true, onClick: () -> Unit) =
            IconButton(onClick, Modifier.size(36.dp), enabled = enabled) { Icon(icon, desc, Modifier.size(18.dp)) }
        B(Icons.Rounded.KeyboardArrowUp, "Move up", canUp, onUp)
        B(Icons.Rounded.KeyboardArrowDown, "Move down", canDown, onDown)
        if (canResize) B(Icons.Rounded.OpenInFull, "Toggle width", onClick = onResize)
        B(Icons.Rounded.Palette, "Color", onClick = onColor)
        B(Icons.Rounded.Close, "Remove", onClick = onRemove)
    }
}

@Composable
private fun AddWidgetDialog(present: Set<String>, onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    val missing = Widgets.catalog.filterKeys { it !in present }
    AlertDialog(onDismissRequest = onDismiss, confirmButton = { TextButton(onDismiss) { Text("Close") } },
        title = { Text("Add widget") },
        text = {
            if (missing.isEmpty()) Text("Every widget is already on the dashboard.")
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                missing.forEach { (id, v) ->
                    Row(Modifier.fillMaxWidth().clip(tileShape).clickable { onAdd(id) }.padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AddCircleOutline, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp)); Text(v.first)
                    }
                }
            }
        })
}

@Composable
private fun RideWidget(w: WidgetCfg, s: Settings, a: Actions, u: Units, gear: String?, modifier: Modifier) {
    val t = Bike.t
    val style = LocalStyle.current
    // "--" until the bike has sent engine data: a zero would read as a real value.
    fun live(v: String) = if (t.fresh) v else "--"
    fun pos(v: Double?) = Dial.frac(w.id, v.takeIf { t.fresh })
    when (w.id) {
        "gauge" -> Panel(modifier, padding = 12.dp) {
            val speed = "%.0f".format(u.speed(t.kmh.toDouble()))
            val max = style.gaugeMax
            when (style.gaugeStyle) {
                "bar" -> {
                    ShiftBar(t.rpm, max, s.shiftRpm)
                    Spacer(Modifier.height(12.dp))
                    BigReadout(speed, u.speedLabel, t.rpm, gear)
                }
                "digital" -> BigReadout(speed, u.speedLabel, t.rpm, gear)
                "arc" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    TachGauge(t.rpm, max, s.shiftRpm, Modifier.width(150.dp), numbers = false) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("%,d".format(t.rpm), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                            Label("rpm")
                        }
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Bottom) {
                        RollingNumber(speed, MaterialTheme.typography.displayLarge.copy(fontSize = 64.sp, lineHeight = 64.sp))
                        Text(" ${u.speedLabel}", Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    gear?.let { GearBadge(it) }
                }
                else -> TachGauge(t.rpm, max, s.shiftRpm, Modifier.fillMaxWidth(), bottom = { gear?.let { GearBadge(it) } }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        RollingNumber(speed, MaterialTheme.typography.displayLarge.copy(fontSize = 88.sp, lineHeight = 88.sp))
                        Label(u.speedLabel)
                        Spacer(Modifier.height(6.dp))
                        Text("%,d rpm".format(t.rpm), style = MaterialTheme.typography.titleMedium.copy(fontFamily = MaterialTheme.typography.headlineSmall.fontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        "coolant" -> {
            val c = t.coolant ?: 0
            DialMetric(Icons.Rounded.Thermostat, "Coolant", live("${u.temp(c)}"), u.tempLabel, pos(t.coolant?.toDouble()), modifier,
                accent = when { c >= 110 -> style.danger; c >= 104 -> style.warn; else -> null })
        }
        "intake" -> DialMetric(Icons.Rounded.Air, "Intake temp", live("${u.temp(t.intake ?: 0)}"), u.tempLabel, pos(t.intake?.toDouble()), modifier)
        "battery" -> DialMetric(Icons.Rounded.BatteryChargingFull, "Battery", live("%.1f".format(t.volts)), "V", pos(t.volts), modifier)
        "throttle" -> DialMetric(Icons.Rounded.Speed, "Throttle", live("%.0f".format(Bike.model.throttle(t.throttlePct))), "%", pos(Bike.model.throttle(t.throttlePct)), modifier)
        "fuel" -> DialMetric(Icons.Rounded.LocalGasStation, "Fuel flow", live("%.2f".format(if (t.engineOn) t.fuelLph else 0.0)), "L/h", pos(if (t.engineOn) t.fuelLph else 0.0), modifier)
        "economy" -> DialMetric(Icons.Rounded.Eco, "Economy now", t.kmPerL?.let { "%.0f".format(u.econ(it)) } ?: "--", u.econLabel, pos(t.kmPerL), modifier)
        // ECU reports 100 % load with the engine off.
        "load" -> DialMetric(Icons.Rounded.Insights, "Engine load", live("%.0f".format(if (t.engineOn) t.loadPct else 0.0)), "%", pos(if (t.engineOn) t.loadPct else 0.0), modifier)
        "ignition" -> DialMetric(Icons.Rounded.Bolt, "Ignition", live("${if (t.engineOn) t.ignDeg else 0}"), "° BTDC", pos(if (t.engineOn) t.ignDeg.toDouble() else null), modifier)
        "map" -> DialMetric(Icons.Rounded.Compress, "Intake pressure", live("%.0f".format(t.mapKpa)), "kPa", pos(t.mapKpa), modifier)
        "fuelleft" -> {
            val left = remember(s.fills, s.tankL, Bike.trips, Bike.current) { Bike.fuelLeft(s.fills, s.tankL.toDouble()) }
            val trips = Bike.trips.filter { it.fuelMl > 1 }
            val l = trips.sumOf { it.fuelMl } / 1000
            val range = left?.let { lf -> if (l > 0) lf * trips.sumOf { it.distanceKm } / l else null }
            DialMetric(Icons.Rounded.LocalGasStation, if (range != null) "Fuel left · ~${fmt(u.dist(range), 0)} ${u.distLabel}" else "Fuel left",
                fmt(left, 1), "L", left?.let { (it / s.tankL).toFloat().coerceIn(0f, 1f) }, modifier, accent = if (left != null && left < s.lowFuelL) LocalStyle.current.warn else null)
        }
        "weather" -> {
            val w = Bike.weather
            // Same icon families as the dash (Weather.icon); "--" until the first reading of this connection.
            val icon = when (w?.icon) {
                0, 48 -> Icons.Rounded.WbSunny; 1, 2, 49, 50, 22 -> Icons.Rounded.Cloud; 6, 14 -> Icons.Rounded.Thunderstorm
                3, 13, 16, 17 -> Icons.Rounded.WaterDrop; 4, 7, 18, 19, 20, 21 -> Icons.Rounded.AcUnit; 8, 11 -> Icons.Rounded.Dehaze
                else -> Icons.Rounded.WbSunny
            }
            Metric(icon, if (w == null) "Weather" else "${Bike.weatherPlace.ifEmpty { "Here" }} · ${w.rainPct}% · ${w.windMs} m/s", w?.tempC?.toString() ?: "--", "°C", modifier)
        }
        "clock" -> {
            val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(1000) } }
            Metric(Icons.Rounded.Schedule, "Time", SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)), "", modifier)
        }
        "trip" -> {
            val trip = Bike.current
            Panel(modifier) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Route, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp)); Label("This ride")
                }
                Spacer(Modifier.height(12.dp))
                Row {
                    Stat("Distance", "%.2f".format(u.dist(trip?.distanceKm ?: 0.0)), u.distLabel, Modifier.weight(1f))
                    Stat("Time", duration(trip?.engineS ?: 0.0), "", Modifier.weight(1f))
                    Stat("Avg", "%.0f".format(u.econ(trip?.kmPerL) ?: 0.0), u.econLabel, Modifier.weight(1f))
                }
            }
        }
        "odometer" -> {
            val odo = Bike.ecuOdo()?.let { OdoCal.shown(it, OdoCal.parse(s.odoCal)) }
            Metric(Icons.Rounded.Route, "Odometer", odo?.let { "%,.1f".format(u.dist(it)) } ?: "--", u.distLabel, modifier)
        }
        "parking" -> ParkingCard(modifier)
        "oil" -> ServiceCard(s, modifier, limit = 3)
        "phone" -> PhoneCard(modifier)
        "link" -> {
            val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            val paired = Pairing.parseQr(s.qr) != null
            // The header pill already names the state; this says what to do about it.
            val title = when { !paired -> "No bike paired"; !Bike.running -> "Disconnected"; Bike.status == "Connected" -> "Live"; else -> "Looking for your bike" }
            val hint = when { !paired -> "Scan the QR code first"; !Bike.running -> "Tap Connect to start"; Bike.status == "Connected" -> "Receiving engine data"
                Bike.status == "Bluetooth off" -> "Turn Bluetooth on"; Bike.status == "Paused" -> "Paused from the notification"; else -> "Switch the ignition on" }
            val button: @Composable (Modifier) -> Unit = { m ->
                if (!Bike.running) Button({ haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm); a.connect() }, m, enabled = paired) {
                    Icon(Icons.Rounded.Bluetooth, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Connect")
                } else FilledTonalButton({ haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Reject); a.stop() }, m) {
                    Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop")
                }
            }
            val text: @Composable (Modifier) -> Unit = { m ->
                Column(m) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Panel(modifier, padding = 14.dp) {
                if (w.wide) Row(verticalAlignment = Alignment.CenterVertically) { text(Modifier.weight(1f)); Spacer(Modifier.width(12.dp)); button(Modifier) }
                else { text(Modifier); Spacer(Modifier.height(10.dp)); button(Modifier.fillMaxWidth()) }
            }
        }
        "navi" -> {
            val ctx = LocalContext.current
            val st = NaviState.step
            Panel(modifier, onClick = { ctx.startActivity(android.content.Intent(ctx, org.openyconnect.NaviActivity::class.java)) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Navigation, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp)); Label(if (org.openyconnect.GNav.guiding) "Navigating" else "Navigate")
                }
                Spacer(Modifier.height(8.dp))
                if (st != null) {
                    Text(if (st.meters < 1000) "${st.meters} m" else "%.1f km".format(st.meters / 1000.0), style = MaterialTheme.typography.titleLarge)
                    Text(st.instruction, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Text(org.openyconnect.GNav.destination ?: "Where to?", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        "lastride" -> Bike.trips.firstOrNull()?.let { trip ->
            var open by remember { mutableStateOf(false) }
            Column(modifier) {
                Row(Modifier.padding(start = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Flag, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp)); Label("Last ride")
                }
                TripCard(trip, u) { open = true }
            }
            if (open) TripSheet(trip, rememberInsights(Bike.trips), u) { open = false }
        } ?: Metric(Icons.Rounded.Flag, "Last ride", "-", "", modifier)
    }
}

/** Speed left, gear + rpm right: the bar and digital gauge layouts. */
@Composable
private fun BigReadout(speed: String, unit: String, rpm: Int, gear: String?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            RollingNumber(speed, MaterialTheme.typography.displayLarge.copy(fontSize = 96.sp, lineHeight = 96.sp))
            Label(unit)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (gear != null) { GearBadge(gear); Spacer(Modifier.height(8.dp)) }
            Text("%,d".format(rpm), style = MaterialTheme.typography.headlineSmall)
            Label("rpm")
        }
    }
}

@Composable
private fun GearBadge(gear: String) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(LocalStyle.current.radius * 0.66f)
    Box(Modifier.size(52.dp).clip(shape).background(c.primary.copy(alpha = 0.14f)).border(1.5.dp, c.primary, shape), contentAlignment = Alignment.Center) {
        // Gear change pops in with a little overshoot.
        androidx.compose.animation.AnimatedContent(gear, transitionSpec = {
            (androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.5f), initialScale = 0.6f) +
                androidx.compose.animation.fadeIn()) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(80))
        }, label = "gear") { g -> Text(g, style = MaterialTheme.typography.headlineLarge, color = c.primary) }
    }
}

/** Title, one-sentence takeaway, then the chart. */
@Composable
private fun UsagePanel(icon: ImageVector, title: String, big: String, says: String, chart: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    Panel(Modifier.fillMaxWidth().padding(top = gap)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp), tint = c.primary); Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(big, style = MaterialTheme.typography.headlineMedium, color = c.primary)
            Spacer(Modifier.width(12.dp))
            Text(says, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(16.dp))
        chart()
    }
}

@Composable
private fun AxisEnds(from: String, to: String, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(from, style = MaterialTheme.typography.labelMedium, color = c)
        Box(Modifier.weight(1f).padding(horizontal = 8.dp).height(1.dp).background(c.copy(alpha = 0.3f)))
        Text("$to →", style = MaterialTheme.typography.labelMedium, color = c)
    }
}

@Composable
private fun EngineStartsPanel(starts: List<Long>, units: Units) {
    val pct = org.openyconnect.protocol.Usage.warmestPct(starts) ?: return
    val used = org.openyconnect.protocol.Usage.used(starts)
    UsagePanel(Icons.Rounded.Thermostat, "Engine warmth when you start", "$pct%",
        "of your %,d starts were with the engine at its warmest, usually a restart soon after riding.".format(starts.sum())) {
        val total = starts.sum()
        // Blue to orange, cool to warm.
        val colors = used.indices.map { androidx.compose.ui.graphics.lerp(Color(0xFF4C8DFF), Color(0xFFFF7A3D), if (used.size > 1) it / (used.size - 1f) else 1f) }
        val temps = org.openyconnect.protocol.Usage.startLabels(starts, Bike.model.startTemps, units::temp)
        ColumnChart(used, temps ?: used.map { "%.0f%%".format(it * 100.0 / total) }, colors)
        Spacer(Modifier.height(10.dp))
        AxisEnds("Cooler engine", "Warmer engine")
        Spacer(Modifier.height(8.dp))
        Text("Top: number of starts, only the first after switching the ignition on. Bottom: " +
            if (temps != null) "rough engine temperature, ${units.tempLabel}." else "share of all starts.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SpeedPanel(speeds: org.openyconnect.protocol.Usage.Speeds, units: Units) {
    val usage = org.openyconnect.protocol.Usage
    UsagePanel(Icons.Rounded.Speed, "How fast you ride", "${speeds.below40Pct}%",
        "of your riding time is below %.0f %s.".format(units.speed(40.0), units.speedLabel)) {
        ColumnChart(speeds.bandS, usage.speedLabels(units::speed), SPEED_COLORS, top = usage::shortTime)
        Spacer(Modifier.height(8.dp))
        Text("Top: time spent. Bottom: ${units.speedLabel}. Counted by the ${vehicleWord().lowercase()} since new, updated when it connects. Standing still after starting the engine: ${usage.shortTime(speeds.stoppedS)}.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** From the app's own rides, so in real distances. */
@Composable
private fun RideLengthPanel(units: Units) {
    val c = MaterialTheme.colorScheme
    val rides = Bike.trips
    val groups = remember(rides, units.distLabel) { org.openyconnect.protocol.Usage.byDistance(rides.map { units.dist(it.distanceKm) }) }
    if (rides.isEmpty()) return Panel(Modifier.fillMaxWidth().padding(top = gap)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Route, null, Modifier.size(20.dp), tint = c.primary); Spacer(Modifier.width(8.dp))
            Text("How long your rides are", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(6.dp))
        Text("Fills in as the app records your rides.", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
    }
    UsagePanel(Icons.Rounded.Route, "How long your rides are", fmt(rides.sumOf { units.dist(it.distanceKm) } / rides.size, 1),
        "${units.distLabel} on average, over ${rides.size} recorded ${if (rides.size == 1) "ride" else "rides"}.") {
        ColumnChart(groups.map { it.toLong() }, org.openyconnect.protocol.Usage.DISTANCE_LABELS, groups.map { c.primary })
        Spacer(Modifier.height(8.dp))
        Text("Top: number of rides. Bottom: ${units.distLabel} per ride.", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
    }
}

/** Nickname if set, else the model the ECU reports (F197), else the app name before first connect. */
fun bikeTitle(s: Settings): String = s.bikeName.ifBlank { modelName() }

/** "Scooter" or "Bike", for titles. */
fun vehicleWord() = if (Bike.model.gears) "Bike" else "Scooter"

fun modelName() = if (Bike.modelCode == null) "OpenYConnect" else Bike.model.name

// ---------------------------------------------------------------- Trips

private val dayFmt = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())

@Composable
fun TripsScreen(s: Settings) {
    val trips = Bike.trips
    val u = s.units
    var open by remember { mutableStateOf<Trip?>(null) }
    var monthly by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val days = remember(trips, monthly) {
        trips.sortedByDescending { it.start }.groupBy {
            val d = java.time.Instant.ofEpochMilli(it.start).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            if (monthly) d.withDayOfMonth(1) else d
        }.values.toList()
    }
    val insights = rememberInsights(trips)
    LazyScreen("Trips") {
        if (Bike.ridesDamaged || Bike.ridesUnread) item(key = "problem") { RidesProblem() }
        if (trips.isNotEmpty()) item(key = "mode") {
            Column {
                Segmented(listOf("day" to "Daily", "month" to "Monthly"), if (monthly) "month" else "day") { monthly = it == "month" }
                Spacer(Modifier.height(gap))
            }
        }
        if (trips.isNotEmpty()) item(key = "totals") {
            val km = trips.sumOf { it.distanceKm }; val fuel = trips.sumOf { it.fuelMl } / 1000
            Panel(Modifier.fillMaxWidth()) {
                Row {
                    Stat("Distance", "%,.1f".format(u.dist(km)), u.distLabel, Modifier.weight(1f))
                    Stat("Rides", "${trips.size}", "", Modifier.weight(0.7f))
                    Stat("Riding", duration(trips.sumOf { it.engineS }), "", Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                Row {
                    Stat("Fuel", fmt(fuel, 2), "L", Modifier.weight(1f))
                    Stat("Average", fmt(u.econ(if (fuel > 0) km / fuel else null), 1), u.econLabel, Modifier.weight(0.7f))
                    Stat("Top speed", "%.0f".format(u.speed(trips.maxOf { it.maxKmh }.toDouble())), u.speedLabel, Modifier.weight(1f))
                }
            }
        }
        insights?.takeIf { it.knownKm > 0 }?.let { item(key = "insights") { InsightsPanel(it, trips, u, Modifier.padding(top = gap)) } }
        item(key = "recording") { RecordingPanel(u, noRides = trips.isEmpty()) }
        // One card per day: the day's totals and all its routes on one map, then each ride as a row.
        itemsIndexed(days, key = { _, day -> (if (monthly) "m" else "d") + day.first().start }) { i, day ->
            Column {
                Spacer(Modifier.height(gap))
                Box(Modifier.reveal(i)) { DayCard(day, u, monthly) { open = it } }
            }
        }
    }
    open?.let { trip -> TripSheet(trip, insights, u) { open = null } }
}

/** Live ride + the empty state. Its own scope: Bike.current changes every second while riding, the rest of the tab doesn't. */
@Composable
private fun RecordingPanel(u: Units, noRides: Boolean) {
    val cur = Bike.current
    if (cur != null) Panel(Modifier.fillMaxWidth().padding(top = gap)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(LocalStyle.current.danger))
            Spacer(Modifier.width(8.dp)); Label("Recording", color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.weight(1f))
            Text("%.2f %s  %s".format(u.dist(cur.distanceKm), u.distLabel, duration(cur.engineS)), style = MaterialTheme.typography.titleMedium.copy(fontFamily = MaterialTheme.typography.headlineSmall.fontFamily))
        }
    }
    if (noRides && cur == null)
        EmptyState(Icons.Rounded.Route, "No rides yet", "Rides record on their own while the bike is connected. Each one is saved about 3 minutes after key-off.")
}

private val dateFmt = SimpleDateFormat("EEE d MMM", Locale.getDefault())
private val monthFmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

/** A day's rides (newest first): totals, then a row and a map per ride. A month shows all its routes on one map. */
@Composable
private fun DayCard(rides: List<Trip>, u: Units, monthly: Boolean, onOpen: (Trip) -> Unit) {
    val km = rides.sumOf { it.distanceKm }
    val fuelL = rides.sumOf { it.fuelMl } / 1000
    val routes = remember(rides) { rides.flatMap { it.geo() } }
    var full by remember { mutableStateOf(false) }
    val title = (if (monthly) monthFmt else dateFmt).format(Date(rides.last().start))
    if (full) MapDialog(routes, "$title · %.1f %s".format(u.dist(km), u.distLabel), u) { full = false }
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%.1f".format(u.dist(km)), style = MaterialTheme.typography.headlineMedium)
                    Text(" ${u.distLabel}", Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Label(if (rides.size == 1) "1 ride" else "${rides.size} rides")
        }
        if (monthly && routes.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            RouteSketch(routes, Modifier.fillMaxWidth().height(150.dp), onClick = { full = true })
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Chip(Icons.Rounded.Timer, duration(rides.sumOf { it.engineS }))
            Chip(Icons.Rounded.LocalGasStation, "${fmt(u.econ(if (fuelL > 0.001) km / fuelL else null), 0)} ${u.econLabel}")
            Chip(Icons.Rounded.Speed, "%.0f %s".format(u.speed(rides.maxOf { it.maxKmh }.toDouble()), u.speedLabel))
        }
        Spacer(Modifier.height(6.dp))
        // Newest first, like the day cards. A month lists its days instead of every ride (tap the map for all routes).
        if (monthly) rides.groupBy { dateFmt.format(Date(it.start)) }.forEach { (day, rs) ->
            HorizontalDivider(Modifier.padding(vertical = 2.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(day, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(if (rs.size == 1) "1 ride" else "${rs.size} rides", Modifier.width(68.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("%.1f %s".format(u.dist(rs.sumOf { it.distanceKm }), u.distLabel), Modifier.width(72.dp), style = MaterialTheme.typography.bodyMedium)
            }
        } else rides.forEach { t ->
            HorizontalDivider(Modifier.padding(vertical = 2.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onOpen(t) }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("${timeFmt.format(Date(t.start))}–${timeFmt.format(Date(t.end))}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("%.1f %s".format(u.dist(t.distanceKm), u.distLabel), Modifier.width(72.dp), style = MaterialTheme.typography.bodyMedium)
                Text(duration(t.engineS), Modifier.width(68.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${fmt(u.econ(t.kmPerL), 0)} ${u.econLabel}", Modifier.width(64.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (t.rating > 0) Stars(t.rating, 10.dp)
                Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RideMap(t, u)
        }
    }
}

/** One ride's own route; a tap opens it full screen. */
@Composable
private fun RideMap(t: Trip, u: Units) {
    val geo = remember(t) { t.geo() }
    var full by remember { mutableStateOf(false) }
    if (geo.isEmpty()) return Text("No GPS route for this ride", Modifier.padding(bottom = 10.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    RouteSketch(geo, Modifier.fillMaxWidth().height(130.dp), onClick = { full = true })
    Spacer(Modifier.height(10.dp))
    if (full) MapDialog(geo, "${dayFmt.format(Date(t.start))} · %.1f %s".format(u.dist(t.distanceKm), u.distLabel), u) { full = false }
}

@Composable
private fun TripCard(trip: Trip, u: Units, onClick: () -> Unit) {
    Panel(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(dayFmt.format(Date(trip.start)), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%.1f".format(u.dist(trip.distanceKm)), style = MaterialTheme.typography.headlineMedium)
                    Text(" ${u.distLabel}", Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (trip.trace.size > 2)
                LineChart(trip.trace.map { it[0].toFloat() to it[1].toFloat() }, MaterialTheme.colorScheme.primary,
                    Modifier.width(120.dp).height(44.dp))
        }
        val geo = remember(trip) { trip.geo() }
        if (geo.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            RouteSketch(geo, Modifier.fillMaxWidth().height(120.dp), onClick = onClick)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Chip(Icons.Rounded.Timer, duration(trip.engineS))
            Chip(Icons.Rounded.LocalGasStation, "${fmt(u.econ(trip.kmPerL), 0)} ${u.econLabel}")
            Chip(Icons.Rounded.Speed, "%.0f %s".format(u.speed(trip.maxKmh.toDouble()), u.speedLabel))
            if (trip.rating > 0) { Spacer(Modifier.weight(1f)); Stars(trip.rating, 14.dp) }
        }
    }
}

@Composable
private fun Chip(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripSheet(shown: Trip, insights: org.openyconnect.protocol.Insights.Report?, u: Units, onClose: () -> Unit) {
    val ctx = LocalContext.current
    // Rating replaces the trip in Bike.trips; follow the live copy.
    val trip = Bike.trips.firstOrNull { it.start == shown.start } ?: shown
    var confirm by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(dayFmt.format(Date(trip.start)), style = MaterialTheme.typography.titleLarge)
            Text("Ended ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(trip.end))}, ${duration((trip.end - trip.start) / 1000.0)} total",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Stars(trip.rating, 28.dp) { Bike.rateTrip(ctx, trip, it) }
            var full by remember { mutableStateOf(false) }
            Spacer(Modifier.height(14.dp))
            val geo = remember(trip) { trip.geo() }
            if (geo.isNotEmpty()) {
                RouteSketch(geo, Modifier.fillMaxWidth().height(240.dp), onClick = { full = true })
                if (full) MapDialog(geo, dayFmt.format(Date(trip.start)), u) { full = false }
                if (trip.routeIncomplete) Text("Parts of the route are missing: GPS was off or had no signal.", Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Text("No GPS track for this ride (recorded before GPS logging, or without a location fix).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (trip.events.isNotEmpty()) EventLegend(trip.events.map { it[1] }, Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(18.dp))
            Row {
                Stat("Distance", "%.2f".format(u.dist(trip.distanceKm)), u.distLabel, Modifier.weight(1f))
                Stat("Engine on", duration(trip.engineS), "", Modifier.weight(1f))
                Stat("Moving", duration(trip.movingS), "", Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Row {
                Stat("Fuel", fmt(trip.fuelMl, 0), "mL", Modifier.weight(1f))
                Stat("Economy", fmt(u.econ(trip.kmPerL), 1), u.econLabel, Modifier.weight(1f))
                Stat("Avg speed", "%.0f".format(u.speed(trip.avgKmh)), u.speedLabel, Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Row {
                Stat("Top speed", "%.0f".format(u.speed(trip.maxKmh.toDouble())), u.speedLabel, Modifier.weight(1f))
                Stat("Max rpm", "%,d".format(trip.maxRpm), "", Modifier.weight(1f))
                Stat("Max coolant", "${u.temp(trip.maxCoolant)}", u.tempLabel, Modifier.weight(1f))
            }
            RideInsights(insights, trip, Modifier.padding(top = 20.dp))
            if (trip.trace.size > 2) {
                val c = MaterialTheme.colorScheme; val st = LocalStyle.current
                // Name, unit, column, colour, decimals, bottom of the chart, conversion.
                @Composable fun chart(name: String, unit: String, col: Int, color: Color, digits: Int = 0, yMin: Float = 0f, conv: (Float) -> Float = { it }) {
                    val pts = remember(trip, u) { trip.series(col).map { (x, y) -> x to conv(y) } }
                    if (pts.size < 3) return
                    Spacer(Modifier.height(20.dp))
                    Row { Label(name + ", " + unit, Modifier.weight(1f)); Text("%.${digits}f to %.${digits}f".format(pts.minOf { it.second }, pts.maxOf { it.second }),
                        style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant) }
                    Spacer(Modifier.height(8.dp))
                    LineChart(pts, color, Modifier.fillMaxWidth().height(120.dp), yMin = yMin)
                }
                chart("Speed", u.speedLabel, Trip.SPEED, c.primary) { u.speed(it.toDouble()).toFloat() }
                chart("Throttle", "%", Trip.THROTTLE, SPEED_COLORS[2]) { Bike.model.throttle(it.toDouble()).toFloat() }
                chart("Engine speed", "rpm", Trip.RPM, st.warn)
                chart("Engine load", "%", Trip.LOAD, c.primary)
                chart("Fuel flow", "L/h", Trip.FUEL, SPEED_COLORS[2], digits = 1)
                chart("Coolant", u.tempLabel, Trip.COOLANT, st.danger) { u.temp(it.toInt()).toFloat() }
                chart("Intake temp", u.tempLabel, Trip.INTAKE, st.warn) { u.temp(it.toInt()).toFloat() }
                chart("Battery", "V", Trip.VOLTS, c.primary, digits = 1, yMin = 10f)
            }
            Spacer(Modifier.height(20.dp))
            OutlinedButton(onClick = { confirm = true }, Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Delete, null); Spacer(Modifier.width(8.dp)); Text("Delete ride")
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Delete this ride?") }, text = { Text("It is removed from trips and fuel history. The fuel it used still counts in the tank estimate. This can't be undone.") },
        confirmButton = { TextButton({ Bike.deleteTrip(ctx, trip); confirm = false; onClose() }) { Text("Delete") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Keep") } })
}

// ---------------------------------------------------------------- Fuel

@Composable
fun FuelScreen(s: Settings) {
    val t = Bike.t
    val u = s.units
    val trips = Bike.trips.filter { it.fuelMl > 1 }
    val km = trips.sumOf { it.distanceKm }; val liters = trips.sumOf { it.fuelMl } / 1000
    val avg = if (liters > 0) km / liters else null
    val ctx = LocalContext.current
    val currency = remember(s.currency) { currencyFor(ctx, s.currency) }
    val cur = currency.symbol
    var pickCurrency by remember { mutableStateOf(false) }
    if (pickCurrency) CurrencySheet(s.currency, { s.currency = it; pickCurrency = false }) { pickCurrency = false }
    LazyScreen("Fuel") {
        item {
            TankPanel(s, avg, cur)
        }
        item {
            Panel(Modifier.fillMaxWidth().padding(top = gap)) {
                Label("Right now")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%.2f".format(if (t.engineOn) t.fuelLph else 0.0), style = MaterialTheme.typography.displayMedium)
                    Text(" L/h", Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        Text("%.0f".format(u.econ(t.kmPerL) ?: 0.0), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                        Label("${u.econLabel} instant")
                    }
                }
                val ride = Bike.current
                HorizontalDivider(Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row {
                    Stat("This ride", "%.0f".format(ride?.fuelMl ?: 0.0), "mL", Modifier.weight(1f))
                    Stat("Average", "%.1f".format(u.econ(ride?.kmPerL) ?: 0.0), u.econLabel, Modifier.weight(1f))
                    if (s.fuelPrice > 0) Stat("Cost", "$cur%.2f".format((ride?.fuelMl ?: 0.0) / 1000 * s.fuelPrice), "", Modifier.weight(1f))
                }
            }
        }
        item {
            Pair2(
                { Metric(Icons.Rounded.Eco, "Lifetime avg", fmt(u.econ(avg), 1), u.econLabel, it) },
                { Metric(Icons.Rounded.Route, "Full-tank range", fmt(avg?.let { a -> u.dist(a * s.tankL) }, 0), u.distLabel, it) },
            )
        }
        item {
            Pair2(
                { Metric(Icons.Rounded.WaterDrop, "Fuel used", fmt(liters, 2), "L", it) },
                { Metric(Icons.Rounded.Payments, "Spent", if (s.fuelPrice > 0) "$cur${fmt(liters * s.fuelPrice, 0)}" else "-", "", it) },
            )
        }
        item {
            if (trips.isNotEmpty()) FuelHistory(trips, u, Modifier.fillMaxWidth().padding(top = gap))
        }
        item {
            if (trips.size >= 2) {
                val last = trips.take(12).reversed()
                Panel(Modifier.fillMaxWidth().padding(top = gap)) {
                    Label("Economy per ride, ${u.econLabel}")
                    Spacer(Modifier.height(12.dp))
                    Bars(last.map { (u.econ(it.kmPerL) ?: 0.0).toFloat() }, last.map { fmt(u.econ(it.kmPerL), 0) },
                        MaterialTheme.colorScheme.primary, Modifier.fillMaxWidth().height(150.dp), highlight = last.lastIndex)
                }
            }
        }
        item {
            val f701 = Bike.ecu[0xF701]; val f702 = Bike.ecu[0xF702]
            if (f701 != null && f702 != null) {
                val ml = u(f701, 0, 4) / 100.0; val dkm = u(f702, 0, 4) / 10.0
                Panel(Modifier.fillMaxWidth().padding(top = gap)) {
                    Label("ECU trip counter (previous ride)")
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Stat("Fuel", fmt(ml, 1), "mL", Modifier.weight(1f))
                        Stat("Distance", fmt(u.dist(dkm), 1), u.distLabel, Modifier.weight(1f))
                        Stat("Economy", fmt(u.econ(if (ml > 0) dkm / (ml / 1000) else null), 1), u.econLabel, Modifier.weight(1f))
                    }
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth().padding(top = gap)) {
                Label("Your numbers")
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().clip(tileShape).clickable { pickCurrency = true }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Payments, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Currency", style = MaterialTheme.typography.titleSmall)
                        Text("$cur  ${currency.currencyCode}, ${currency.displayName}" + if (s.currency.isEmpty()) " (automatic)" else "",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Rounded.ChevronRight, null)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    NumberField("Price per litre ($cur)", s.fuelPrice, Modifier.weight(1f)) { s.fuelPrice = it }
                    NumberField("Tank size (L)", s.tankL, Modifier.weight(1f)) { s.tankL = it }
                }
                Spacer(Modifier.height(10.dp))
                NumberField("Warn when fuel left is below (L, 0 = off)", s.lowFuelL, Modifier.fillMaxWidth()) { s.lowFuelL = it }
            }
        }
        item {
            Text("Fuel is measured from the ECU's injection data and matches its own trip counter exactly. The absolute scale (0.01 mL) is derived, so treat economy as close, not certified.",
                Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Fuel left (last full tank ± fills − measured burn), range, the fill-up button and the pump log. */
@Composable
private fun TankPanel(s: Settings, avgKmL: Double?, cur: String) {
    val u = s.units
    val fills = remember(s.fills) { FuelLog.parse(s.fills) }
    val left = Bike.fuelLeft(s.fills, s.tankL.toDouble())
    val pumpEcon = remember(fills) { FuelLog.economy(fills) }
    var adding by remember { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth()) {
        Label("Tank")
        Spacer(Modifier.height(8.dp))
        if (left == null) {
            Text("The bike can't measure its tank. Log a full tank once and the app tracks what's left from the fuel the engine uses.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val low = left < s.lowFuelL
            Row(verticalAlignment = Alignment.Bottom) {
                Text("%.1f".format(left), style = MaterialTheme.typography.displayMedium, color = if (low) LocalStyle.current.warn else MaterialTheme.colorScheme.onSurface)
                Text(" of ${fmt(s.tankL.toDouble(), if (s.tankL % 1f == 0f) 0 else 1)} L", Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                avgKmL?.let { a ->
                    Column(horizontalAlignment = Alignment.End) {
                        Text("~${fmt(u.dist(left * a), 0)}", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                        Label("${u.distLabel} left")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator({ (left / s.tankL).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                color = if (low) LocalStyle.current.warn else MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
        }
        Spacer(Modifier.height(12.dp))
        FilledTonalButton({ adding = true }, Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.LocalGasStation, null); Spacer(Modifier.width(8.dp)); Text("Filled up")
        }
        if (fills.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            fills.asReversed().take(8).forEach { f ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(dateFmt.format(Date(f.time)) + "  " + timeFmt.format(Date(f.time)), style = MaterialTheme.typography.bodyMedium)
                        Text(listOfNotNull(
                            if (f.full) "Full" + (if (f.liters > 0) ", %.2f L".format(f.liters) else "") else "%.2f L".format(f.liters),
                            f.cost.takeIf { it > 0 }?.let { "$cur%.0f".format(it) },
                            f.odo?.let { "%,.1f km".format(it) },
                            pumpEcon[f.time]?.let { "${fmt(u.econ(it), 1)} ${u.econLabel} since last full" },
                        ).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ s.fills = FuelLog.encode(fills - f) }) { Icon(Icons.Rounded.Close, "Delete fill-up", Modifier.size(18.dp)) }
                }
            }
        }
    }
    if (adding) FillDialog(s, cur) { adding = false }
}

@Composable
private fun FillDialog(s: Settings, cur: String, onClose: () -> Unit) {
    val pts = OdoCal.parse(s.odoCal)
    val ecu = Bike.ecuOdo()
    val guess = ecu?.let { OdoCal.shown(it, pts) }
    var full by remember { mutableStateOf(true) }
    var liters by remember { mutableStateOf(0f) }
    var cost by remember { mutableStateOf(0f) }
    var odo by remember { mutableStateOf(0f) }
    AlertDialog(onDismissRequest = onClose, title = { Text("Filled up") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Filled to the top", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(full, { full = it })
                }
                NumberField(if (full) "Litres pumped (optional)" else "Litres added", liters, Modifier.fillMaxWidth()) { liters = it }
                NumberField("Amount paid ($cur, optional)", cost, Modifier.fillMaxWidth()) { cost = it }
                NumberField("Odometer on the dash (km, optional)", odo, Modifier.fillMaxWidth()) { odo = it }
                if (guess != null) Text("App's estimate: %,.1f km".format(guess), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!full && liters <= 0 && s.fuelPrice <= 0) Text("Enter the litres, or set a price per litre below to work them out from the amount.",
                    style = MaterialTheme.typography.bodySmall, color = LocalStyle.current.warn)
            }
        },
        confirmButton = {
            TextButton({
                // Work out whichever of litres / cost is missing from the price; keep the price current when both are known.
                val price = s.fuelPrice
                val l = if (liters > 0) liters.toDouble() else if (cost > 0 && price > 0) cost.toDouble() / price else 0.0
                val c = if (cost > 0) cost.toDouble() else if (l > 0 && price > 0) l * price else 0.0
                if (!full && l <= 0) return@TextButton
                if (liters > 0 && cost > 0) s.fuelPrice = cost / liters
                // A typed dash reading also calibrates the odometer (same as Bike → Match the bike's odometer).
                if (odo > 0 && ecu != null) s.odoCal = OdoCal.encode(pts + (ecu to odo.toDouble()))
                s.fills = FuelLog.encode(FuelLog.parse(s.fills) + FuelLog.Fill(System.currentTimeMillis(), l, full, c, odo.takeIf { it > 0 }?.toDouble()))
                onClose()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } })
}

@Composable
internal fun NumberField(label: String, value: Float, modifier: Modifier, onChange: (Float) -> Unit) {
    var text by remember { mutableStateOf(if (value == 0f) "" else value.toString().removeSuffix(".0")) }
    // Unparseable counts as empty and turns the field red (it used to keep the last valid prefix, so "1,5" saved 1).
    OutlinedTextField(text, { v -> text = v; onChange(parseNumber(v)?.toFloat() ?: 0f) },
        modifier, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
        isError = text.isNotBlank() && parseNumber(text) == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), shape = tileShape)
}

private fun u(d: ByteArray, o: Int, n: Int) = if (o + n > d.size) 0L else (0 until n).fold(0L) { a, i -> (a shl 8) or (d[o + i].toLong() and 0xFF) }

// ---------------------------------------------------------------- Bike

@Composable
fun BikeScreen(s: Settings) {
    val e = Bike.ecu
    val units = s.units
    if (e.isEmpty()) {
        Screen(vehicleWord()) {
            EmptyState(Icons.Rounded.TwoWheeler, "No ECU data yet", "Connect once and the bike sends its identity and lifetime records. They stay here offline.")
        }
        return
    }
    LazyScreen(vehicleWord()) {
        item {
            val model = e[0xF197]?.let { String(it, Charsets.US_ASCII).trim() }
            Panel(Modifier.fillMaxWidth()) {
                Text(bikeTitle(s), style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold))
                Text("Model code ${model ?: "-"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                Info("VIN", e[0xF190]?.let { String(it, Charsets.US_ASCII).trim() } ?: "-")
                Info("ECU software", e[0xF194]?.joinToString(" ") { "%02X".format(it) } ?: "-")
                Info("Y-Connect unit", Pairing.parseQr(s.qr)?.ccuId ?: "-")
            }
        }
        item {
            val odo = Bike.ecuOdo()?.let { OdoCal.shown(it, OdoCal.parse(s.odoCal)) }
            Pair2(
                { Metric(Icons.Rounded.Route, "Odometer", odo?.let { "%,.0f".format(units.dist(it)) } ?: "-", units.distLabel, it) },
                { Metric(Icons.Rounded.Timer, "ECU hours", e[0xF1A1]?.let { fmt(u(it, 0, 4) / 3600.0, 0) } ?: "-", "h", it) },
            )
        }
        item {
            Pair2(
                { Metric(Icons.Rounded.Key, "Key-on count", e[0xF1A2]?.let { "%,d".format(u(it, 0, 2)) } ?: "-", "", it) },
                { Metric(Icons.Rounded.Warning, "Since warning lamp", e[0xF421]?.let { "${u(it, 0, 2)}" } ?: "-", "", it) },
            )
        }
        item {
            ServiceCard(s, Modifier.fillMaxWidth().padding(top = gap))
        }
        item {
            OdoMatch(s)
        }
        item {
            e[0xFF65]?.let { d -> EngineStartsPanel((0 until 12).map { u(d, 32 + it * 2, 2) }, units) }
        }
        if (Bike.model.speedBands) item {
            val d = e[0xFF67]
            remember(d) { d?.let(org.openyconnect.protocol.Usage::speeds) }?.let { SpeedPanel(it, units) }
        }
        item {
            RideLengthPanel(units)
        }
        item {
            Text("${e.size} ECU records stored on this phone.", Modifier.padding(top = 12.dp, start = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Lets the rider match the app's odometer to the dash, and corrects the drift once two readings exist. */
@Composable
private fun OdoMatch(s: Settings) {
    val ecu = Bike.ecuOdo() ?: return
    val pts = OdoCal.parse(s.odoCal)
    val rate = OdoCal.rate(pts)
    val shown = OdoCal.shown(ecu, pts)
    var entering by remember { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth().padding(top = gap)) {
        Label("Match the bike's odometer")
        Spacer(Modifier.height(6.dp))
        Text(when {
            pts.isEmpty() -> "The dash keeps its own odometer and counts at a slightly different rate than the ECU. Enter what your dash shows to match it."
            rate != null -> "In sync. The dash counts %.2f%% %s than the ECU, and the app corrects for it.".format(kotlin.math.abs(rate - 1) * 100, if (rate > 1) "more" else "less")
            pts.size >= 2 -> "Matched. Enter the dash reading again after %.0f km more riding to correct the drift.".format(OdoCal.MIN_SPAN_KM - (ecu - pts.first().first))
            else -> "Matched by offset. After %.0f km or more, enter the dash reading again and the app will correct the drift.".format(OdoCal.MIN_SPAN_KM)
        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text("ECU %,.1f km, shown %,.1f km".format(ecu, shown), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ entering = true }, Modifier.weight(1f)) { Text("Enter dash reading") }
            if (pts.isNotEmpty()) OutlinedButton({ s.odoCal = "" }) { Text("Reset") }
        }
    }
    if (entering) {
        var text by remember { mutableStateOf("%.1f".format(shown)) }
        AlertDialog(onDismissRequest = { entering = false }, title = { Text("Dash odometer") },
            text = {
                Column {
                    Text("Type exactly what the bike's display shows now (bike on, after the app connected).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(text, { text = it }, singleLine = true, suffix = { Text("km") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), shape = tileShape)
                }
            },
            confirmButton = { TextButton({
                parseNumber(text)?.let { dash -> s.odoCal = OdoCal.encode(pts + (ecu to dash)) }
                entering = false
            }) { Text("Save") } },
            dismissButton = { TextButton({ entering = false }) { Text("Cancel") } })
    }
}

@Composable
private fun Info(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(k, Modifier.width(120.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(v, Modifier.spoiler(), style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
    }
}

// ---------------------------------------------------------------- Settings

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(s: Settings, a: Actions) {
    var customizing by rememberSaveableBool()
    if (customizing) {
        BackHandler { customizing = false }
        CustomizeScreen(s, a) { customizing = false }
        return
    }
    LazyScreen("Settings") {
        item {
            Section("Bike")
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                val ccu = Pairing.parseQr(s.qr)?.ccuId
                val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (ccu != null) "Paired with " else "Not paired", style = MaterialTheme.typography.titleMedium)
                        if (ccu != null) Text(ccu, Modifier.spoiler(), style = MaterialTheme.typography.titleMedium)
                    }
                    StatusPill(Bike.status)
                }
                var name by remember { mutableStateOf(s.bikeName) }
                OutlinedTextField(name, { name = it.take(24); s.bikeName = name.trim() }, Modifier.fillMaxWidth().padding(top = 10.dp),
                    label = { Text("Bike name") }, placeholder = { Text(modelName()) }, singleLine = true, shape = tileShape,
                    supportingText = { Text("Shown as the dashboard title. Leave empty to use the model name.") })
                // Live state line: the buttons' effect shows here immediately.
                Text(when {
                    !Bike.running -> "Stopped. The app won't connect until you tap Connect."
                    Bike.status == "Bluetooth off" -> "Bluetooth is off. It connects on its own once Bluetooth is on."
                    Bike.status == "Connected" -> "Connected and receiving data."
                    Bike.status.startsWith("Searching") -> "Searching for the Y-Connect module nearby."
                    else -> "Waiting for the bike. Switch the ignition on."
                }, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm); a.connect() },
                        Modifier.weight(1f), enabled = !Bike.running && ccu != null) {
                        // Only while on screen: hidden tabs stay composed, and a spinner there redraws the app 120 times a second.
                        if (Bike.running && Bike.status != "Connected" && LocalTabShown.current) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else Icon(if (Bike.status == "Connected") Icons.Rounded.BluetoothConnected else Icons.Rounded.Bluetooth, null)
                        Spacer(Modifier.width(6.dp))
                        Text(when { !Bike.running -> "Connect"; Bike.status == "Connected" -> "Connected"; else -> "Connecting" })
                    }
                    FilledTonalButton({ haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Reject); a.stop() },
                        Modifier.weight(1f), enabled = Bike.running) {
                        Icon(Icons.Rounded.Stop, null); Spacer(Modifier.width(6.dp)); Text("Stop")
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(a.scanQr, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.QrCodeScanner, null); Spacer(Modifier.width(6.dp)); Text("Scan QR code") }
                var manual by remember { mutableStateOf(false) }
                TextButton({ manual = !manual }) { Text(if (manual) "Hide code entry" else "Enter code by hand") }
                AnimatedVisibility(manual) {
                    var code by remember { mutableStateOf(s.qr) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(code, { code = it }, Modifier.weight(1f).spoiler(editable = true), label = { Text("QR code text (24 characters)") },
                            enabled = Privacy.shown, singleLine = true, shape = tileShape, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton({ a.saveQr(code) }) { Text("Save") }
                    }
                }
            }
        }
        item {
            Section("Appearance")
        }
        item {
            Panel(Modifier.fillMaxWidth()) { ThemeModeRow(s) }
        }
        item {
            Spacer(Modifier.height(12.dp))
        }
        item {
            Panel(Modifier.fillMaxWidth(), onClick = { customizing = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Brush, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Customize appearance", style = MaterialTheme.typography.titleSmall)
                        Text("Accent, panel style, background, corners, navigation bar", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Rounded.ChevronRight, null)
                }
            }
        }
        item {
            Section("Ride")
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                val gears = Bike.model.gears
                Label(if (gears) "Shift light" else "RPM red zone")
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%,d".format(s.shiftRpm), style = MaterialTheme.typography.headlineMedium)
                    Text(" rpm", Modifier.padding(bottom = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(if (gears) "The tach turns amber 1,500 rpm before this and flashes red at it." else "The dial turns amber 1,500 rpm before this and red at it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(s.shiftRpm.toFloat(), { s.shiftRpm = (it / 250).toInt() * 250 }, valueRange = 6000f..11500f, steps = 21)
                if (gears) ToggleRow(Icons.Rounded.Vibration, "Vibrate at shift point", "Short double buzz each time", s.shiftBuzz) { s.shiftBuzz = it }
                Spacer(Modifier.height(8.dp))
                ToggleRow(Icons.Rounded.LightMode, "Keep screen on", "While the app is open", s.keepOn) { s.keepOn = it }
                Spacer(Modifier.height(8.dp))
                ToggleRow(Icons.Rounded.Vibration, "Mark possible bumps", "Uses the phone's motion sensor while the engine runs. Experimental: it can miss some and mark wrong ones.", s.findBumps) { s.findBumps = it }
                Spacer(Modifier.height(12.dp))
                Label("Open on")
                Spacer(Modifier.height(6.dp))
                Segmented(listOf("RIDE" to "Ride", "TRIPS" to "Trips", "FUEL" to "Fuel", "BIKE" to "Bike"), s.startTab) { s.startTab = it }
            }
        }
        item {
            Section("Units")
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Label("Speed and distance"); Spacer(Modifier.height(6.dp))
                Segmented(listOf("kmh" to "km/h, km", "mph" to "mph, mi"), s.speedUnit) { s.speedUnit = it }
                Spacer(Modifier.height(12.dp)); Label("Temperature"); Spacer(Modifier.height(6.dp))
                Segmented(listOf("c" to "°C", "f" to "°F"), s.tempUnit) { s.tempUnit = it }
                Spacer(Modifier.height(12.dp)); Label("Economy"); Spacer(Modifier.height(6.dp))
                Segmented(listOf("kml" to "km/L", "l100" to "L/100km", "mpg" to "mpg (US)"), s.econUnit) { s.econUnit = it }
            }
        }
        item {
            Section("Notifications")
        }
        item {
            Panel(Modifier.fillMaxWidth(), onClick = a.pickApps) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Notifications, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Apps that reach the dash", style = MaterialTheme.typography.titleSmall)
                        Text(if (s.appCount == 0) "None selected" else "${s.appCount} selected" + (if (!a.notifAccess()) ", access not granted" else "") +
                            if (Bike.model.dashText) "" else ". This dash shows an icon only, no names or text.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Rounded.ChevronRight, null)
                }
            }
        }
        item {
            Section("Navigation")
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Text("Map", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                Segmented(listOf("auto" to "Auto", "google" to "Google", "osm" to "OpenStreetMap"), s.mapEngine) { s.mapEngine = it }
                Text("Auto uses Google when an API key is set, otherwise OpenStreetMap.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }
        }
        item {
            if (s.mapEngine != "osm") { Spacer(Modifier.height(gap)); NaviKeyPanel(s) }
        }
        item {
            Panel(Modifier.fillMaxWidth().padding(top = gap)) {
                val dashText = Bike.model.dashText
                if (dashText) ToggleRow(Icons.Rounded.Navigation, "Navigation from Google Maps", "Shows the next turn and distance on the dash while Maps is guiding",
                    s.naviMaps) { s.naviMaps = it }
                ToggleRow(Icons.Rounded.DarkMode, "Driving mode", "Maps show only roads, route and names on pure black, saves battery",
                    s.navAmoled) { s.navAmoled = it }
                ToggleRow(Icons.Rounded.WbSunny, if (dashText) "Weather on the dash" else "Weather", (if (dashText) "" else "For the Weather widget. ") + "Temperature, rain chance and wind for where you are, from Open-Meteo (position rounded to ~1 km)",
                    s.weather) { s.weather = it; if (!it) org.openyconnect.protocol.Weather.now = null }
                if (dashText) ToggleRow(Icons.Rounded.Sms, "Reply when I cut a call", "Cutting a call from the bike texts \"${org.openyconnect.AutoReply.DEFAULT_MSG}\" to that caller, saved contacts only (needs SMS permission)",
                    s.autoReply) { s.autoReply = it }
            }
        }
        item {
            Section("Permissions")
        }
        item {
            PermsCard(Modifier.fillMaxWidth())
        }
        item {
            Section("Backup and restore")
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Text("Full backup has rides, ECU records, wallpaper, every setting and the bike pairing (QR code and passkey), so keep that file private. Settings backup skips pairing and data.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ a.backup(true) }, Modifier.weight(1f)) { Icon(Icons.Rounded.Backup, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Full") }
                    FilledTonalButton({ a.backup(false) }, Modifier.weight(1f)) { Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Settings") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(a.restore, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Restore, null); Spacer(Modifier.width(6.dp)); Text("Restore from file") }
                AutoBackupRow()
            }
        }
        item {
            Section("Diagnostics")
        }
        item {
            Diagnostics(a)
        }
        item {
            Text("OpenYConnect 0.11. Independent open-source project, not made or endorsed by Yamaha.",
                Modifier.padding(top = 20.dp, start = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun rememberSaveableBool() = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

@Composable
fun Section(title: String) =
    Text(title, Modifier.padding(top = 22.dp, bottom = 10.dp, start = 4.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary)

/** Material 3 segmented buttons over (value, label) pairs. */
@Composable
fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (v, label) ->
            SegmentedButton(v == selected, { onSelect(v) }, SegmentedButtonDefaults.itemShape(i, options.size),
                icon = {}) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

@Composable
fun ToggleRow(icon: ImageVector, title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, set)
    }
}

@Composable
private fun RawLogPanel() {
    val ctx = LocalContext.current
    val raw = remember { org.openyconnect.RawLog.of(ctx) }
    val motion = remember { org.openyconnect.MotionLog.store(ctx) }
    var on by remember { mutableStateOf(org.openyconnect.RawLog.enabled(ctx)) }
    var confirm by remember { mutableStateOf(false) }
    // Refreshed every 2 s while the screen is open, so a tester sees it growing.
    var info by remember { mutableStateOf(0 to 0L) }
    val shown = LocalTabShown.current
    LaunchedEffect(shown) { while (shown) { info = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { raw.count() to raw.size() + motion.size() }; delay(2000) } }
    Panel(Modifier.fillMaxWidth()) {
        ToggleRow(Icons.Rounded.Storage, "Record raw bike data", "Every packet the bike sends and the phone's motion sensor while the engine runs, for testing. Includes your VIN. About 20 MB per hour.", on) {
            on = it; org.openyconnect.RawLog.enable(ctx, it)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${info.first} recordings, %.1f MB".format(info.second / 1e6), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ confirm = true }, enabled = info.first > 0) { Text("Delete") }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Delete raw recordings?") },
        text = { Text("Rides and settings stay. This can't be undone.") },
        confirmButton = { TextButton({ raw.clear(); motion.clear(); info = 0 to 0L; confirm = false }) { Text("Delete") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Keep") } })
}

@Composable
private fun AutoBackupRow() {
    val ctx = LocalContext.current
    val v = org.openyconnect.AutoBackup.version
    val folder = remember(v) { org.openyconnect.AutoBackup.folder(ctx) }
    val last = remember(v) { org.openyconnect.AutoBackup.last(ctx) }
    val error = remember(v) { org.openyconnect.AutoBackup.error(ctx) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) org.openyconnect.AutoBackup.enable(ctx, uri)
    }
    Spacer(Modifier.height(8.dp))
    ToggleRow(Icons.Rounded.Backup, "Weekly automatic backup", "Full backup to a folder you pick, newest 4 kept. Holds your passkey and ride locations: use a private folder.", folder != null) {
        if (it) pick.launch(null) else org.openyconnect.AutoBackup.disable(ctx)
    }
    if (folder != null) Text(
        when {
            error != null -> "Last backup failed: $error. Turn this off and on to pick the folder again."
            last > 0 -> "Last backup: " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(Date(last))
            else -> "Backing up"
        }, style = MaterialTheme.typography.bodySmall, color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Diagnostics(a: Actions) {
    RawLogPanel()
    Spacer(Modifier.height(12.dp))
    var showLive by remember { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth().animateContentSize()) {
        Row(Modifier.fillMaxWidth().clickable { showLive = !showLive }, verticalAlignment = Alignment.CenterVertically) {
            Text("Decoded values", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Icon(if (showLive) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
        }
        if (showLive) {
            Spacer(Modifier.height(8.dp))
            // Twice a second is plenty to read, and only while this is open on screen.
            val shown = LocalTabShown.current
            val values by produceState(Bike.decoded(), shown) { while (shown) { value = Bike.decoded(); delay(500) } }
            if (values.isEmpty()) Text("Nothing received yet.", style = MaterialTheme.typography.bodySmall)
            values.entries.sortedBy { it.key }.forEach { (k, v) ->
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(v, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Panel(Modifier.fillMaxWidth()) {
        var showLog by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().clickable { showLog = !showLog }, verticalAlignment = Alignment.CenterVertically) {
            Text("Connection log", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Icon(if (showLog) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
        }
        // The live tail re-renders on every log line, so it only exists while expanded (the log itself is always kept).
        if (showLog) {
            Spacer(Modifier.height(8.dp))
            val tail = remember(Bike.logTick) { Bike.log.takeLast(6_000).toString().substringAfter('\n') }
            val scroll = rememberScrollState()
            LaunchedEffect(tail) { scroll.scrollTo(scroll.maxValue) }
            Box(Modifier.fillMaxWidth().height(220.dp).clip(tileShape).background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
                .verticalScroll(scroll).padding(10.dp)) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(tail.ifEmpty { "Nothing logged yet." }, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.horizontalScroll(rememberScrollState()))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(a.copyLog, Modifier.weight(1f)) { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy") }
            FilledTonalButton(a.shareLog, Modifier.weight(1f)) { Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Save & share") }
        }
    }
}

/** Google navigation: the user's own API key (never shipped in the app) and the way into the navigation screen. */
@Composable
private fun NaviKeyPanel(s: Settings) {
    val ctx = LocalContext.current
    var key by remember { mutableStateOf(s.navKey) }
    var saved by remember { mutableStateOf(s.navKey) }
    Panel(Modifier.fillMaxWidth()) {
        Text("Google turn-by-turn on the dash, with the next two turns and distance and time to go. Needs your own Google Maps Platform key with the Navigation SDK enabled (1,000 free destinations a month). Without a key the map and navigation use OpenStreetMap.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(key, { key = it.trim() }, Modifier.weight(1f).spoiler(editable = true), label = { Text("Google API key") },
                enabled = Privacy.shown, singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password))
        }
        Spacer(Modifier.height(10.dp))
        if (saved.isNotEmpty() && org.openyconnect.GNav.needsRestart(ctx)) {
            // The SDK takes its key once per process.
            FilledTonalButton({
                ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
                Runtime.getRuntime().exit(0)
            }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.RestartAlt, null); Spacer(Modifier.width(6.dp)); Text("Restart app to use the new key") }
        } else Button({ s.navKey = key; saved = key }, Modifier.fillMaxWidth(), enabled = key != saved) {
            Icon(Icons.Rounded.Save, null); Spacer(Modifier.width(6.dp)); Text("Save key")
        }
    }
}
