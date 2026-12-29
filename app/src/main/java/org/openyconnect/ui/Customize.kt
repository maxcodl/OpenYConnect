package org.openyconnect.ui

import android.os.Build
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

/** Curated accents: one per hue family, all readable on dark and light panels. */
private val ACCENTS = listOf(
    0xFF1F5BFF, 0xFF00A3FF, 0xFF00C2A8, 0xFF22C55E, 0xFFA3E635, 0xFFFFC21A,
    0xFFFF8A00, 0xFFFF3B30, 0xFFFF2D78, 0xFF8B5CF6, 0xFFE5E7EB, 0xFF9CA3AF,
    0xFFFFFFFF, 0xFF000000,
).map { Color(it) }

/** Background gradient presets: (name, three stops). */
private val GRADIENTS = listOf(
    "Yamaha night" to listOf(0xFF0A2A8C, 0xFF050B1E, 0xFF00B8D9),
    "Track day" to listOf(0xFF8C0A0A, 0xFF0B0B0D, 0xFFFF6A00),
    "Deep sea" to listOf(0xFF003B46, 0xFF02111B, 0xFF07575B),
    "Forest" to listOf(0xFF0F3D2E, 0xFF08130F, 0xFF6B8F3A),
    "Graphite" to listOf(0xFF2A2D34, 0xFF0B0C0E, 0xFF5A5F6B),
    "Dawn" to listOf(0xFFFFB27A, 0xFF3A1C48, 0xFF1E3A8A),
)

/** Which color a picker dialog is editing: label, current value (0 = automatic), setter. */
private class ColorTarget(val label: String, val value: Int, val allowAuto: Boolean, val set: (Int) -> Unit)


@Composable
fun CustomizeScreen(s: Settings, a: Actions, onBack: () -> Unit) {
    var picking by remember { mutableStateOf<ColorTarget?>(null) }
    var saving by remember { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val saved = remember(s.userPresets) { s.savedLooks() }
    val st = LocalStyle.current
    val hasWallpaper = org.openyconnect.Backup.wallpaper(androidx.compose.ui.platform.LocalContext.current).exists()
    Screen("Appearance", trailing = {
        TextButton({ s.resetLook() }) { Icon(Icons.Rounded.RestartAlt, null); Spacer(Modifier.width(4.dp)); Text("Reset") }
    }) {
        TextButton(onBack, Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null); Spacer(Modifier.width(6.dp)); Text("Settings") }

        // Live preview with the real components.
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            Metric(Icons.Rounded.Thermostat, "Coolant", "86", "°C", Modifier.weight(1f))
            Metric(Icons.Rounded.Eco, "Economy", "42", "km/L", Modifier.weight(1f))
        }

        Section("Theme")
        Panel(Modifier.fillMaxWidth()) { ThemeModeRow(s); Spacer(Modifier.height(10.dp)); LookAxis(Looks.colors, s) { s.merge(it.values) } }

        Section("Accent color")
        Panel(Modifier.fillMaxWidth()) {
            AccentRows(s.accent, { s.accent = it }) { picking = ColorTarget("Accent", s.accent, true) { v -> s.accent = v } }
        }

        Section("Panel style")
        Panel(Modifier.fillMaxWidth(), padding = 14.dp) {
            LookAxis(Looks.styles, s) { s.merge(it.values) }
            if (s.material != "solid") Hint("Glass shows what's behind it. For the full effect pick Glow, Gradient or Wallpaper below.")
        }

        Section("Background")
        Panel(Modifier.fillMaxWidth()) {
            Segmented(listOf("solid" to "Plain", "glow" to "Glow", "gradient" to "Gradient", "image" to "Wallpaper"), s.bg) {
                s.bg = it
                if (it == "image" && !hasWallpaper) a.pickWallpaper()
            }
            when (s.bg) {
                "gradient" -> {
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GRADIENTS.forEach { (_, stops) ->
                            Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(10.dp))
                                .background(Brush.linearGradient(stops.map { Color(it) }))
                                .clickable { s.gradA = stops[0].toInt(); s.gradB = stops[1].toInt(); s.gradC = stops[2].toInt() })
                        }
                    }
                }
                "image" -> {
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(a.pickWallpaper, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Image, null); Spacer(Modifier.width(6.dp)); Text("Choose image") }
                }
            }
        }

        Section("Corners")
        Panel(Modifier.fillMaxWidth()) {
            val corner = when { s.radius < 12f -> "sharp"; s.radius < 32f -> "round"; else -> "pill" }
            Segmented(listOf("sharp" to "Sharp", "round" to "Round", "pill" to "Pill"), corner) {
                s.radius = when (it) { "sharp" -> 6f; "round" -> 24f; else -> 40f }
            }
        }

        Section("Navigation bar")
        Panel(Modifier.fillMaxWidth()) {
            Segmented(listOf("docked" to "Docked", "floating" to "Floating pill"), s.nav) { s.nav = it }
        }

        Section("Saved looks")
        Panel(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ saving = true }, Modifier.weight(1f)) { Icon(Icons.Rounded.BookmarkAdd, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Save this look") }
                if (s.preset in saved) OutlinedButton({ s.deleteLook(s.preset) }, Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Delete \"${s.preset}\"", maxLines = 1)
                }
            }
            if (saved.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    saved.forEach { (name, json) ->
                        FilterChip(s.preset == name, { s.applySaved(name, json) }, { Text(name) },
                            leadingIcon = { Icon(Icons.Rounded.Bookmark, null, Modifier.size(16.dp)) })
                    }
                }
            }
        }

        // Everything else lives here, so the page above stays short.
        Spacer(Modifier.height(gap))
        Panel(Modifier.fillMaxWidth().animateContentSize(), onClick = { advanced = !advanced }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Tune, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text("Advanced", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Icon(if (advanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
            }
        }
        if (advanced) Advanced(s, st) { picking = it }
    }

    picking?.let { t ->
        ColorPickerDialog(if (t.value != 0) Color(t.value) else MaterialTheme.colorScheme.primary, allowDefault = t.allowAuto,
            title = t.label, onDismiss = { picking = null }) { c -> t.set(c?.toArgb() ?: 0); picking = null }
    }
    if (saving) {
        var name by remember { mutableStateOf("My look ${saved.size + 1}") }
        AlertDialog(onDismissRequest = { saving = false }, title = { Text("Save look") },
            text = { OutlinedTextField(name, { name = it.take(24) }, singleLine = true, label = { Text("Name") }, shape = tileShape) },
            confirmButton = { TextButton({ if (name.isNotBlank()) s.saveLook(name.trim()); saving = false }) { Text("Save") } },
            dismissButton = { TextButton({ saving = false }) { Text("Cancel") } })
    }
}

