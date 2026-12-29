package org.openyconnect.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** Dial scales of the dashboard tiles, in the units the bike reports (whatever unit is displayed). */
object Dial {
    private val scales = mapOf(
        "coolant" to 20.0..130.0, "intake" to 0.0..80.0, "battery" to 10.0..16.0, "throttle" to 0.0..100.0,
        "fuel" to 0.0..6.0, "economy" to 0.0..80.0, "load" to 0.0..100.0, "ignition" to -10.0..50.0, "map" to 20.0..110.0,
    )

    /** Pointer position 0-1; null without a reading or for a tile that has no scale. */
    fun frac(id: String, v: Double?): Float? {
        val s = scales[id] ?: return null
        return v?.let { ((it - s.start) / (s.endInclusive - s.start)).toFloat().coerceIn(0f, 1f) }
    }
}

/** Value tile: a small ring dial holding the icon, the number beside it. [frac] null = empty ring. Plain [Metric] when dials are off in Customize. */
@Composable
fun DialMetric(icon: ImageVector, label: String, value: String, unit: String, frac: Float?, modifier: Modifier = Modifier, accent: Color? = null) {
    if (!LocalStyle.current.tileDials) return Metric(icon, label, value, unit, modifier, accent)
    val c = MaterialTheme.colorScheme
    Panel(modifier, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
                Ring(frac, accent ?: c.primary, Modifier.fillMaxSize())
                Icon(icon, null, Modifier.size(22.dp), tint = accent ?: if (frac != null) c.primary else c.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row {
                    Text(value, Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineSmall, color = accent ?: c.onSurface, maxLines = 1)
                    if (unit.isNotEmpty()) Text(" $unit", Modifier.alignByBaseline(), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Ring(frac: Float?, color: Color, modifier: Modifier) {
    val animate = LocalStyle.current.animations
    // Read only while drawing, so a moving value redraws without recomposing.
    val pos = animateFloatAsState(frac ?: 0f, if (animate) spring(dampingRatio = 0.9f, stiffness = 200f) else snap(), label = "dial")
    val ink = MaterialTheme.colorScheme.onSurface
    Canvas(modifier) {
        val w = 5.dp.toPx()
        val r = size.minDimension / 2 - w
        val at = Offset(center.x - r, center.y - r); val box = Size(r * 2, r * 2)
        val start = 135f; val sweep = 270f
        drawArc(ink.copy(alpha = 0.10f), start, sweep, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
        if (frac == null) return@Canvas
        drawArc(color.copy(alpha = 0.18f), start, sweep * pos.value, false, at, box, style = Stroke(w * 2, cap = StrokeCap.Round)) // glow
        drawArc(color, start, sweep * pos.value, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
        val a = Math.toRadians((start + sweep * pos.value).toDouble())
        drawCircle(Color.White, w * 0.34f, Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat()))
    }
}
