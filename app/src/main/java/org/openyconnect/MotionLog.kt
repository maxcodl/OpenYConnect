package org.openyconnect

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import org.openyconnect.protocol.MotionBlock

/**
 * Records the phone's accelerometer (kind 1, m/s² x 200, with gravity) and gyroscope (kind 2, rad/s x 900) while the
 * engine runs, about 100 times a second. Only for working out how potholes and speed breakers look; nothing in the app
 * reads it. Follows the raw recording switch.
 */
class MotionLog(ctx: Context, private val save: (Long, ByteArray) -> Unit) : SensorEventListener {
    private val sensors = ctx.getSystemService(SensorManager::class.java)
    private val thread = HandlerThread("motion").apply { start() }
    private val accel = MotionBlock(1, 200)
    private val gyro = MotionBlock(2, 900)
    private val bootMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    init {
        // The sensor collects a second by itself, so the phone isn't woken for every sample.
        for (type in listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE)) sensors.getDefaultSensor(type)?.let {
            sensors.registerListener(this, it, 10_000, 1_000_000, Handler(thread.looper))
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        val block = if (e.sensor.type == Sensor.TYPE_GYROSCOPE) gyro else accel
        block.add(bootMs + e.timestamp / 1_000_000, e.values[0], e.values[1], e.values[2])?.let { save(it.first, it.second) }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** Saves the last part second, then calls [then]. */
    fun stop(then: () -> Unit) {
        sensors.unregisterListener(this)
        Handler(thread.looper).post {
            listOf(accel, gyro).forEach { b -> b.take()?.let { save(it.first, it.second) } }
            then(); thread.quitSafely()
        }
    }

    companion object {
        @Volatile private var shared: RawLog? = null
        fun store(ctx: Context) = shared ?: synchronized(this) { shared ?: RawLog(ctx.getDatabasePath("motion.db"), 500_000_000).also { shared = it } }
    }
}
