package org.openyconnect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import kotlin.math.abs

/** Rider position plus compass azimuth (true north). [onChange] fires at most ~15 Hz. */
class MyLocation(private val ctx: Context, private val onChange: () -> Unit) : LocationListener, SensorEventListener {
    var loc: Location? = null; private set
    private var azimuth = 0f
    private var lastCall = 0L

    /** Degrees clockwise from north: GPS course while moving, compass when slow or stopped. */
    val heading get() = loc?.takeIf { it.hasBearing() && it.speed >= 2f }?.bearing ?: azimuth

    fun start() {
        val lm = ctx.getSystemService(LocationManager::class.java)
        val p = if (LocationManager.FUSED_PROVIDER in lm.allProviders) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER
        runCatching {
            loc = lm.getLastKnownLocation(p)
            lm.requestLocationUpdates(p, 1000, 0f, this)
        }
        val sm = ctx.getSystemService(SensorManager::class.java)
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        ctx.getSystemService(LocationManager::class.java).removeUpdates(this)
        ctx.getSystemService(SensorManager::class.java).unregisterListener(this)
    }

    override fun onLocationChanged(l: Location) { loc = l; onChange() }

    private val rot = FloatArray(9); private val ori = FloatArray(3)
    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        SensorManager.getOrientation(rot, ori)
        val decl = loc?.let { GeomagneticField(it.latitude.toFloat(), it.longitude.toFloat(), it.altitude.toFloat(), System.currentTimeMillis()).declination } ?: 0f
        val az = (Math.toDegrees(ori[0].toDouble()).toFloat() + decl + 360f) % 360f
        var d = az - azimuth; if (d > 180) d -= 360; if (d < -180) d += 360
        if (abs(d) < 1.5f) return
        azimuth = (azimuth + d * 0.35f + 360f) % 360f // low-pass
        val now = SystemClock.uptimeMillis()
        if (now - lastCall >= 66) { lastCall = now; onChange() }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    companion object {
        /** Theme-coloured location dot with a soft heading beam pointing up (rotate the marker to turn it). */
        fun dot(color: Int, px: Int = 192): Bitmap {
            val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val m = px / 2f
            // beam: a wide wedge fading out from the dot
            p.shader = android.graphics.RadialGradient(m, m, m, intArrayOf((color and 0x00FFFFFF) or 0xB0000000.toInt(), (color and 0x00FFFFFF) or 0x00000000), floatArrayOf(0.1f, 1f), android.graphics.Shader.TileMode.CLAMP)
            c.drawArc(0f, 0f, px.toFloat(), px.toFloat(), -90f - 38f, 76f, true, p)
            p.shader = null
            p.color = 0x40000000; c.drawCircle(m, m + px * 0.012f, px * 0.115f, p)
            p.color = 0xFFFFFFFF.toInt(); c.drawCircle(m, m, px * 0.105f, p)
            p.color = color; c.drawCircle(m, m, px * 0.075f, p)
            return b
        }

        /** Destination pin in the theme colour. */
        fun pin(color: Int, px: Int = 96): Bitmap {
            val b = Bitmap.createBitmap(px, px * 3 / 2, Bitmap.Config.ARGB_8888)
            val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val m = px / 2f; val r = px * 0.45f
            p.color = color
            c.drawPath(Path().apply { moveTo(m, px * 1.5f); lineTo(m - r * 0.8f, m + r * 0.6f); lineTo(m + r * 0.8f, m + r * 0.6f); close() }, p)
            c.drawCircle(m, m, r, p)
            p.color = 0xFFFFFFFF.toInt(); c.drawCircle(m, m, r * 0.4f, p)
            return b
        }
    }
}
