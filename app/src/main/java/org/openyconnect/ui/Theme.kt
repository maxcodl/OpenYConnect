package org.openyconnect.ui

import android.graphics.Typeface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Border { NONE, LINE, GLASS }

/** Everything a ColorScheme can't express. Built from [Settings] in [OpenYTheme]. */
@Immutable
data class Style(
    val material: String = "solid",          // solid | frosted | liquid
    val panel: Color = Color.Unspecified,    // tint fill incl. alpha
    val blur: Dp = 0.dp,
    val border: Border = Border.NONE,
    val radius: Dp = 24.dp,
    val shadow: Float = 0f,
    val refraction: Dp = 16.dp,
    val refractAmount: Dp = 32.dp,
    val depth: Boolean = true,
    val dispersion: Boolean = false,
    val highlight: Float = 0.6f,
    val vibrancy: Float = 1.4f,
    val gap: Dp = 12.dp,
    val floatingNav: Boolean = false,
    val navLabels: String = "all",
    val warn: Color = Color(0xFFFFB020),
    val danger: Color = Color(0xFFFF3B30),
    val good: Color = Color(0xFF22C55E),
    val bg: String = "solid",
    val glow: List<Color> = emptyList(),
    val grad: List<Color> = emptyList(),
    val gradAngle: Float = 135f,
    val bgBlur: Dp = 0.dp,
    val bgDim: Float = 0f,
    val wallVer: Int = 0,
    val gaugeStyle: String = "arc",
    val tileDials: Boolean = true,
    val gaugeThickness: Float = 0.065f,
    val gaugeSweep: Float = 240f,
    val gaugeMax: Int = 12000,
    val gaugeTicks: Boolean = true,
    val gaugeNumbers: Boolean = true,
    val animations: Boolean = true,
    val light: Boolean = false,
) {
    val glassy get() = material != "solid"
}

val LocalStyle = staticCompositionLocalOf { Style() }
/** [LocalStyle] with the nav bar's own material/tint applied (Settings → Navigation bar). */
val LocalNavStyle = staticCompositionLocalOf { Style() }

