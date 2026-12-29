package org.openyconnect.ui

import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.cos
import kotlin.math.sin

/** What glass panels see through: the background layer (wallpaper / gradient / glow). */
val LocalBackdrop = staticCompositionLocalOf<Backdrop> { emptyBackdrop() }
/** The sharp (unblurred) background, for glass that also shows live content (the nav). */
val LocalBgBackdrop = staticCompositionLocalOf<Backdrop> { emptyBackdrop() }
/** The background already blurred + saturated once (root coordinates); frosted panels paint their slice. */
val LocalFrostLayer = staticCompositionLocalOf<androidx.compose.ui.graphics.layer.GraphicsLayer?> { null }
/** False on long settings-style pages: their many glass panels use the cheap cached-slice path instead of a live lens each. */
val LocalLiveGlass = staticCompositionLocalOf { true }
/** True only for the tab on screen (hidden tabs stay composed, so their animations must not keep the display busy). */
val LocalTabShown = compositionLocalOf { true } // dynamic: a static local would recompose a whole tab on every switch
/** Extra bottom space so content can scroll clear of the nav bar (it overlays content). */
val LocalBottomInset = staticCompositionLocalOf { 0.dp }

// Shape lock: everything derives from the one user radius. Panels = r, inner tiles = 2/3 r, chips = pill.
val panelShape: Shape @Composable get() = RoundedCornerShape(LocalStyle.current.radius)
val tileShape: Shape @Composable get() = RoundedCornerShape(LocalStyle.current.radius * 0.66f)
val gap: Dp @Composable get() = LocalStyle.current.gap

/**
 * Applies the user's panel material.
 * - solid: tint fill.
 * - frosted: backdrop blur + saturation boost + tint (classic glassmorphism).
 * - liquid: frosted + lens refraction at the edges, optional chromatic dispersion, specular highlight
 *   (Kyant Backdrop; lens needs Android 13+, older phones get frosted).
 */
@Composable
fun Modifier.material(shape: Shape = panelShape, edges: Boolean = true, backdrop: Backdrop = LocalBackdrop.current, lens: Boolean = LocalLiveGlass.current): Modifier {
    val s = LocalStyle.current
    val c = MaterialTheme.colorScheme
    var m = this
    val frostLayer = LocalFrostLayer.current
    if (s.material == "frosted" || (s.glassy && !lens && frostLayer != null)) {
        // Fast path: paint this panel's slice of the cached blurred background. No offscreen layer, no
        // per-frame effect; scrolling only moves the slice. Native elevation shadow instead of a blurred one.
        val pos = remember { mutableStateOf(Offset.Zero) }
        if (s.shadow > 0f) m = m.shadow((14 * s.shadow).dp, shape, clip = false,
            ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.6f))
        m = m.onGloballyPositioned { pos.value = it.positionInRoot() }.clip(shape).drawBehind {
            if (frostLayer != null) { val p = pos.value; translate(-p.x, -p.y) { drawLayer(frostLayer) } }
            drawRect(s.panel)
        }
        if (s.highlight > 0f && edges && s.border == Border.NONE)
            m = m.border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f * s.highlight), Color.Transparent)), shape)
    } else if (s.glassy) {
        val liquid = s.material == "liquid" && lens
        // Native shadow + a clip to the shape: the library's own shadow and unclipped surface fill left a
        // square patch behind large rounded corners.
        if (s.shadow > 0f) m = m.shadow((14 * s.shadow).dp, shape, clip = false,
            ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.6f))
        m = m.clip(shape).drawBackdrop(
            // The cached blurred copy when blur/vibrancy are set (so the Blur slider works), else the sharp one.
            backdrop = backdrop,
            shape = { shape },
            effects = {
                // Lens needs a corner-based shape (it throws otherwise) and can't bend deeper than the corners.
                if (liquid && shape is androidx.compose.foundation.shape.CornerBasedShape)
                    lens(minOf(s.refraction, s.radius * 0.6f).toPx(), s.refractAmount.toPx(), depthEffect = s.depth, chromaticAberration = s.dispersion)
            },
            highlight = if (s.highlight > 0f && edges) {
                { Highlight(width = 1.dp, alpha = s.highlight, style = if (liquid) HighlightStyle.Default() else HighlightStyle.Plain()) }
            } else null,
            onDrawSurface = { drawRect(s.panel) },
        )
    } else {
        // Native elevation shadow: the library's blurred one renders offscreen per panel.
        if (s.shadow > 0f) m = m.shadow((14 * s.shadow).dp, shape, clip = false,
            ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.6f))
        m = m.clip(shape).background(s.panel)
    }
    // Edge-to-edge bars (docked nav) only get a top hairline: side borders would show at the screen edges.
    if (!edges) return if (s.border == Border.NONE) m else m.drawBehind { drawLine(c.outlineVariant, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
    return when (s.border) {
        Border.NONE -> m
        Border.LINE -> m.border(1.dp, c.outlineVariant, shape)
        // Bright top edge fading out: reads as light catching a pane of glass.
        Border.GLASS -> m.border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.06f))), shape)
    }
}

