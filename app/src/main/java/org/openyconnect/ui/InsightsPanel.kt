package org.openyconnect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.openyconnect.protocol.Insights
import org.openyconnect.protocol.JoltWatch
import org.openyconnect.protocol.Patterns
import org.openyconnect.protocol.Trip
import org.osmdroid.util.GeoPoint
import kotlin.math.abs

/** The last answer and the rides it came from, so opening a tab again doesn't learn everything again. */
private var learned: Pair<List<Trip>, Insights.Report>? = null

/** Learned from [trips] in the background, again whenever they change. */
@Composable
fun rememberInsights(trips: List<Trip>): Insights.Report? =
    produceState(learned?.takeIf { it.first === trips }?.second, trips) {
        value = learned?.takeIf { it.first === trips }?.second
            ?: withContext(Dispatchers.Default) { Insights.report(trips) }.also { learned = trips to it }
    }.value

private val DOING = mapOf(
    Insights.Doing.SPEEDING_UP to ("Speeding up" to SPEED_COLORS[4]), Insights.Doing.STEADY to ("Steady riding" to SPEED_COLORS[2]),
    Insights.Doing.SLOWING to ("Slowing down" to SPEED_COLORS[0]), Insights.Doing.STANDING to ("Standing, engine on" to Color(0xFF8A8F98)))

private fun pct(share: Double) = "${Math.round(share * 100)}%"