private val racingDark = darkColorScheme(
    primary = Color(0xFF5C8DFF), onPrimary = Color(0xFF001A57), primaryContainer = Color(0xFF0A2A8C), onPrimaryContainer = Color(0xFFDCE4FF),
    secondary = Color(0xFF9DB4F2), secondaryContainer = Color(0xFF1A2B5C), tertiary = Color(0xFF29D3FF),
    background = Color(0xFF050B1E), onBackground = Color(0xFFEFF2FA),
    surface = Color(0xFF050B1E), onSurface = Color(0xFFEFF2FA), surfaceContainerLow = Color(0xFF0A1430), surfaceContainer = Color(0xFF0C1736),
    surfaceContainerHigh = Color(0xFF13214A), surfaceContainerHighest = Color(0xFF1A2B5C),
    onSurfaceVariant = Color(0xFF9FB0D9), outline = Color(0xFF34477D), outlineVariant = Color(0xFF1F2E5A),
)
private val racingLight = lightColorScheme(
    primary = Color(0xFF0B3FC8), onPrimary = Color.White, primaryContainer = Color(0xFFDDE5FF), onPrimaryContainer = Color(0xFF001550),
    secondary = Color(0xFF3C4E7F), secondaryContainer = Color(0xFFDDE3F1), tertiary = Color(0xFF006C8A),
    background = Color(0xFFF3F5FA), onBackground = Color(0xFF0B1226),
    surface = Color(0xFFF3F5FA), onSurface = Color(0xFF0B1226), surfaceContainerLow = Color(0xFFF8F9FD), surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE9EDF7), surfaceContainerHighest = Color(0xFFDDE3F1),
    onSurfaceVariant = Color(0xFF4A5675), outline = Color(0xFFB4BED6), outlineVariant = Color(0xFFD6DCEA),
)
private val neutralDark = darkColorScheme(
    primary = Color(0xFFFF5A45), onPrimary = Color(0xFF3B0700), primaryContainer = Color(0xFF5C1408), onPrimaryContainer = Color(0xFFFFDAD3),
    secondary = Color(0xFFC9C6C5), secondaryContainer = Color(0xFF2A2C32), tertiary = Color(0xFFFFB020),
    background = Color(0xFF0E0F12), onBackground = Color(0xFFF1F1F2),
    surface = Color(0xFF0E0F12), onSurface = Color(0xFFF1F1F2), surfaceContainerLow = Color(0xFF141518), surfaceContainer = Color(0xFF18191D),
    surfaceContainerHigh = Color(0xFF212328), surfaceContainerHighest = Color(0xFF2A2C32),
    onSurfaceVariant = Color(0xFF9A9CA4), outline = Color(0xFF45474F), outlineVariant = Color(0xFF2C2E35),
)
private val neutralLight = lightColorScheme(
    primary = Color(0xFFD12B16), onPrimary = Color.White, primaryContainer = Color(0xFFFFDAD3), onPrimaryContainer = Color(0xFF3B0700),
    secondary = Color(0xFF5B5E66), secondaryContainer = Color(0xFFE4E4E7), tertiary = Color(0xFF9A6700),
    background = Color(0xFFF4F4F5), onBackground = Color(0xFF111114),
    surface = Color(0xFFF4F4F5), onSurface = Color(0xFF111114), surfaceContainerLow = Color(0xFFF9F9FA), surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFEDEDEF), surfaceContainerHighest = Color(0xFFE4E4E7),
    onSurfaceVariant = Color(0xFF5B5E66), outline = Color(0xFFC0C1C6), outlineVariant = Color(0xFFDDDDE1),
)
private val monoDark = darkColorScheme(
    primary = Color(0xFFF5F5F5), onPrimary = Color.Black, primaryContainer = Color(0xFF262626), onPrimaryContainer = Color.White,
    secondary = Color(0xFFBDBDBD), secondaryContainer = Color(0xFF262626), tertiary = Color(0xFFBDBDBD),
    background = Color(0xFF0A0A0A), onBackground = Color(0xFFF5F5F5),
    surface = Color(0xFF0A0A0A), onSurface = Color(0xFFF5F5F5), surfaceContainerLow = Color(0xFF101010), surfaceContainer = Color(0xFF141414),
    surfaceContainerHigh = Color(0xFF1C1C1C), surfaceContainerHighest = Color(0xFF262626),
    onSurfaceVariant = Color(0xFF8F8F8F), outline = Color(0xFF3A3A3A), outlineVariant = Color(0xFF242424),
)
private val monoLight = lightColorScheme(
    primary = Color(0xFF111111), onPrimary = Color.White, primaryContainer = Color(0xFFE0E0E0), onPrimaryContainer = Color.Black,
    secondary = Color(0xFF555555), secondaryContainer = Color(0xFFE6E6E6), tertiary = Color(0xFF555555),
    background = Color(0xFFF5F5F5), onBackground = Color(0xFF111111),
    surface = Color(0xFFF5F5F5), onSurface = Color(0xFF111111), surfaceContainerLow = Color(0xFFFAFAFA), surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFEDEDED), surfaceContainerHighest = Color(0xFFE3E3E3),
    onSurfaceVariant = Color(0xFF5E5E5E), outline = Color(0xFFC4C4C4), outlineVariant = Color(0xFFDEDEDE),
)

private fun hsv(h: Float, s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))))

/** Full scheme from one color: same hue everywhere, saturation/brightness steps per role (tonal-palette style). */
fun seedScheme(seed: Color, dark: Boolean): ColorScheme {
    val f = FloatArray(3); android.graphics.Color.colorToHSV(android.graphics.Color.argb(255,
        (seed.red * 255).toInt(), (seed.green * 255).toInt(), (seed.blue * 255).toInt()), f)
    val h = f[0]; val s = f[1].coerceAtLeast(0.25f)
    val n = (s * 0.25f).coerceAtMost(0.18f) // neutral tint strength
    return if (dark) darkColorScheme(
        primary = hsv(h, s * 0.55f, 1f), onPrimary = hsv(h, s, 0.22f), primaryContainer = hsv(h, s * 0.8f, 0.42f), onPrimaryContainer = hsv(h, 0.12f, 1f),
        secondary = hsv(h, s * 0.25f, 0.85f), secondaryContainer = hsv(h, n * 1.4f, 0.24f), tertiary = hsv((h + 60) % 360, s * 0.5f, 0.95f),
        background = hsv(h, n * 1.2f, 0.06f), onBackground = hsv(h, 0.04f, 0.95f), surface = hsv(h, n * 1.2f, 0.06f), onSurface = hsv(h, 0.04f, 0.95f),
        surfaceContainerLow = hsv(h, n, 0.09f), surfaceContainer = hsv(h, n, 0.12f), surfaceContainerHigh = hsv(h, n, 0.16f), surfaceContainerHighest = hsv(h, n, 0.21f),
        onSurfaceVariant = hsv(h, 0.14f, 0.72f), outline = hsv(h, 0.2f, 0.38f), outlineVariant = hsv(h, 0.18f, 0.24f),
    ) else lightColorScheme(
        primary = hsv(h, s.coerceAtLeast(0.6f), 0.62f), onPrimary = Color.White, primaryContainer = hsv(h, 0.16f, 0.98f), onPrimaryContainer = hsv(h, s, 0.25f),
        secondary = hsv(h, s * 0.35f, 0.42f), secondaryContainer = hsv(h, 0.1f, 0.92f), tertiary = hsv((h + 60) % 360, s * 0.7f, 0.55f),
        background = hsv(h, 0.04f, 0.97f), onBackground = hsv(h, 0.3f, 0.1f), surface = hsv(h, 0.04f, 0.97f), onSurface = hsv(h, 0.3f, 0.1f),
        surfaceContainerLow = hsv(h, 0.02f, 0.99f), surfaceContainer = Color.White, surfaceContainerHigh = hsv(h, 0.05f, 0.94f), surfaceContainerHighest = hsv(h, 0.08f, 0.9f),
        onSurfaceVariant = hsv(h, 0.2f, 0.38f), outline = hsv(h, 0.12f, 0.75f), outlineVariant = hsv(h, 0.08f, 0.87f),
    )
}