/** Elevated group drawn with the user's panel material. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 18.dp, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    var m = modifier
    if (onClick != null) m = m.pressScale(src)
    m = m.material()
    // Ripple clipped to the panel shape, after the material so the shadow isn't clipped.
    if (onClick != null) m = m.clip(panelShape).clickable(src, androidx.compose.material3.ripple(), onClick = onClick)
    OnPanel { Column(m.padding(padding), content = content) }
}

/**
 * Keeps text readable on any mix: if the panel (tint over the background) comes out light in a dark
 * theme, or dark in a light theme, content colors flip for what's drawn on it.
 */
@Composable
fun OnPanel(content: @Composable () -> Unit) {
    val s = LocalStyle.current
    val c = MaterialTheme.colorScheme
    val lum = s.panel.compositeOver(c.background).luminance()
    val flip = when { !s.light && lum > 0.42f -> true; s.light && lum < 0.25f -> true; else -> false }
    if (!flip) return content()
    val dark = !s.light // theme is dark, panel is light → dark text
    val fg = if (dark) Color(0xFF0E1116) else Color(0xFFF4F6FA)
    val fgDim = if (dark) Color(0xFF3B4250) else Color(0xFFC3C9D6)
    val prim = if (dark) lerp(c.primary, Color.Black, 0.45f) else lerp(c.primary, Color.White, 0.45f)
    MaterialTheme(c.copy(onSurface = fg, onBackground = fg, onSurfaceVariant = fgDim, primary = prim, onPrimary = onColor(prim),
        outline = fgDim.copy(alpha = 0.6f), outlineVariant = fgDim.copy(alpha = 0.3f)), typography = MaterialTheme.typography) {
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides fg, content = content)
    }
}

/**
 * Full-screen backdrop: solid, drifting color glow, custom gradient, or wallpaper.
 * Glass panels don't blur it themselves (that was one full blur per panel per frame, about 35 ms a frame):
 * a hidden second copy carries a single blur + saturation effect, which the GPU caches while the background
 * is unchanged, and every panel just samples its slice of that copy.
 */
