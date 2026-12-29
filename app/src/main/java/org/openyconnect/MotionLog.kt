package org.openyconnect

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import org.openyconnect.protocol.BumpWatch
import org.openyconnect.protocol.MotionBlock

/**
 * Records the phone's accelerometer (kind 1, m/s² x 200, with gravity) and gyroscope (kind 2, rad/s x 900) while the
 * engine runs, about 100 times a second, for working out how potholes and speed breakers look, if [save] is given.
 * Reports knocks to [bump] as it goes. Both are called on this class's own thread.
 */
class MotionLog(ctx: Context, private val save: ((Long, ByteArray) -> Unit)?, private val bump: (Long, Double) -> Unit) : SensorEventListener {
    private val sensors = ctx.getSystemService(SensorManager::class.java)
    private val thread = HandlerThread("motion").apply { start() }
    private val accel = MotionBlock(1, 200)
    private val gyro = MotionBlock(2, 900)
    private val watch = BumpWatch()
    private val bootMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    init {
        // The sensor collects a second by itself, so the phone isn't woken for every sample.
        for (type in listOfNotNull(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE.takeIf { save != null })) sensors.getDefaultSensor(type)?.let {
            sensors.registerListener(this, it, 10_000, 1_000_000, Handler(thread.looper))
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        val ms = bootMs + e.timestamp / 1_000_000; val (x, y, z) = e.values
        val isGyro = e.sensor.type == Sensor.TYPE_GYROSCOPE
        if (!isGyro) watch.add(ms, x, y, z)?.let { bump(it.first, it.second) }
        if (save != null) (if (isGyro) gyro else accel).add(ms, x, y, z)?.let { save(it.first, it.second) }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** Saves the last part second, then calls [then]. */
    fun stop(then: () -> Unit) {
        sensors.unregisterListener(this)
        Handler(thread.looper).post {
            listOf(accel, gyro).forEach { b -> b.take()?.let { save?.invoke(it.first, it.second) } }
            then(); thread.quitSafely()
        }
    }

    companion object {
        @Volatile private var shared: RawLog? = null
        fun store(ctx: Context) = shared ?: synchronized(this) { shared ?: RawLog(ctx.getDatabasePath("motion.db"), 500_000_000).also { shared = it } }
    }
}