/** Auto / Light / Dark / AMOLED. Shared with Settings. Changing it wins over every other look setting: they reset to defaults. */
@Composable
fun ThemeModeRow(s: Settings) =
    Segmented(listOf("system" to "Auto", "light" to "Light", "dark" to "Dark", "amoled" to "AMOLED"), s.mode) { if (it != s.mode) s.applySaved("", org.json.JSONObject().put("mode", it)) }

/** One chip row of look options; the active chip is whichever matches the current settings. */
@Composable
private fun LookAxis(options: List<LookOption>, s: Settings, pick: (LookOption) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            val sel = s.matches(o.values)
            FilterChip(sel, { pick(o) }, { Text(o.name) }, leadingIcon = if (sel) { { Icon(Icons.Rounded.Check, null, Modifier.size(16.dp)) } } else null)
        }
    }
}

/** Every fine-grained control, grouped. */
@Composable
private fun Advanced(s: Settings, st: Style, pick: (ColorTarget) -> Unit) {
    Section("Colors")
    Panel(Modifier.fillMaxWidth()) {
        Label("Palette"); Spacer(Modifier.height(6.dp))
        Segmented(listOf("racing" to "Racing", "neutral" to "Neutral", "mono" to "Mono", "monet" to "Monet", "seed" to "Custom"), s.palette) { s.palette = it }
        if (s.palette == "seed") Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Swatch(Color(s.seed), false, size = 40) { pick(ColorTarget("Palette color", s.seed, false) { s.seed = it }) }
            Spacer(Modifier.width(12.dp))
            Text("Every surface, text and outline color is generated from this one.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(14.dp))
        Label("Status colors"); Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LabeledSwatch("Warning", st.warn) { pick(ColorTarget("Warning", s.warnColor, true) { s.warnColor = it }) }
            LabeledSwatch("Danger", st.danger) { pick(ColorTarget("Danger", s.dangerColor, true) { s.dangerColor = it }) }
            LabeledSwatch("Good", st.good) { pick(ColorTarget("Good", s.goodColor, true) { s.goodColor = it }) }
        }
    }

    Section("Background details")
    Panel(Modifier.fillMaxWidth()) {
        when (s.bg) {
            "glow" -> {
                Label("Glow colors (tap, or leave on palette)"); Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Swatch(st.glow[0], false, size = 44) { pick(ColorTarget("Glow 1", s.glowA, true) { s.glowA = it }) }
                    Swatch(st.glow[1], false, size = 44) { pick(ColorTarget("Glow 2", s.glowB, true) { s.glowB = it }) }
                    Swatch(st.glow[2], false, size = 44) { pick(ColorTarget("Glow 3", s.glowC, true) { s.glowC = it }) }
                }
            }
            "gradient" -> {
                Label("Gradient colors"); Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Swatch(Color(s.gradA), false, size = 44) { pick(ColorTarget("Gradient 1", s.gradA, false) { s.gradA = it }) }
                    Swatch(Color(s.gradB), false, size = 44) { pick(ColorTarget("Gradient 2", s.gradB, false) { s.gradB = it }) }
                    Swatch(Color(s.gradC), false, size = 44) { pick(ColorTarget("Gradient 3", s.gradC, false) { s.gradC = it }) }
                }
                SliderRow("Angle", "%.0f°".format(s.gradAngle), s.gradAngle, 0f..360f) { s.gradAngle = it }
            }
            else -> Hint("Pick Glow, Gradient or Wallpaper to adjust the background.")
        }
        if (s.bg != "solid") {
            if (s.bg != "glow") SliderRow("Background blur", "%.0f dp".format(s.bgBlur), s.bgBlur, 0f..40f) { s.bgBlur = it }
            SliderRow("Dim", "%.0f%%".format(s.bgDim * 100), s.bgDim, 0f..0.9f) { s.bgDim = it }
        }
    }

    Section("Panels and glass")
    Panel(Modifier.fillMaxWidth()) {
        // One switch decides which surface the controls below edit; Both keeps them identical.
        var scope by rememberSaveable { mutableStateOf("both") }
        Label("Apply changes to"); Spacer(Modifier.height(6.dp))
        Segmented(listOf("panels" to "Widget panels", "nav" to "Navbar", "both" to "Both"), scope) { scope = it }
        val toPanels = scope != "nav"; val toNav = scope != "panels"
        if (scope == "nav") {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(s::navLikePanels, Modifier.fillMaxWidth()) { Text("Navbar like panels") }
        }

        Spacer(Modifier.height(12.dp)); Label("Material"); Spacer(Modifier.height(6.dp))
        if (scope == "nav") Segmented(listOf("panels" to "Like panels", "solid" to "Solid", "frosted" to "Frosted", "liquid" to "Liquid"), s.navMaterial) { s.navMaterial = it }
        else Segmented(listOf("solid" to "Solid", "frosted" to "Frosted glass", "liquid" to "Liquid glass"), s.material) {
            s.material = it; if (toNav) s.navMaterial = "panels"
        }
        Spacer(Modifier.height(12.dp)); Label("Tint"); Spacer(Modifier.height(6.dp))
        if (scope == "nav") Segmented(listOf("panels" to "Like panels", "surface" to "Surface", "frost" to "White", "smoke" to "Black", "accent" to "Accent"), s.navTint) { s.navTint = it }
        else {
            Segmented(listOf("surface" to "Surface", "frost" to "White", "smoke" to "Black", "accent" to "Accent", "custom" to "Custom"), s.panelTint) {
                s.panelTint = it; if (toNav) s.navTint = "panels"
            }
            if (s.panelTint == "custom") Row(Modifier.padding(top = 10.dp)) {
                Swatch(Color(s.tintColor), false, size = 40) { pick(ColorTarget("Panel tint", s.tintColor, false) { s.tintColor = it }) }
            }
        }
        if (scope == "nav") { if (s.navTint != "panels") SliderRow("Tint opacity", "%.0f%%".format(s.navOpacity * 100), s.navOpacity, 0f..1f) { s.navOpacity = it } }
        else SliderRow("Tint opacity", "%.0f%%".format(s.panelOpacity * 100), s.panelOpacity, 0f..1f) { s.panelOpacity = it; if (toNav && s.navTint != "panels") s.navOpacity = it }

        // A value shown for the chosen surface; a change goes to the panels, the navbar or both.
        @Composable fun G(label: String, fmt: String, panel: Float, nav: Float, range: ClosedFloatingPointRange<Float>, scale: Float = 1f, setP: (Float) -> Unit, setN: (Float) -> Unit) {
            val shown = if (scope == "nav" && nav >= 0f) nav else panel
            SliderRow(label, fmt.format(shown * scale), shown, range) { v -> if (toPanels) setP(v); if (toNav) setN(v) }
        }
        G("Corner radius", "%.0f dp", s.radius, s.navRadius, 0f..44f, setP = { s.radius = it }, setN = { s.navRadius = it })
        G("Shadow", "%.0f%%", s.shadow, s.navShadow, 0f..1f, 100f, { s.shadow = it }, { s.navShadow = it })
        if (!toNav) { Spacer(Modifier.height(8.dp)); Label("Edge"); Spacer(Modifier.height(6.dp))
            Segmented(listOf("none" to "None", "line" to "Line", "glass" to "Glass rim"), s.border) { s.border = it } }
        Spacer(Modifier.height(12.dp)); Label("Glass")
        G("Blur", "%.0f dp", s.panelBlur, s.navBlur, 0f..60f, setP = { s.panelBlur = it }, setN = { s.navBlur = it })
        G("Vibrancy", "%.2f×", s.vibrancy, s.navVibrancy, 0.5f..2.5f, setP = { s.vibrancy = it }, setN = { s.navVibrancy = it })
        G("Edge highlight", "%.0f%%", s.highlight, s.navHighlight, 0f..1f, 100f, { s.highlight = it }, { s.navHighlight = it })
        G("Refraction depth", "%.0f dp", s.refraction, s.navRefraction, 0f..48f, setP = { s.refraction = it }, setN = { s.navRefraction = it })
        G("Refraction strength", "%.0f dp", s.refractAmount, s.navRefractAmount, 0f..96f, setP = { s.refractAmount = it }, setN = { s.navRefractAmount = it })
        Spacer(Modifier.height(8.dp))
        val depth = if (scope == "nav" && s.navDepth >= 0) s.navDepth == 1 else s.depth
        ToggleRow(Icons.Rounded.Layers, "3D depth", "Glass bulges toward the edges", depth) { if (toPanels) s.depth = it; if (toNav) s.navDepth = if (it) 1 else 0 }
        Spacer(Modifier.height(8.dp))
        val disp = if (scope == "nav" && s.navDispersion >= 0) s.navDispersion == 1 else s.dispersion
        ToggleRow(Icons.Rounded.Gradient, "Chromatic dispersion", "Rainbow fringe where light bends", disp) { if (toPanels) s.dispersion = it; if (toNav) s.navDispersion = if (it) 1 else 0 }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Hint("Refraction needs Android 13. This phone shows frosted glass instead.")
    }

    Section("Navigation bar details")
    Panel(Modifier.fillMaxWidth()) {
        Label("Labels"); Spacer(Modifier.height(6.dp))
        Segmented(listOf("all" to "All", "selected" to "Selected", "none" to "Icons only"), s.navLabels) { s.navLabels = it }
        if (s.navMaterial == "liquid" && s.nav == "docked") Hint("Refraction needs rounded corners: the docked bar shows frosted glass. Pick Floating pill for liquid.")
    }

    Section("Text and spacing")
    Panel(Modifier.fillMaxWidth()) {
        SliderRow("Spacing", "%.0f dp".format(s.gap), s.gap, 4f..24f) { s.gap = it }
        SliderRow("Text size", "%.0f%%".format(s.textScale * 100), s.textScale, 0.85f..1.3f) { s.textScale = it }
        Spacer(Modifier.height(8.dp))
        Label("Number font"); Spacer(Modifier.height(6.dp))
        Segmented(listOf("condensed" to "Condensed", "regular" to "Regular", "mono" to "Mono"), s.numFont) { s.numFont = it }
    }

    Section("Tachometer")
    Panel(Modifier.fillMaxWidth()) {
        Label("Style"); Spacer(Modifier.height(6.dp))
        Segmented(listOf("arc" to "Compact", "large" to "Large", "bar" to "Shift bar", "digital" to "Digital"), s.gaugeStyle) { s.gaugeStyle = it }
        ToggleRow(Icons.Rounded.Speed, "Dials on tiles", "Off shows numbers only", s.tileDials) { s.tileDials = it }
        if (s.gaugeStyle == "arc" || s.gaugeStyle == "large") {
            SliderRow("Arc thickness", "%.0f%%".format(s.gaugeThickness * 100), s.gaugeThickness, 0.02f..0.14f) { s.gaugeThickness = it }
            SliderRow("Arc sweep", "%.0f°".format(s.gaugeSweep), s.gaugeSweep, 180f..300f) { s.gaugeSweep = it }
            Spacer(Modifier.height(8.dp))
            ToggleRow(Icons.Rounded.Straighten, "Tick marks", "Every 1,000 rpm", s.gaugeTicks) { s.gaugeTicks = it }
            Spacer(Modifier.height(8.dp))
            ToggleRow(Icons.Rounded.Numbers, "Numbers", "rpm × 1,000 around the arc", s.gaugeNumbers) { s.gaugeNumbers = it }
        }
        SliderRow("Scale max", "%,d rpm".format(s.gaugeMax), s.gaugeMax.toFloat(), 8000f..16000f, steps = 7) { s.gaugeMax = (it / 1000).toInt() * 1000 }
    }

    Section("Motion")
    Panel(Modifier.fillMaxWidth()) {
        ToggleRow(Icons.Rounded.Animation, "Animations", "Needle spring, shift flash, drifting glow", s.animations) { s.animations = it }
    }
}