@Composable
fun AppBackground(wallpaper: () -> android.graphics.Bitmap?, content: @Composable () -> Unit) {
    val s = LocalStyle.current
    val bg = MaterialTheme.colorScheme.background
    val bmp = if (s.bg == "image") remember(s.wallVer) { wallpaper()?.asImageBitmap() } else null
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val drift = produceState(0.5f, s.animations, s.bg) {
        if (!s.animations || s.bg != "glow") return@produceState
        var t = 0.0
        // 5 fps is imperceptible at this speed and keeps glass re-blurs rare; paused while the app is in the background.
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) { value = ((kotlin.math.sin(t) + 1) / 2).toFloat(); t += 0.035; kotlinx.coroutines.delay(200) }
        }
    }
    val sharp = rememberLayerBackdrop()
    val frosted = rememberLayerBackdrop()
    // Blurring a plain color is a no-op, so the frosted copy only exists over a real picture.
    val frost = s.glassy && s.bg != "solid" && (s.blur > 0.dp || s.vibrancy != 1f)
    Box(Modifier.fillMaxSize().background(bg)) {
        Box(Modifier.fillMaxSize().layerBackdrop(sharp).background(bg)) { Backdrop(s, bmp, drift) }
        if (frost) {
            val blurPx = with(androidx.compose.ui.platform.LocalDensity.current) { s.blur.toPx() }
            // A static background (wallpaper, gradient) is blurred once into a bitmap. HWUI re-runs a RenderEffect
            // every time its node is drawn, so sampling a live blurred layer from 14 panels cost ~10 ms of
            // RenderThread per frame (measured: frosted 16.3 ms vs outlined 5.9 ms). Glow animates, so it stays live.
            val still = s.bg != "glow" || !s.animations
            val snap = androidx.compose.ui.graphics.rememberGraphicsLayer()
            var frozen by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
            // Only what changes the picture (not radius, shadow, tint...): re-recording means a few live-blur frames.
            val pictureKey = listOf(s.bg, s.blur, s.vibrancy, s.bgBlur, s.bgDim, s.grad, s.glow, s.gradAngle, s.wallVer, s.light, bg, bmp)
            LaunchedEffect(pictureKey) {
                frozen = null
                if (!still) return@LaunchedEffect
                androidx.compose.runtime.withFrameNanos { }; androidx.compose.runtime.withFrameNanos { } // let the live copy record
                frozen = runCatching { snap.toImageBitmap() }.getOrNull()
            }
            // alpha 0: never shown itself, only recorded for the panels to sample.
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0f }.layerBackdrop(frosted)) {
                val img = frozen
                if (img != null) androidx.compose.foundation.Image(img, null, Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
                else Box(Modifier.fillMaxSize().drawWithContent {
                    snap.record { this@drawWithContent.drawContent() }
                    drawLayer(snap)
                }) {
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        renderEffect = frostEffect(blurPx, s.vibrancy)
                        clip = true
                    }.background(bg)) { Backdrop(s, bmp, drift) }
                }
            }
        }
        val source = if (frost) frosted else sharp
        CompositionLocalProvider(LocalBackdrop provides source, LocalBgBackdrop provides sharp,
            LocalFrostLayer provides (if (source === frosted) frosted.graphicsLayer else sharp.graphicsLayer)) { content() }
    }
}

/** Blur (clamped edges, so screen borders don't darken) followed by a saturation boost. */
private fun frostEffect(blurPx: Float, saturation: Float): androidx.compose.ui.graphics.RenderEffect? {
    val blur = if (blurPx > 0f) android.graphics.RenderEffect.createBlurEffect(blurPx, blurPx, android.graphics.Shader.TileMode.CLAMP) else null
    val sat = if (saturation != 1f) android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(saturation) }) else null
    val e = when {
        blur != null && sat != null -> android.graphics.RenderEffect.createColorFilterEffect(sat, blur)
        blur != null -> blur
        sat != null -> android.graphics.RenderEffect.createColorFilterEffect(sat)
        else -> return null
    }
    return e.asComposeRenderEffect()
}

