package org.openyconnect

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openyconnect.protocol.MapLinks

/** One search result: category icon, name, type · rating · open now, address, distance. */
@Composable
internal fun PlaceRow(p: MapLinks.Place, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(cs.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(kindIcon(p.kind), null, Modifier.size(20.dp), tint = cs.primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val info = androidx.compose.ui.text.buildAnnotatedString {
                val parts = mutableListOf<() -> Unit>()
                if (p.kind.isNotEmpty()) parts += { append(p.kind) }
                if (p.ratings > 0) parts += { append("★ %.1f (%s)".format(p.rating, compact(p.ratings))) }
                p.openNow?.let { open -> parts += {
                    withStyle(androidx.compose.ui.text.SpanStyle(color = if (open) cs.primary else cs.error)) { append(if (open) "Open" else "Closed") }
                } }
                parts.forEachIndexed { i, f -> if (i > 0) append(" · "); f() }
            }
            if (info.isNotEmpty()) Text(info, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.address.isNotEmpty()) Text(p.address, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (p.meters >= 0) {
            Spacer(Modifier.width(8.dp))
            Text(if (p.meters < 1000) "${p.meters} m" else "%.1f km".format(p.meters / 1000.0), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
    }
}

private fun compact(n: Int) = if (n >= 1000) "%.1fk".format(n / 1000.0).replace(".0k", "k") else "$n"

internal fun kindIcon(kind: String): androidx.compose.ui.graphics.vector.ImageVector {
    val k = kind.lowercase()
    return when {
        listOf("restaurant", "cafe", "café", "food", "bakery", "hotel").any { it in k } -> Icons.Rounded.Restaurant
        listOf("market", "store", "shop", "mall").any { it in k } -> Icons.Rounded.ShoppingBag
        listOf("gas", "fuel", "petrol").any { it in k } -> Icons.Rounded.LocalGasStation
        listOf("hospital", "clinic", "pharmacy", "medical").any { it in k } -> Icons.Rounded.LocalHospital
        listOf("school", "college", "university").any { it in k } -> Icons.Rounded.School
        listOf("temple", "church", "mosque", "worship").any { it in k } -> Icons.Rounded.Place
        listOf("park", "garden").any { it in k } -> Icons.Rounded.Park
        listOf("station", "bus", "metro", "airport").any { it in k } -> Icons.Rounded.DirectionsTransit
        else -> Icons.Rounded.Place
    }
}


/** Map compass among the other map buttons: the needle follows the map's rotation, a tap squares the map to north. */
@Composable
internal fun CompassButton(bearing: Float, onClick: () -> Unit) =
    FilledTonalIconButton(onClick, Modifier.size(48.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Icon(Icons.Rounded.Explore, "Compass", Modifier.graphicsLayer { rotationZ = -bearing - 45f }, tint = if (bearing != 0f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
