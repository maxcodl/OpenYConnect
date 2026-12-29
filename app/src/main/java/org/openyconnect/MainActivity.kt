package org.openyconnect

import android.Manifest
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AColor
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings as AndroidSettings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import org.openyconnect.protocol.Pairing
import org.openyconnect.ui.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.CompositingStrategy
import kotlinx.coroutines.delay
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.util.lerp
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import com.kyant.backdrop.effects.colorControls
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.snapshotFlow
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Tab(val label: String, val icon: ImageVector) {
    RIDE("Ride", Icons.Rounded.Speed), TRIPS("Trips", Icons.Rounded.Route), FUEL("Fuel", Icons.Rounded.LocalGasStation),
    BIKE("Bike", Icons.Rounded.TwoWheeler), SETTINGS("Settings", Icons.Rounded.Settings),
}

/** The vehicle tab follows what is paired. */
private val Tab.shownIcon get() = if (this == Tab.BIKE && !Bike.model.gears) Icons.Rounded.Moped else icon
private val Tab.shownLabel get() = if (this == Tab.BIKE) vehicleWord() else label

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("bike", MODE_PRIVATE) }
    private val settings by lazy { Settings(prefs) }
    private var showApps by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Bike.load(this)
        AutoBackup.run(this)
        setContent {
            val s = settings
            LaunchedEffect(Bike.modelCode) { s.reload() } // first connect tells us the model
            LaunchedEffect(s.keepOn) {
                if (s.keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            OpenYTheme(s) {
                // Status/nav bar icons follow the resolved background, whatever palette/mode produced it.
                val light = LocalStyle.current.light
                LaunchedEffect(light) {
                    val bar = if (light) SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT) else SystemBarStyle.dark(AColor.TRANSPARENT)
                    enableEdgeToEdge(bar, bar)
                }
                AppBackground(::loadWallpaper) { App(s) }
                ServiceAlert(s)
            }
        }
        perms.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CONTACTS, Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.SEND_SMS, Manifest.permission.READ_CALL_LOG, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    @Composable
    private fun App(s: Settings) {
        val home = Tab.entries.firstOrNull { it.name == s.startTab } ?: Tab.RIDE
        var tab by rememberSaveable { mutableStateOf(home) }
        // Back on another tab returns to the start tab first (it used to close the app). Inner screens' handlers win.
        BackHandler(tab != home) { tab = home }
        val tabs = rememberSaveableStateHolder()
        val haptic = LocalHapticFeedback.current
        // Every tab change gives a light tick (not on first composition).
        var firstTab by remember { mutableStateOf(true) }
        LaunchedEffect(tab) { if (firstTab) firstTab = false else haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
        val style = LocalStyle.current
        val actions = remember {
            Actions(::scanQr, ::saveQr, { startLink() }, ::stopLink, { showApps = true }, ::copyLog, ::shareLog, ::notifAccess,
                { wallpaperPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                ::startBackup, { restorePicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
        }
        val floating = style.floatingNav
        var from by remember { mutableStateOf(tab) }
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) { pad ->
            val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            // The glass nav refracts the sharp background plus the live screen content above it.
            val content = rememberLayerBackdrop()
            val glass = rememberCombinedBackdrop(LocalBgBackdrop.current, content)
            Box(Modifier.fillMaxSize()) {
                // Sideways, height is scarce: the tabs move to the left edge.
                val side = landscape()
                CompositionLocalProvider(LocalBottomInset provides if (side) navInset else (if (floating) 88.dp else 80.dp) + navInset) {
                    // Own graphics layer: a nav redraw must not re-record this (that looped at 120 fps).
                    Box(Modifier.fillMaxSize().graphicsLayer().layerBackdrop(content).padding(top = pad.calculateTopPadding())
                        .then(if (side) Modifier.windowInsetsPadding(SideInsets).padding(start = 72.dp) else Modifier)) {
                        // Visited tabs stay composed, so switching back costs no recomposition; only the
                        // shown ones sit on screen; the rest are laid out off-screen (culled, untouchable) so MapViews and lists have done their first layout before the slide. The slide + fade is one Animatable read in
                        // graphicsLayer: draw-only, nothing recomposes while it runs.
                        val p = remember { Animatable(1f) }
                        val visited = remember { mutableStateListOf(tab) }
                        if (tab !in visited) visited += tab
                        // Build the other tabs in the background, one at a time once startup has settled, so a
                        // first visit doesn't pay ~100 ms of composition + layout in the middle of the slide.
                        LaunchedEffect(Unit) {
                            delay(1500)
                            for (t in Tab.entries) if (t !in visited) {
                                snapshotFlow { p.isRunning }.first { !it } // never during a tab slide
                                visited += t
                                delay(250)
                            }
                        }
                        // Swipe: the neighbour being revealed (peek) and the finger-driven progress (dragK, -1 = not dragging).
                        var peek by remember { mutableStateOf<Tab?>(null) }
                        var dragK by remember { mutableFloatStateOf(-1f) }
                        var resume by remember { mutableStateOf(false) } // a committed swipe carries on from where the finger left it
                        // Which tab p's value belongs to. On the frame a tab changes, p still holds the LAST run (1.0), which drew
                        // the new screen fully opaque for one frame before the effect reset it: the flash. Mismatch = progress 0.
                        var animFor by remember { mutableStateOf(tab) }
                        val scope = rememberCoroutineScope()
                        val inc = peek ?: tab
                        LaunchedEffect(tab) {
                            if (from == tab) return@LaunchedEffect
                            if (!resume) p.snapTo(0f)
                            animFor = tab
                            if (style.animations) p.animateTo(1f, spring(1f, Spring.StiffnessMedium, 0.001f)) else p.snapTo(1f)
                            resume = false; peek = null; from = tab
                        }
                        val swipe = Modifier.pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (from != tab || peek != null) return@awaitEachGesture
                                var total = 0f
                                // Children (lists, sliders, reorder drags) consume first; only a free horizontal drag gets here.
                                awaitHorizontalTouchSlopOrCancellation(down.id) { c, over -> c.consume(); total += over } ?: return@awaitEachGesture
                                val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                                val travel = size.width.toFloat() // 1:1 with the finger, like a pager
                                fun apply() {
                                    val n = Tab.entries.getOrNull(tab.ordinal + if (total < 0) 1 else -1)
                                    peek = n
                                    dragK = if (n == null) -1f else (kotlin.math.abs(total) / travel).coerceIn(0f, 1f)
                                }
                                apply()
                                val done = horizontalDrag(down.id) { c ->
                                    total += c.positionChange().x
                                    tracker.addPosition(c.uptimeMillis, c.position)
                                    c.consume(); apply()
                                }
                                val vx = tracker.calculateVelocity().x
                                val n = peek; val k = dragK
                                val commit = done && n != null && k >= 0f && (k > 0.35f || (kotlin.math.abs(vx) > 900f && (vx < 0) == (n.ordinal > tab.ordinal)))
                                scope.launch {
                                    if (n == null || k < 0f) { peek = null; dragK = -1f; return@launch }
                                    if (commit) { p.snapTo(k); dragK = -1f; resume = true; animFor = n; tab = n }
                                    else { animate(k, 0f, animationSpec = spring(1f, Spring.StiffnessMedium, 0.001f)) { v, _ -> dragK = v }; dragK = -1f; peek = null }
                                }
                            }
                        }
                        Box(Modifier.fillMaxSize().then(swipe)) {
                        for (t in visited) key(t) {
                            val shown = t == inc || t == from
                            Box(Modifier.fillMaxSize().zIndex(if (t == inc) 1f else 0f)
                                .layout { m, c -> val pl = m.measure(c); layout(pl.width, pl.height) { pl.place(if (shown) 0 else pl.width * 2, 0) } }
                                .graphicsLayer {
                                    // Pager-style: the leaving and the arriving screen move together (finger-driven while dragging,
                                    // then a spring), so nothing blanks between them. Translation only: no offscreen layers.
                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                    if (inc == from) { alpha = 1f; translationX = 0f; return@graphicsLayer }
                                    val dir = if (inc.ordinal > from.ordinal) 1f else -1f
                                    val k = if (dragK >= 0f) dragK else if (animFor != tab) 0f else p.value
                                    alpha = 1f
                                    translationX = when (t) {
                                        from -> -dir * k * size.width
                                        inc -> dir * (1 - k) * size.width
                                        else -> { alpha = 0f; 0f }
                                    }
                                }) {
                                tabs.SaveableStateProvider(t.name) { CompositionLocalProvider(LocalTabShown provides (t == inc)) {
                                    when (t) {
                                        Tab.RIDE -> RideScreen(s, actions) { tab = Tab.SETTINGS }
                                        Tab.TRIPS -> TripsScreen(s)
                                        Tab.FUEL -> FuelScreen(s)
                                        Tab.BIKE -> BikeScreen(s)
                                        Tab.SETTINGS -> SettingsScreen(s, actions)
                                    }
                                } }
                            }
                        }
                        }
                    }
                }
                // The nav has its own material/tint (e.g. liquid glass bar over solid AMOLED panels).
                CompositionLocalProvider(LocalStyle provides LocalNavStyle.current) {
                    if (side) SideNav(tab, glass, Modifier.align(Alignment.CenterStart)) { tab = it }
                    else if (floating) FloatingNav(tab, glass, Modifier.align(Alignment.BottomCenter)) { tab = it }
                    else DockedNav(tab, glass, Modifier.align(Alignment.BottomCenter)) { tab = it }
                }
            }
        }
        if (showApps) AppPickerSheet(s, notifAccess(), { startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { showApps = false }
    }

    /**
     * Liquid glass over the live screen (Kyant catalog bottom tabs), tuned by the Look settings:
     * blur, vibrancy, refraction, dispersion, highlight, border and tint. The tint is capped so the bar
     * always stays see-through, even with an opaque panel style.
     */
    @Composable
    private fun Modifier.navMaterial(shape: Shape, glass: Backdrop, edges: Boolean): Modifier {
        val s = LocalStyle.current
        val c = MaterialTheme.colorScheme
        val tint = s.panel.copy(alpha = s.panel.alpha.coerceAtMost(0.6f))
        val radius = (shape as? RoundedCornerShape)?.let { s.radius } ?: 0.dp
        // Solid: an opaque fill, no backdrop sampling at all (cheapest).
        val m = if (!s.glassy) clip(shape).background(s.panel.compositeOver(c.background))
        else drawBackdrop(glass, { shape },
            effects = {
                if (s.vibrancy != 1f) colorControls(0f, 1f, s.vibrancy)
                if (s.blur > 0.dp) blur(s.blur.toPx())
                // Lens needs rounded corners and can't bend deeper than them; the docked bar stays frosted.
                if (s.material == "liquid" && radius > 0.dp) lens(minOf(s.refraction, radius).toPx(), s.refractAmount.toPx(), s.depth, s.dispersion)
            },
            highlight = if (edges && s.highlight > 0f) { { Highlight.Default.copy(alpha = s.highlight) } } else null,
            onDrawSurface = { drawRect(tint) })
        if (!edges) return if (s.border == Border.NONE) m else m.drawBehind { drawLine(c.outlineVariant, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
        return when (s.border) {
            Border.NONE -> m
            Border.LINE -> m.border(1.dp, c.outlineVariant, shape)
            Border.GLASS -> m.border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.06f))), shape)
        }
    }

    /** Camera cutout and navigation buttons at the left and right edges. */
    private val SideInsets @Composable get() = WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(WindowInsetsSides.Horizontal)

    /** The tabs as a column on the left, for landscape. */
    @Composable
    private fun SideNav(tab: Tab, glass: Backdrop, modifier: Modifier, onTab: (Tab) -> Unit) = OnPanel {
        val s = LocalStyle.current
        val c = MaterialTheme.colorScheme
        Column(modifier.fillMaxHeight().windowInsetsPadding(SideInsets).systemBarsPadding().padding(start = 8.dp, top = 8.dp, bottom = 8.dp).width(60.dp)
            .navMaterial(RoundedCornerShape(s.radius), glass, edges = true).padding(6.dp), verticalArrangement = Arrangement.SpaceEvenly) {
            Tab.entries.forEach { t ->
                val sel = t == tab
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 48.dp).clip(RoundedCornerShape((s.radius - 6.dp).coerceAtLeast(0.dp)))
                    .background(if (sel) c.primary.copy(alpha = 0.18f) else Color.Transparent)
                    .selectable(sel, role = Role.Tab) { onTab(t) }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    val color = if (sel) c.primary else c.onSurfaceVariant
                    Icon(t.shownIcon, t.shownLabel, tint = color)
                    if (s.navLabels != "none") Text(t.shownLabel, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                }
            }
        }
    }

    @Composable
    private fun DockedNav(tab: Tab, glass: Backdrop, modifier: Modifier, onTab: (Tab) -> Unit) {
        OnPanel { NavigationBar(modifier.navMaterial(RectangleShape, glass, edges = false), containerColor = Color.Transparent) {
            Tab.entries.forEach { t ->
                val labels = LocalStyle.current.navLabels
                NavigationBarItem(t == tab, { onTab(t) }, { Icon(t.shownIcon, t.shownLabel) }, label = if (labels == "none") null else { { Text(t.shownLabel) } },
                    alwaysShowLabel = labels == "all",
                    colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        selectedIconColor = MaterialTheme.colorScheme.primary, selectedTextColor = MaterialTheme.colorScheme.primary))
            }
        } }
    }

    /**
     * The nav pill's motion, ported from Kyant's catalog (DampedDragAnimation): springs between tabs,
     * swells while held, stretches with drag speed. Read only in layout/draw blocks, never in composition.
     */
    private class TabPill(private val scope: CoroutineScope, initial: Float, private val last: Float) {
        val value = Animatable(initial, 0.001f)
        val press = Animatable(0f, 0.001f)
        val scaleX = Animatable(1f, 0.001f)
        val scaleY = Animatable(1f, 0.001f)
        val velocity = Animatable(0f, 5f)
        private val tracker = VelocityTracker()

        fun press() {
            tracker.resetTracking()
            scope.launch { press.animateTo(1f, spring(1f, 1000f, 0.001f)) }
            scope.launch { scaleX.animateTo(PRESSED, spring(0.6f, 250f, 0.001f)) }
            scope.launch { scaleY.animateTo(PRESSED, spring(0.7f, 250f, 0.001f)) }
        }

        /** Un-swell once the pill has nearly reached its tab. */
        fun release() = scope.launch {
            snapshotFlow { abs(value.value - value.targetValue) < last * 0.025f }.first { it }
            launch { press.animateTo(0f, spring(1f, 1000f, 0.001f)) }
            launch { scaleX.animateTo(1f, spring(0.6f, 250f, 0.001f)) }
            launch { scaleY.animateTo(1f, spring(0.7f, 250f, 0.001f)) }
        }

        fun dragTo(v: Float) {
            scope.launch {
                value.animateTo(v.coerceIn(0f, last), spring(1f, 1000f, 0.001f)) {
                    tracker.addPosition(System.currentTimeMillis(), Offset(value, 0f))
                    val target = tracker.calculateVelocity().x / last
                    scope.launch { this@TabPill.velocity.animateTo(target, spring(0.5f, 300f, 0.05f)) }
                }
            }
        }

        fun settle(to: Int, animate: Boolean) {
            if (!animate) { scope.launch { value.snapTo(to.toFloat()) }; return }
            press()
            scope.launch { value.animateTo(to.toFloat(), spring(1f, 1000f, 0.001f)) }
            scope.launch { velocity.animateTo(0f, spring(0.5f, 300f, 0.05f)) }
            release()
        }

        companion object { const val PRESSED = 78f / 56f }
    }

    /**
     * Floating glass bar with one liquid pill (Stride style): tap a tab, or grab the pill and drag it.
     * Labels: "selected" = the picked tab widens to icon + label, others icons; "all" = small labels under
     * icons; "none" = icons. Corners follow the user radius; the pill sits concentric inside.
     */
    @Composable
    private fun FloatingNav(tab: Tab, glass: Backdrop, modifier: Modifier, onTab: (Tab) -> Unit) = OnPanel {
        val s = LocalStyle.current
        val c = MaterialTheme.colorScheme
        val tabs = Tab.entries
        val inset = 6.dp
        val pillShape = RoundedCornerShape((s.radius - inset).coerceAtLeast(0.dp))
        val scope = rememberCoroutineScope()
        val pill = remember(scope) { TabPill(scope, tab.ordinal.toFloat(), tabs.lastIndex.toFloat()) }
        // Tab changed from elsewhere (or by us): glide there unless already headed that way.
        LaunchedEffect(tab) { if (pill.value.targetValue.roundToInt() != tab.ordinal) pill.settle(tab.ordinal, s.animations) }
        // Each tab's x and width in the bar, so the pill can glide between unequal slots.
        val slotX = remember { FloatArray(tabs.size) }
        val slotW = remember { FloatArray(tabs.size) }
        val slotsVer = remember { mutableIntStateOf(0) }
        fun indexAt(x: Float) = (0 until tabs.size).firstOrNull { x < slotX[it] + slotW[it] } ?: tabs.lastIndex

        Box(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)
            .navMaterial(RoundedCornerShape(s.radius), glass, edges = true).padding(inset)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val start = pill.value.targetValue
                    val slot = size.width.toFloat() / tabs.size
                    var dragged = 0f
                    pill.press()
                    val up = drag(down.id) { ch ->
                        dragged += ch.positionChange().x
                        if (abs(dragged) > viewConfiguration.touchSlop) pill.dragTo(start + dragged / slot)
                        ch.consume()
                    }
                    val i = if (abs(dragged) > viewConfiguration.touchSlop) pill.value.targetValue.roundToInt().coerceIn(0, tabs.lastIndex)
                        else indexAt(down.position.x)
                    pill.settle(i, s.animations)
                    if (up) onTab(tabs[i])
                }
            }) {
            val tint = c.primary.copy(alpha = 0.18f)
            Box(Modifier.matchParentSize()
                // Width + position follow the (fractional) pill value between slot bounds: relayout only, no recomposition.
                .layout { m, cs ->
                    slotsVer.intValue
                    val v = pill.value.value
                    val i = v.toInt().coerceIn(0, tabs.lastIndex)
                    val j = (i + 1).coerceAtMost(tabs.lastIndex)
                    val f = v - i
                    val x = lerp(slotX[i], slotX[j], f)
                    val w = lerp(slotW[i], slotW[j], f).roundToInt().coerceAtLeast(0)
                    val pl = m.measure(Constraints.fixed(w, cs.maxHeight))
                    layout(cs.maxWidth, cs.maxHeight) { pl.place(x.roundToInt(), 0) }
                }
                .graphicsLayer {
                    val vel = pill.velocity.value / 10f
                    scaleX = pill.scaleX.value / (1f - (vel * 0.75f).coerceIn(-0.2f, 0.2f))
                    scaleY = pill.scaleY.value * (1f - (vel * 0.25f).coerceIn(-0.2f, 0.2f))
                }
                // Blurred like the bar so it never shows a sharp hole; the lens only appears while held.
                .drawBackdrop(glass, { pillShape },
                    effects = {
                        // Same glass settings as the bar: vibrancy, blur, and (liquid) a standing lens that swells while held.
                        if (s.vibrancy != 1f) colorControls(0f, 1f, s.vibrancy)
                        if (s.blur > 0.dp) blur(s.blur.toPx())
                        val p = pill.press.value
                        if (s.material == "liquid") {
                            val r = (s.radius - inset).coerceAtLeast(0.dp)
                            lens(minOf(s.refraction * 0.6f, r).toPx() * (1f + 0.6f * p), s.refractAmount.toPx() * 0.5f * (1f + p), s.depth, s.dispersion)
                        } else if (p > 0f) lens(10.dp.toPx() * p, 14.dp.toPx() * p, chromaticAberration = s.dispersion)
                    },
                    highlight = { Highlight.Default.copy(alpha = maxOf(if (s.glassy) s.highlight * 0.8f else 0f, pill.press.value)) },
                    shadow = { Shadow(alpha = maxOf(pill.press.value, s.shadow * 0.5f)) },
                    innerShadow = { InnerShadow(radius = 8.dp * pill.press.value, alpha = pill.press.value) },
                    onDrawSurface = { drawRect(tint) }))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                tabs.forEach { t ->
                    val sel = t == tab
                    val color by animateColorAsState(if (sel) c.primary else c.onSurfaceVariant, label = "tint")
                    val wide by animateFloatAsState(if (sel && s.navLabels == "selected") 2.2f else 1f,
                        if (s.animations) spring(0.8f, Spring.StiffnessMediumLow) else snap(), label = "slot")
                    // Touch is handled by the bar (tap or drag); semantics keep each tab reachable for accessibility.
                    val item = Modifier.weight(wide).height(if (s.navLabels == "all") 56.dp else 48.dp)
                        .onPlaced { val x = it.positionInParent().x; val w = it.size.width.toFloat()
                            if (x != slotX[t.ordinal] || w != slotW[t.ordinal]) { slotX[t.ordinal] = x; slotW[t.ordinal] = w; slotsVer.intValue++ } }
                        .semantics(mergeDescendants = true) { role = Role.Tab; selected = sel; onClick { onTab(t); true } }
                    when (s.navLabels) {
                        "all" -> Column(item, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(t.shownIcon, t.shownLabel, tint = color)
                            Text(t.shownLabel, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        else -> Row(item.clipToBounds(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            Icon(t.shownIcon, t.shownLabel, tint = color)
                            if (sel && s.navLabels == "selected") {
                                Spacer(Modifier.width(8.dp))
                                Text(t.shownLabel, color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }

    private val wallpaperPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            // Downscale once on import: keeps memory, blur cost and backup size small.
            val src = contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }
            val k = 1600f / maxOf(src.width, src.height)
            val bmp = if (k < 1) android.graphics.Bitmap.createScaledBitmap(src, (src.width * k).toInt(), (src.height * k).toInt(), true) else src
            Backup.wallpaper(this).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
            settings.bg = "image"; settings.wallVer += 1
        }.onFailure { toast("Couldn't load that image") }
    }

    private fun loadWallpaper(): android.graphics.Bitmap? =
        Backup.wallpaper(this).takeIf { it.exists() }?.let {
            // GPU-backed: a software bitmap is re-uploaded as a texture whenever HWUI evicts it (~1.2 ms per frame while scrolling).
            android.graphics.BitmapFactory.decodeFile(it.path, android.graphics.BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.HARDWARE })
        }

    private var backupFull = true
    private val backupPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Backup.export(this, backupFull).toByteArray()) } }
            .onSuccess { toast(if (backupFull) "Full backup saved" else "Settings backup saved") }
            .onFailure { toast("Backup failed: ${it.message}") }
    }

    private fun startBackup(full: Boolean) {
        backupFull = full
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        backupPicker.launch("OpenYConnect-${if (full) "full" else "settings"}-$day.json")
    }

    private val restorePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching { Backup.import(this, contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) }
            .onSuccess { toast(it); recreate() } // fresh Settings object reads the restored prefs
            .onFailure { toast(it.message ?: "Restore failed") }
    }

    private fun notifAccess() = getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(this, NotifListener::class.java))

    // Auto-connect on launch unless the user pressed Stop last time.
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Bike.running) BikeService.start(this) // already waiting (boot): lets it add GPS now that the app is visible
        else if (prefs.contains("qr") && prefs.getBoolean("autoConnect", true)) startLink(quiet = true)
    }

    private fun startLink(quiet: Boolean = false) {
        // BikeLink scans (first pairing) and connects: both throw SecurityException without the permission.
        if (listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                .any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            toast("Allow \"Nearby devices\" for OpenYConnect in app settings")
            // Once denied twice Android stops asking, so take a tapped Connect straight to the app's settings page.
            if (!quiet) startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", packageName, null)))
            return
        }
        if (!prefs.contains("qr")) return toast("Scan the QR code first")
        prefs.edit().putBoolean("autoConnect", true).apply()
        BikeService.start(this)
        val bt = getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        if (bt?.isEnabled != true) enableBt.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
        else if (!quiet) toast("Connecting. Switch the ignition on.")
    }

    // System "Turn on Bluetooth?" dialog; the service reconnects by itself when it turns on.
    private val enableBt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode != RESULT_OK) toast("Bluetooth is off. The app connects once you turn it on.")
    }

    private fun stopLink() {
        prefs.edit().putBoolean("autoConnect", false).apply()
        BikeService.stop(this)
        toast("Disconnected. Tap Connect to reconnect.")
    }

    /** Google Play services scanner: no camera permission needed, the UI is provided by Play services. */
    private fun scanQr() {
        // getClient() can throw synchronously (no Play services, broken ML Kit init): report, don't crash.
        runCatching { GmsBarcodeScanning.getClient(this).startScan() }
            .onFailure { toast("Scanner unavailable: ${it.message}. Paste the QR text instead.") }
            .getOrNull()
            ?.addOnSuccessListener { saveQr(it.rawValue ?: "") }
            ?.addOnFailureListener { toast("Scan failed: ${it.message}") }
    }

    private fun saveQr(raw: String) {
        val code = Regex("[0-9A-F]{24}").find(raw.uppercase())?.value
        if (code == null || Pairing.parseQr(code) == null) return toast("Not a Y-Connect QR code")
        prefs.edit().putString("qr", code).apply()
        settings.qr = code
        toast("Bike ${Pairing.parseQr(code)!!.ccuId} saved")
        BikeService.stop(this); startLink(quiet = true)
    }

    // Clipboard and Intent extras go through Binder (~1 MB cap) → big logs crashed with TransactionTooLargeException.
    private fun copyLog() {
        val log = fullLog().let { if (it.length > 100_000) "…(truncated, use Save & share for full log)\n" + it.takeLast(100_000) else it }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("OpenYConnect log", log))
        toast("Log copied")
    }

    /** Writes the log to Downloads/OpenYConnect-*.txt, then offers it as a file in the share sheet. */
    private fun shareLog() {
        val name = "OpenYConnect-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        }) ?: return toast("Could not create $name")
        contentResolver.openOutputStream(uri)!!.use { it.write(fullLog().toByteArray()) }
        toast("Saved Downloads/$name")
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, name)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Share log"))
    }

    private fun fullLog() = Bike.decoded().filterKeys { it != "VIN" }.entries.joinToString("\n") { "${it.key}: ${it.value}" } + "\n\n" + Bike.log

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