/** The background picture itself (drawn twice: sharp for the screen, frosted for glass). */
@Composable
private fun Backdrop(s: Style, bmp: androidx.compose.ui.graphics.ImageBitmap?, drift: State<Float>) {
    when (s.bg) {
        "gradient" -> Canvas(Modifier.fillMaxSize().blur(s.bgBlur)) {
            val a = Math.toRadians(s.gradAngle.toDouble())
            val d = maxOf(size.width, size.height) / 2
            val ctr = Offset(size.width / 2, size.height / 2)
            val off = Offset((cos(a) * d).toFloat(), (sin(a) * d).toFloat())
            drawRect(Brush.linearGradient(s.grad, ctr - off, ctr + off))
            drawRect(Color.Black.copy(alpha = s.bgDim))
        }
        "image" -> if (bmp != null) {
            androidx.compose.foundation.Image(bmp, null, Modifier.fillMaxSize().blur(s.bgBlur),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = s.bgDim)))
        }
        // Soft radial gradients instead of blurred circles: same look, no extra blur pass.
        "glow" -> Canvas(Modifier.fillMaxSize()) {
            val t = drift.value
            val w = size.width; val h = size.height
            fun glow(c: Color, r: Float, at: Offset) =
                drawCircle(Brush.radialGradient(listOf(c, c.copy(alpha = c.alpha * 0.45f), c.copy(alpha = 0f)), at, r), r, at)
            glow(s.glow[0], w * 0.95f, Offset(w * (0.15f + 0.2f * t), h * 0.18f))
            glow(s.glow[1].copy(alpha = 0.7f), w * 0.8f, Offset(w * (0.95f - 0.25f * t), h * (0.45f + 0.1f * t)))
            glow(s.glow[2], w * 1.0f, Offset(w * 0.3f, h * (0.95f - 0.1f * t)))
            drawRect(if (s.light) Color.White.copy(alpha = s.bgDim * 0.5f) else Color.Black.copy(alpha = s.bgDim * 0.5f))
        }
    }
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text.uppercase(), modifier, color = color, style = MaterialTheme.typography.labelSmall)

