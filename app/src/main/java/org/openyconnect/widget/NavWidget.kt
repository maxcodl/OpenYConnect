package org.openyconnect.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.location.LocationManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.unit.ColorProvider
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openyconnect.GNav
import org.openyconnect.MyLocation
import org.openyconnect.NaviActivity
import org.openyconnect.protocol.NaviState
import java.net.URL
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/** Home-screen widget: map tile around the rider plus the next turn and ETA while navigating. Tap opens the nav screen. */
class NavWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val tile = withContext(Dispatchers.IO) { runCatching { mapTile(context) }.getOrNull() }
        val step = NaviState.step
        val title = if (GNav.guiding) step?.instruction?.ifEmpty { "Continue" } ?: "Navigating" else "Where to?"
        val sub = if (GNav.guiding) listOfNotNull(GNav.destination, step?.let { "%.1f km · %d min".format(it.destMeters / 1000.0, (it.destSeconds + 59) / 60) }).joinToString(" · ")
            else "Tap to search and navigate"
        provideContent {
            Box(GlanceModifier.fillMaxSize().cornerRadius(24.dp).background(ColorProvider(Color(0xFF1B1B1F))).clickable(actionStartActivity(android.content.Intent(context, NaviActivity::class.java))),
                contentAlignment = Alignment.BottomStart) {
                if (tile != null) Image(ImageProvider(tile), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Column(GlanceModifier.fillMaxWidth().background(ColorProvider(Color(0xCC000000))).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(title, style = TextStyle(color = ColorProvider(Color.White), fontSize = 16.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    Text(sub, style = TextStyle(color = ColorProvider(Color(0xFFCCCCCC)), fontSize = 12.sp), maxLines = 1)
                }
            }
        }
    }

    /** One OSM raster tile (zoom 15) around the last known position with our dot drawn on it; dimmed when the system is dark. */
    private fun mapTile(ctx: Context): Bitmap? {
        val l = ctx.getSystemService(LocationManager::class.java).getLastKnownLocation(LocationManager.FUSED_PROVIDER) ?: return null
        val n = 1 shl 15; val lat = Math.toRadians(l.latitude)
        val fx = (l.longitude + 180) / 360 * n; val fy = (1 - ln(tan(lat) + 1 / Math.cos(lat)) / PI) / 2 * n
        val c = URL("https://tile.openstreetmap.org/15/${floor(fx).toInt()}/${floor(fy).toInt()}.png").openConnection()
        c.setRequestProperty("User-Agent", ctx.packageName); c.connectTimeout = 8000; c.readTimeout = 8000
        val raw = c.getInputStream().use { BitmapFactory.decodeStream(it) } ?: return null
        val out = Bitmap.createBitmap(raw.width, raw.height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out); val dark = ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        cv.drawBitmap(raw, 0f, 0f, Paint().apply { if (dark) colorFilter = DARK })
        val dot = MyLocation.dot(0xFF4C8DFF.toInt(), 72)
        cv.drawBitmap(dot, ((fx - floor(fx)) * raw.width).toFloat() - 36, ((fy - floor(fy)) * raw.height).toFloat() - 36, null)
        return out
    }

    companion object {
        private val DARK = ColorMatrixColorFilter(ColorMatrix().apply {
            setSaturation(0f)
            postConcat(ColorMatrix(floatArrayOf(-0.38f, 0f, 0f, 0f, 125f, 0f, -0.38f, 0f, 0f, 125f, 0f, 0f, -0.37f, 0f, 130f, 0f, 0f, 0f, 1f, 0f)))
        })
        private var last = 0L

        /** Redraws the widget, at most every 20 s (guidance ticks every second). */
        fun poke(ctx: Context) {
            val now = System.currentTimeMillis()
            if (now - last < 20_000) return
            last = now
            val app = ctx.applicationContext
            CoroutineScope(Dispatchers.Default).launch { NavWidget().updateAll(app) }
        }
    }
}

class NavWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NavWidget()
}
