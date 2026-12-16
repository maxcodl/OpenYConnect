package org.openyconnect.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Whether identifying values (VIN, unit ID, QR text, API key) are shown. Hidden on every launch. */
object Privacy {
    var shown by mutableStateOf(false)
}

/**
 * Telegram-style spoiler: the content is blurred beyond reading and covered by shimmering specks.
 * Tap it to show every private value; tap a plain value again to hide them (editable fields stay editable, and
 * everything hides again when you leave the tab). The shimmer only runs while hidden and on screen.
 */
@Composable
fun Modifier.spoiler(editable: Boolean = false): Modifier {
    val hidden = !Privacy.shown
    val color = LocalContentColor.current
    val moving = LocalTabShown.current
    LaunchedEffect(moving) { if (!moving) Privacy.shown = false }
    val tap = if (hidden || !editable) Modifier.clickable(null, null) { Privacy.shown = !Privacy.shown } else Modifier
    if (!hidden) return this.then(tap)
    // ~4 steps a second (each one redraws the whole window, nav blur included), read only while drawing: a smooth 120 fps animation here keeps the whole screen redrawing.
    val step = produceState(0, moving) { while (moving) { delay(220); value = (value + 1) % 12 } }
    return this
        .then(tap)
        .clearAndSetSemantics { contentDescription = "Hidden, tap to show" }
        .drawWithContent {
            drawContent()
            // About one speck per 24 dp²; positions are a fixed hash, only their brightness moves.
            val d = density
            val n = (size.width * size.height / (24f * d * d)).toInt().coerceIn(6, 160)
            for (i in 0 until n) {
                val x = hash(i * 2) * size.width
                val y = hash(i * 2 + 1) * size.height
                val a = abs(sin(((step.value / 12f + hash(i * 3 + 7)) % 1f) * PI)).toFloat()
                drawCircle(color.copy(alpha = 0.15f + 0.8f * a), radius = (0.7f + 0.5f * hash(i * 5 + 1)) * d, center = Offset(x, y))
            }
        }
        .blur(7.dp)
}

private fun hash(i: Int): Float {
    val v = sin(i * 12.9898 + 78.233) * 43758.5453
    return (v - kotlin.math.floor(v)).toFloat()
}