/** AMOLED: true black base; containers stay slightly lifted (tinted by the palette) so panels still separate. */
private fun ColorScheme.amoled() = copy(
    background = Color.Black, surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = primary.copy(alpha = 0.03f).compositeOver(Color(0xFF040404)),
    surfaceContainer = primary.copy(alpha = 0.04f).compositeOver(Color(0xFF080809)),
    surfaceContainerHigh = primary.copy(alpha = 0.05f).compositeOver(Color(0xFF101012)),
    surfaceContainerHighest = primary.copy(alpha = 0.06f).compositeOver(Color(0xFF18181B)),
)

/** Number face for big readouts. Condensed bold reads best at a glance; tabular figures stop jitter. */
fun numericFamily(name: String): FontFamily = when (name) {
    "mono" -> FontFamily.Monospace
    "regular" -> FontFamily(Typeface.create("sans-serif-medium", Typeface.NORMAL))
    else -> FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD))
}
private val Display = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC))

private fun typography(num: FontFamily) = Typography().let { t ->
    fun TextStyle.n() = copy(fontFamily = num, fontFeatureSettings = "tnum")
    t.copy(
        displayLarge = t.displayLarge.n(), displayMedium = t.displayMedium.n(), displaySmall = t.displaySmall.n(),
        headlineLarge = t.headlineLarge.n(), headlineMedium = t.headlineMedium.n(), headlineSmall = t.headlineSmall.n(),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = t.labelSmall.copy(letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
    )
}
val Wordmark = TextStyle(fontFamily = Display, fontSize = 24.sp, letterSpacing = (-0.3).sp)

/** Blends every theme change over ~0.4 s (palette, mode, accent) instead of snapping. */
@Composable
private fun ColorScheme.animated(on: Boolean): ColorScheme {
    if (!on) return this
    @Composable fun a(c: Color) = androidx.compose.animation.animateColorAsState(c, androidx.compose.animation.core.tween(420), label = "theme").value
    return copy(
        primary = a(primary), onPrimary = a(onPrimary), primaryContainer = a(primaryContainer), onPrimaryContainer = a(onPrimaryContainer),
        secondaryContainer = a(secondaryContainer), tertiary = a(tertiary), background = a(background), onBackground = a(onBackground),
        surface = a(surface), onSurface = a(onSurface), onSurfaceVariant = a(onSurfaceVariant),
        surfaceContainerLow = a(surfaceContainerLow), surfaceContainer = a(surfaceContainer), surfaceContainerHigh = a(surfaceContainerHigh),
        surfaceContainerHighest = a(surfaceContainerHighest), outline = a(outline), outlineVariant = a(outlineVariant),
    )
}

/** Picks readable text for a fill color. */
fun onColor(c: Color) = if (c.luminance() > 0.5f) Color.Black else Color.White

/** Resolves palette × mode into a ColorScheme. Also used for preset swatches. */
@Composable
fun colorSchemeFor(palette: String, mode: String, seed: Int): ColorScheme {
    val dark = when (mode) { "light" -> false; "system" -> isSystemInDarkTheme(); else -> true }
    val ctx = LocalContext.current
    val cs = when (palette) {
        "monet" -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        "seed" -> seedScheme(Color(seed), dark)
        "neutral" -> if (dark) neutralDark else neutralLight
        "mono" -> if (dark) monoDark else monoLight
        else -> if (dark) racingDark else racingLight
    }
    return if (mode == "amoled") cs.amoled() else cs
}

@Composable
fun OpenYTheme(s: Settings, content: @Composable () -> Unit) {
    var colors = colorSchemeFor(s.palette, s.mode, s.seed)
    if (s.accent != 0) {
        val a = Color(s.accent)
        colors = colors.copy(primary = a, onPrimary = onColor(a), primaryContainer = a.copy(alpha = 0.25f).compositeOver(colors.surface),
            onPrimaryContainer = colors.onSurface, secondaryContainer = a.copy(alpha = 0.18f).compositeOver(colors.surface))
    }
    // Glass looks snap: a 0.4 s blend rebuilds every panel and the blurred background snapshot on each frame.
    colors = colors.animated(s.animations && s.material == "solid")
    val light = colors.background.luminance() > 0.5f
    val mono = s.palette == "mono"
    fun tintOf(t: String) = when (t) {
        "frost" -> Color.White
        "smoke" -> Color.Black
        "accent" -> colors.primary
        "custom" -> Color(s.tintColor)
        else -> colors.surfaceContainer
    }
    val tint = tintOf(s.panelTint)
    fun c(v: Int, d: Color) = if (v != 0) Color(v) else d
    val style = Style(
        material = s.material,
        panel = tint.copy(alpha = s.panelOpacity),
        blur = s.panelBlur.dp,
        border = when (s.border) { "line" -> Border.LINE; "glass" -> Border.GLASS; else -> Border.NONE },
        radius = s.radius.dp, shadow = s.shadow,
        refraction = s.refraction.dp, refractAmount = s.refractAmount.dp, depth = s.depth, dispersion = s.dispersion,
        highlight = s.highlight, vibrancy = s.vibrancy,
        gap = s.gap.dp, floatingNav = s.nav == "floating", navLabels = s.navLabels,
        warn = c(s.warnColor, if (mono) Color(0xFFBDBDBD) else if (s.palette == "monet") colors.tertiary else Color(0xFFFFB020)),
        danger = c(s.dangerColor, if (mono) colors.onSurface else if (s.palette == "monet") colors.error else Color(0xFFFF3B30)),
        good = c(s.goodColor, if (mono) Color(0xFFE0E0E0) else Color(0xFF22C55E)),
        bg = s.bg,
        glow = listOf(c(s.glowA, colors.primary), c(s.glowB, colors.tertiary), c(s.glowC, colors.primaryContainer)),
        grad = listOf(Color(s.gradA), Color(s.gradB), Color(s.gradC)), gradAngle = s.gradAngle,
        bgBlur = s.bgBlur.dp, bgDim = s.bgDim, wallVer = s.wallVer,
        gaugeStyle = s.gaugeStyle, tileDials = s.tileDials, gaugeThickness = s.gaugeThickness, gaugeSweep = s.gaugeSweep, gaugeMax = s.gaugeMax,
        gaugeTicks = s.gaugeTicks, gaugeNumbers = s.gaugeNumbers, animations = s.animations, light = light,
    )
    val d = LocalDensity.current
    val navStyle = style.copy(
        material = if (s.navMaterial == "panels") style.material else s.navMaterial,
        panel = if (s.navTint == "panels") style.panel else tintOf(s.navTint).copy(alpha = s.navOpacity),
        blur = if (s.navBlur >= 0f) s.navBlur.dp else style.blur,
        vibrancy = if (s.navVibrancy >= 0f) s.navVibrancy else style.vibrancy,
        highlight = if (s.navHighlight >= 0f) s.navHighlight else style.highlight,
        shadow = if (s.navShadow >= 0f) s.navShadow else style.shadow,
        refraction = if (s.navRefraction >= 0f) s.navRefraction.dp else style.refraction,
        refractAmount = if (s.navRefractAmount >= 0f) s.navRefractAmount.dp else style.refractAmount,
        radius = if (s.navRadius >= 0f) s.navRadius.dp else style.radius,
        depth = if (s.navDepth >= 0) s.navDepth == 1 else style.depth,
        dispersion = if (s.navDispersion >= 0) s.navDispersion == 1 else style.dispersion,
    )
    CompositionLocalProvider(LocalStyle provides style, LocalNavStyle provides navStyle, LocalDensity provides Density(d.density, d.fontScale * s.textScale)) {
        MaterialTheme(colorScheme = colors, typography = remember(s.numFont) { typography(numericFamily(s.numFont)) }, content = content)
    }
}