/** Small value tile: icon + label, big number, unit. */
@Composable
fun Metric(icon: ImageVector, label: String, value: String, unit: String, modifier: Modifier = Modifier, accent: Color? = null) {
    Panel(modifier, padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), tint = accent ?: MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp)); Label(label)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = MaterialTheme.typography.headlineMedium, color = accent ?: MaterialTheme.colorScheme.onSurface)
            if (unit.isNotEmpty()) Text(" $unit", Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun StatusPill(status: String) {
    val s = LocalStyle.current
    val target = when {
        status == "Connected" -> s.good
        status == "Not connected" -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> s.warn
    }
    val c by animateColorAsState(target, label = "status")
    // Blinking dot only while waiting: it says "working on it", not decoration.
    val waiting = status != "Connected" && status != "Not connected" && LocalTabShown.current
    // A plain blink, two redraws in 1.6 s: a smooth pulse redrew the screen up to 120 times a second for as long as it waited.
    val a = produceState(1f, waiting) { value = 1f; while (waiting) { kotlinx.coroutines.delay(800); value = if (value == 1f) 0.3f else 1f } }
    Row(Modifier.clip(CircleShape).background(c.copy(alpha = 0.14f)).border(1.dp, c.copy(alpha = 0.4f), CircleShape)
        .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).drawBehind { drawCircle(c.copy(alpha = a.value)) })
        Spacer(Modifier.width(8.dp))
        Text(when {
            status.startsWith("Waiting") -> "Waiting for bike"
            status.startsWith("Bike off") -> "Bike off"
            status.startsWith("Searching") -> "Searching"
            else -> status
        }, color = c, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * rpm animated on a spring (or snapped when animations are off) plus the shift-light flash alpha.
 * Returned as State: callers read .value inside draw, so animating redraws without recomposing.
 */
@Composable
private fun rpmAnim(rpm: Int, shiftRpm: Int): Pair<State<Float>, State<Float>> {
    val s = LocalStyle.current
    val anim = animateFloatAsState(rpm.toFloat(), if (s.animations) spring(dampingRatio = 0.8f, stiffness = 300f) else snap(), label = "rpm")
    val flash = if (s.animations && rpm >= shiftRpm) rememberInfiniteTransition(label = "shift").animateFloat(
        1f, 0.25f, infiniteRepeatable(tween(110), RepeatMode.Reverse), label = "f") else rememberUpdatedState(1f)
    return anim to flash
}

/**
 * Arc tachometer. Translucent track (works on glass), lit arc blending accent → warn → danger by rpm,
 * a bright cap at the current rpm, and a thin redline stripe outside the arc. The whole lit arc
 * flashes at the shift point. [center] sits in the circle, [bottom] in the arc's opening.
 */
@Composable
fun TachGauge(rpm: Int, maxRpm: Int, shiftRpm: Int, modifier: Modifier = Modifier, numbers: Boolean = true, bottom: @Composable () -> Unit = {}, center: @Composable () -> Unit) {
    val s = LocalStyle.current
    val c = MaterialTheme.colorScheme
    val (animS, flashS) = rpmAnim(rpm, shiftRpm)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = c.onSurfaceVariant, fontSize = 11.sp)
    BoxWithConstraints(modifier.aspectRatio(1.25f)) {
        val wPx = constraints.maxWidth.toFloat(); val hPx = constraints.maxHeight.toFloat()
        val stroke = minOf(wPx, hPx) * s.gaugeThickness
        val pad = stroke * 1.2f // room for the redline stripe outside the arc
        val r = minOf(wPx / 2, hPx / 1.5f) - pad
        val cy = pad + r
        val density = androidx.compose.ui.platform.LocalDensity.current
        Canvas(Modifier.fillMaxSize()) {
            val anim = animS.value; val flash = flashS.value
            val ctr = Offset(size.width / 2, cy)
            val sweep = s.gaugeSweep; val start = 90f + (360f - sweep) / 2
            fun frac(v: Float) = (v / maxRpm).coerceIn(0f, 1f)
            fun ang(v: Float) = start + sweep * frac(v)
            fun pt(v: Float, rr: Float): Offset { val a = Math.toRadians(ang(v).toDouble()); return Offset(ctr.x + rr * cos(a).toFloat(), ctr.y + rr * sin(a).toFloat()) }
            fun arc(rr: Float, from: Float, to: Float, brush: Brush, w: Float, cap: StrokeCap = StrokeCap.Round) =
                drawArc(brush, ang(from), ang(to) - ang(from), false, Offset(ctr.x - rr, ctr.y - rr), Size(rr * 2, rr * 2), style = Stroke(w, cap = cap))
            // Track.
            arc(r, 0f, maxRpm.toFloat(), androidx.compose.ui.graphics.SolidColor(c.onSurface.copy(alpha = 0.10f)), stroke)
            // Warning zone + redline: thin stripe just outside the arc.
            val outer = r + stroke * 0.95f
            arc(outer, shiftRpm - 1500f, shiftRpm.toFloat(), androidx.compose.ui.graphics.SolidColor(s.warn.copy(alpha = 0.9f)), stroke * 0.22f, StrokeCap.Butt)
            arc(outer, shiftRpm.toFloat(), maxRpm.toFloat(), androidx.compose.ui.graphics.SolidColor(s.danger), stroke * 0.22f, StrokeCap.Butt)
            // Lit arc: sweep gradient rotated so 0 = arc start; colors switch at the warn and shift points.
            if (anim > 0) {
                val span = sweep / 360f
                val fw = frac(shiftRpm - 1500f) * span; val fs = frac(shiftRpm.toFloat()) * span
                val brush = Brush.sweepGradient(
                    0f to c.primary.copy(alpha = 0.45f), (fw * 0.6f).coerceAtLeast(0f) to c.primary, (fw - 0.01f).coerceAtLeast(0f) to c.primary, fw to s.warn,
                    (fs - 0.005f).coerceAtLeast(fw) to s.warn, fs to s.danger, 1f to s.danger, center = ctr)
                rotate(start, ctr) {
                    // Soft glow: two wider, fainter passes under the arc.
                    for ((k, a) in listOf(2.1f to 0.10f, 1.5f to 0.16f))
                        drawArc(brush, 0f, sweep * frac(anim), false, Offset(ctr.x - r, ctr.y - r), Size(r * 2, r * 2),
                            alpha = a * flash, style = Stroke(stroke * k, cap = StrokeCap.Round))
                    drawArc(brush, 0f, sweep * frac(anim), false, Offset(ctr.x - r, ctr.y - r), Size(r * 2, r * 2),
                        alpha = flash, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                // Bright cap marks the exact rpm, like a needle tip.
                val tip = pt(anim, r)
                drawCircle(Color.White.copy(alpha = 0.9f * flash), stroke * 0.32f, tip)
            }
            if (s.gaugeTicks || s.gaugeNumbers) for (k in 0..maxRpm / 1000) {
                val v = k * 1000f
                val major = k % 2 == 0
                val r1 = r - stroke * 0.85f; val r2 = r1 - if (major) stroke * 0.6f else stroke * 0.3f
                if (s.gaugeTicks) drawLine(c.onSurfaceVariant.copy(alpha = if (major) 0.7f else 0.35f), pt(v, r1), pt(v, r2), strokeWidth = 1.5.dp.toPx())
                if (major && s.gaugeNumbers && numbers) {
                    val tr = measurer.measure("$k", labelStyle)
                    val p = pt(v, r2 - 11.dp.toPx())
                    drawText(tr, topLeft = Offset(p.x - tr.size.width / 2, p.y - tr.size.height / 2))
                }
            }
        }
        with(density) {
            Box(Modifier.fillMaxWidth().height((cy * 2).toDp()), contentAlignment = Alignment.Center) { center() }
            Box(Modifier.fillMaxWidth().align(Alignment.BottomCenter), contentAlignment = Alignment.Center) { bottom() }
        }
    }
}

/** Segmented shift-light strip: segments light accent → warn → danger, all flash at the shift point. */
@Composable
fun ShiftBar(rpm: Int, maxRpm: Int, shiftRpm: Int, modifier: Modifier = Modifier) {
    val s = LocalStyle.current
    val c = MaterialTheme.colorScheme
    val (animS, flashS) = rpmAnim(rpm, shiftRpm)
    Canvas(modifier.fillMaxWidth().height(30.dp)) {
        val anim = animS.value; val flash = flashS.value
        val n = 24; val gapPx = 3.dp.toPx(); val w = (size.width - gapPx * (n - 1)) / n
        for (i in 0 until n) {
            val v = (i + 1f) / n * maxRpm
            val on = anim >= v - maxRpm / n / 2f
            val col = when { v > shiftRpm -> s.danger; v > shiftRpm - 1500 -> s.warn; else -> c.primary }
            drawRoundRect(if (on) col.copy(alpha = flash) else c.onSurface.copy(alpha = 0.10f), Offset(i * (w + gapPx), 0f), Size(w, size.height),
                androidx.compose.ui.geometry.CornerRadius(w / 3))
        }
    }
}

/** Line chart of one series over time; [fill] shades below the line. The bottom is [yMin]. */
@Composable
fun LineChart(points: List<Pair<Float, Float>>, color: Color, modifier: Modifier = Modifier, fill: Boolean = true, yMax: Float? = null, yMin: Float = 0f) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        if (points.size < 2) return@Canvas
        val xMax = points.last().first.coerceAtLeast(1f)
        val top = (yMax ?: points.maxOf { it.second }).coerceAtLeast(yMin + 1f)
        for (i in 1..3) drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 1f)
        val path = androidx.compose.ui.graphics.Path()
        points.forEachIndexed { i, (x, y) ->
            val px = x / xMax * size.width; val py = size.height - (y - yMin).coerceAtLeast(0f) / (top - yMin) * size.height
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        if (fill) {
            val area = androidx.compose.ui.graphics.Path().apply { addPath(path); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
            drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Vertical bars with value labels under each; [highlight] marks the latest bar. */
@Composable
fun Bars(values: List<Float>, labels: List<String>, color: Color, modifier: Modifier = Modifier, highlight: Int = -1) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = dim, fontSize = 10.sp)
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val top = values.max().coerceAtLeast(0.001f)
        val labelH = 16.dp.toPx()
        val slot = size.width / values.size
        val w = (slot * 0.62f).coerceAtMost(28.dp.toPx())
        values.forEachIndexed { i, v ->
            val h = (size.height - labelH) * v / top
            val x = i * slot + (slot - w) / 2
            drawRoundRect(if (i == highlight || highlight < 0) color else color.copy(alpha = 0.45f),
                Offset(x, size.height - labelH - h), Size(w, h.coerceAtLeast(2f)), androidx.compose.ui.geometry.CornerRadius(w / 3))
            labels.getOrNull(i)?.let {
                val tr = measurer.measure(it, style)
                drawText(tr, topLeft = Offset(i * slot + (slot - tr.size.width) / 2, size.height - tr.size.height))
            }
        }
    }
}

/**
 * Columns on a faint full-height track: count on top, [labels] below. The tallest is solid, the rest softer, so the
 * main point reads first. Bars grow in once (unless animations are off).
 */
@Composable
fun ColumnChart(values: List<Long>, labels: List<String>, colors: List<Color>, modifier: Modifier = Modifier, top: (Long) -> String = { "%,d".format(it) }) {
    val c = MaterialTheme.colorScheme
    val animate = LocalStyle.current.animations
    val grow = remember { androidx.compose.animation.core.Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 120f)) }
    val most = (values.maxOrNull() ?: 0L).coerceAtLeast(1L)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (values.size > 5) 6.dp else 10.dp)) {
        values.forEachIndexed { i, v ->
            val best = v == most
            val col = colors[i]
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(top(v), style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    color = if (best) c.onSurface else c.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Canvas(Modifier.fillMaxWidth().height(130.dp)) {
                    val r = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx())
                    drawRoundRect(c.onSurface.copy(alpha = 0.05f), cornerRadius = r)
                    if (v > 0) {
                        val h = (size.height * v / most * grow.value).coerceIn(6.dp.toPx(), size.height)
                        val a = if (best) 1f else 0.7f
                        drawRoundRect(Brush.verticalGradient(listOf(col.copy(alpha = a), col.copy(alpha = a * 0.45f)), startY = size.height - h, endY = size.height),
                            Offset(0f, size.height - h), Size(size.width, h), r)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(labels[i], style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

// Formatting helpers shared by screens. "-" for unknown (no en/em dashes in UI copy).
fun fmt(v: Double?, digits: Int = 1) = v?.let { "%.${digits}f".format(it) } ?: "-"
fun duration(s: Double): String {
    val m = (s / 60).toInt()
    return if (m >= 60) "%dh %02dm".format(m / 60, m % 60) else "%dm %02ds".format(m, (s % 60).toInt())
}

/**
 * Number whose changed digits roll vertically (up when increasing, down when decreasing), like a
 * mechanical counter. Unchanged digits stay still. Plain text when animations are off.
 */
@Composable
fun RollingNumber(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    if (!LocalStyle.current.animations) return Text(text, modifier, style = style)
    val prev = remember { mutableStateOf(text) }
    val up = (text.filter(Char::isDigit).toLongOrNull() ?: 0) >= (prev.value.filter(Char::isDigit).toLongOrNull() ?: 0)
    SideEffect { prev.value = text }
    Row(modifier) {
        // Keyed by place value (ones, tens…) so 9 → 10 rolls the ones digit instead of shifting it.
        text.forEachIndexed { i, ch ->
            key(text.length - i) {
                androidx.compose.animation.AnimatedContent(ch, transitionSpec = {
                    val d = if (up) 1 else -1
                    (androidx.compose.animation.slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it * d } +
                        androidx.compose.animation.fadeIn(tween(120))) togetherWith
                        (androidx.compose.animation.slideOutVertically(spring(stiffness = Spring.StiffnessMediumLow)) { -it * d } +
                            androidx.compose.animation.fadeOut(tween(90)))
                }, label = "digit") { c -> Text("$c", style = style) }
            }
        }
    }
}

/** Physical press: scales down a touch while [src] is pressed, springs back on release. */
@Composable
fun Modifier.pressScale(src: androidx.compose.foundation.interaction.InteractionSource): Modifier {
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && LocalStyle.current.animations) 0.97f else 1f,
        spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

/** Entrance: fades and rises into place, staggered by [index] so a screen fills in top to bottom. */
@Composable
fun Modifier.reveal(index: Int): Modifier {
    if (!LocalStyle.current.animations) return this
    // Saved with the tab's state: plays the first time only, not on every tab switch back.
    var shown by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val p = remember { Animatable(if (shown) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (shown) return@LaunchedEffect
        kotlinx.coroutines.delay(35L * index.coerceAtMost(10))
        p.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
        shown = true
    }
    return graphicsLayer { alpha = p.value; translationY = (1 - p.value) * 24.dp.toPx() }
}