/** Fuel by what the scooter was doing: a bar, then each part with its share of fuel and time. */
@Composable
private fun FuelSplit(parts: List<Insights.Part>) {
    val shown = DOING.keys.map { d -> parts.first { it.doing == d } }.filter { it.fuel >= 0.005 }
    Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        shown.forEach { Box(Modifier.weight(it.fuel.toFloat()).fillMaxHeight().background(DOING.getValue(it.doing).second)) }
    }
    Spacer(Modifier.height(8.dp))
    shown.forEach { p ->
        val (name, color) = DOING.getValue(p.doing)
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color)); Spacer(Modifier.width(8.dp))
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(pct(p.fuel) + " of fuel", style = MaterialTheme.typography.bodyMedium)
            Text(pct(p.time) + " of time", Modifier.width(92.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

@Composable
private fun Note(icon: ImageVector, tint: Color, text: String) = Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
    Icon(icon, null, Modifier.size(18.dp), tint = tint); Spacer(Modifier.width(10.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Small(text: String) = Text(text, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** All rides together: where the fuel goes, the thriftiest speed, and whether the scooter is changing. */
@Composable
fun InsightsPanel(r: Insights.Report, trips: List<Trip>, u: Units, modifier: Modifier = Modifier) {
    val parts by produceState<List<Insights.Part>?>(null, trips) { value = withContext(Dispatchers.Default) { Insights.split(trips) } }
    var map by remember { mutableStateOf<List<Leg>?>(null) }
    InsightsCard(r, parts ?: return, u, modifier) {
        // The routes that pass a spot, with the spots as the only marks.
        val marks = r.spots.map { GeoPoint(it.lat, it.lon) to REPEAT_BUMP }
        map = trips.filter { t -> t.events.any { it[1] == JoltWatch.BUMP } }.flatMap { it.geo() }.mapIndexed { i, l -> Leg(l.points, l.runs, if (i == 0) marks else emptyList()) }
    }
    map?.let { MapDialog(it, "Bumps felt on several rides", u) { map = null } }
}

@Composable
fun InsightsCard(r: Insights.Report, parts: List<Insights.Part>, u: Units, modifier: Modifier = Modifier, showSpots: () -> Unit = {}) {
    val c = MaterialTheme.colorScheme; val st = LocalStyle.current
    Panel(modifier.fillMaxWidth()) {
        Text("Insights", style = MaterialTheme.typography.titleMedium)
        r.drifts.forEach { Note(Icons.Rounded.Warning, st.warn, driftText(it, u)) }
        if (r.drifts.isNotEmpty()) Small("Seen on your last 3 rides. A hint, not a diagnosis.")
        Spacer(Modifier.height(14.dp))
        Label("Where your fuel goes"); Spacer(Modifier.height(8.dp))
        FuelSplit(parts)
        r.best?.let { Note(Icons.Rounded.Lightbulb, c.primary, bestText(it, u)) }
        r.styles?.let { StyleList(it, u) }
        if (r.spots.isNotEmpty()) {
            Note(Icons.Rounded.Place, st.danger, if (r.spots.size == 1) "1 place with a bump on several rides: likely a speed breaker or a pothole."
                else "${r.spots.size} places with a bump on several rides: likely speed breakers or potholes.")
            TextButton(showSpots, Modifier.align(Alignment.End)) { Text("Show on map") }
        }
        if (!r.watching) Note(Icons.Rounded.HourglassTop, c.onSurfaceVariant,
            if (r.learnKm > 0) "Learning what's normal for your ${vehicleWord().lowercase()}: %.0f of %.0f %s. After that, lasting changes in fuel use, engine load, coolant or battery show up here.".format(u.dist(r.knownKm), u.dist(Insights.LEARN_KM), u.distLabel)
            else "Learning what's normal for your ${vehicleWord().lowercase()}: a few more rides needed.")
        else if (r.drifts.isEmpty()) Note(Icons.Rounded.CheckCircle, st.good, "No lasting change in fuel use, engine load, coolant or battery.")
        if (r.formulaError != null && r.treesError != null) Small("Two models guess the fuel of rides they haven't seen. Formula: %.1f%% off on average. Boosted trees: %.1f%% off. In use: %s."
            .format(r.formulaError * 100, r.treesError * 100, if (r.byTrees) "the trees" else "the formula"))
        Small("Learned on this phone from %.0f %s of your rides. Nothing is sent anywhere.".format(u.dist(r.knownKm), u.distLabel))
    }
}

/** The kinds of riding the phone found by itself. */
@Composable
private fun StyleList(styles: List<Patterns.Style>, u: Units) {
    Spacer(Modifier.height(16.dp))
    Label("How you ride"); Spacer(Modifier.height(6.dp))
    styles.forEach { s ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (s.standing > 0.5) "Mostly standing" else "Around %.0f %s".format(u.speed(s.kmh), u.speedLabel), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("%.0f %s".format(u.econ(s.kmPerL) ?: 0.0, u.econLabel), style = MaterialTheme.typography.bodyMedium)
            Text(pct(s.time) + " of time", Modifier.width(92.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
    Small("Groups the phone found in your riding by itself, minute by minute. Speeds are averages, stops included.")
}

private fun bestText(b: Insights.Best, u: Units): String {
    fun range(from: Int, to: Int) = "%.0f–%.0f %s".format(u.speed(from.toDouble()), u.speed(to.toDouble()), u.speedLabel)
    fun econ(k: Double) = "%.0f".format(u.econ(k) ?: 0.0)
    val fast = b.fastFrom?.let { f -> b.fastKmPerL?.let { ", against ${econ(it)} at ${range(f, f + 10)}" } }.orEmpty()
    return "Riding steadily at ${range(b.from, b.to)} takes the least fuel: about ${econ(b.kmPerL)} ${u.econLabel}$fast."
}

private fun driftText(d: Insights.Drift, u: Units) = when (d.kind) {
    Insights.Kind.FUEL -> "Using about ${pct(d.now - d.usual)} more fuel than usual for the same kind of riding. Check the tyre pressure, the air filter and whether a brake drags."
    Insights.Kind.LOAD -> "The engine works about ${pct(d.now - d.usual)} harder than usual for the same kind of riding. Check the tyre pressure, the ${if (org.openyconnect.Bike.model.gears) "chain" else "belt"} and whether a brake drags."
    Insights.Kind.COOLANT -> "The engine runs warmer than usual: ${u.temp(d.now.toInt())} instead of ${u.temp(d.usual.toInt())} ${u.tempLabel}. Check the coolant level when the engine is cold."
    Insights.Kind.VOLTS -> "The battery charges at a lower voltage than usual: %.1f instead of %.1f V. Have the battery and charging checked.".format(d.now, d.usual)
}

/** One ride: where its fuel went, and whether it took more than such riding usually does. */
@Composable
fun RideInsights(r: Insights.Report?, trip: Trip, modifier: Modifier = Modifier) {
    val parts = remember(trip) { Insights.split(listOf(trip)) } ?: return
    Column(modifier) {
        Label("Where the fuel went"); Spacer(Modifier.height(8.dp))
        FuelSplit(parts)
        if (r != null) Small(rideText(r, trip.start))
    }
}

fun rideText(r: Insights.Report, start: Long): String {
    val error = r.fuelError ?: return "Comparing this ride with your usual fuel use needs more rides over 1 km."
    val off = r.fuelVsUsual[start] ?: return "Too short to compare with your usual fuel use."
    val basis = " Estimates from your other rides are ${pct(error)} off on average."
    return when {
        abs(off) < 2 * error -> "Fuel use was normal for this kind of riding.$basis"
        off > 0 -> "Took about ${pct(off)} more fuel than this kind of riding usually does. Climbs, headwind, a passenger or low tyre pressure can do that.$basis"
        else -> "Took about ${pct(-off)} less fuel than this kind of riding usually does. Going downhill or a tailwind can do that.$basis"
    }
}