/** Two rows: theme default + 12 presets + custom picker. */
@Composable
private fun AccentRows(sel: Int, set: (Int) -> Unit, onCustom: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Swatch(null, sel == 0) { set(0) }
        ACCENTS.take(7).forEach { c -> Swatch(c, sel == c.toArgb()) { set(c.toArgb()) } }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        ACCENTS.drop(7).forEach { c -> Swatch(c, sel == c.toArgb()) { set(c.toArgb()) } }
        val custom = sel != 0 && ACCENTS.none { it.toArgb() == sel }
        Box(Modifier.size(36.dp).clip(CircleShape)
            .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
            .border(if (custom) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
            .clickable(onClick = onCustom), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Colorize, "Custom color", Modifier.size(18.dp), tint = Color.White)
        }
    }
}

@Composable
private fun LabeledSwatch(label: String, c: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Swatch(c, false, size = 40, onClick = onClick)
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SliderRow(label: String, value: String, v: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, set: (Float) -> Unit) {
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label(label, Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelMedium)
    }
    Slider(v.coerceIn(range), set, valueRange = range, steps = steps)
}

/** Round color chip; null = "theme default". */
@Composable
private fun Swatch(c: Color?, selected: Boolean, size: Int = 36, onClick: () -> Unit) {
    val ring = MaterialTheme.colorScheme.onSurface
    Box(Modifier.size(size.dp).clip(CircleShape)
        .background(c ?: MaterialTheme.colorScheme.surfaceContainerHighest)
        .border(if (selected) 3.dp else 1.dp, if (selected) ring else ring.copy(alpha = 0.15f), CircleShape)
        .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        if (c == null) Icon(Icons.Rounded.FormatColorReset, "Theme default", Modifier.size(18.dp))
        else if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = onColor(c))
    }
}

/** HSV + alpha-free picker with hex entry. onPick(null) = back to automatic (when [allowDefault]). */
@Composable
fun ColorPickerDialog(initial: Color, allowDefault: Boolean, title: String = "Pick a color", onDismiss: () -> Unit, onPick: (Color?) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) } }
    var h by remember { mutableFloatStateOf(hsv[0]) }
    var sat by remember { mutableFloatStateOf(hsv[1]) }
    var v by remember { mutableFloatStateOf(hsv[2]) }
    val color = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, sat, v)))
    var hex by remember(color) { mutableStateOf("%06X".format(color.toArgb() and 0xFFFFFF)) }
    fun setFrom(c: Int) { val t = FloatArray(3); android.graphics.Color.colorToHSV(c, t); h = t[0]; sat = t[1]; v = t[2] }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(16.dp)).background(color))
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(hex, { t ->
                    // No uppercase() here: rewriting the keyboard's composing text drops letters ("ff00aa" became "FF00A").
                    hex = t.filter { it.uppercaseChar() in "0123456789ABCDEF" }.take(6)
                    if (hex.length == 6) setFrom(0xFF000000.toInt() or hex.toInt(16))
                }, singleLine = true, prefix = { Text("#") }, label = { Text("Hex") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                // Hue track painted with the spectrum so the slider reads as an unrolled color wheel.
                Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Brush.horizontalGradient(
                    (0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) })))
                Slider(h, { h = it }, valueRange = 0f..360f)
                Label("Saturation"); Slider(sat, { sat = it })
                Label("Brightness"); Slider(v, { v = it })
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ACCENTS.forEach { c -> Box(Modifier.size(22.dp).clip(CircleShape).background(c).clickable { setFrom(c.toArgb()) }) }
                }
            }
        },
        confirmButton = { TextButton({ onPick(color) }) { Text("Use") } },
        dismissButton = {
            Row {
                if (allowDefault) TextButton({ onPick(null) }) { Text("Automatic") }
                TextButton(onDismiss) { Text("Cancel") }
            }
        })
}
