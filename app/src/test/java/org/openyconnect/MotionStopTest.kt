package org.openyconnect

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.openyconnect.protocol.Frame
import org.openyconnect.protocol.Local
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSensor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MotionStopTest {
    private val app = RuntimeEnvironment.getApplication()
    @After fun close() { RideDb.close(); Bike.current = null }

    @Test fun sensorsStopWhenRecordingIsSwitchedOffMidRide() {
        val sensors = shadowOf(app.getSystemService(Context.SENSOR_SERVICE) as SensorManager)
        sensors.addSensor(ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER))
        val service = Robolectric.buildService(BikeService::class.java).create().get()
        val engine = Frame(0x55, listOf(Local(0x0001, ByteArray(33).also { it[0] = 0x10 })), 0) // 4,096 rpm
        fun listening() = sensors.listeners.any { it is MotionLog }
        fun bumps(on: Boolean) = app.getSharedPreferences("bike", Context.MODE_PRIVATE).edit().putBoolean("findBumps", on).commit()
        bumps(false); RawLog.enable(app, true); service.onFrame(engine)
        assertEquals(true, listening())
        RawLog.enable(app, false); service.onFrame(engine)
        assertEquals(false, listening())
        bumps(true); service.onFrame(engine) // finding bumps needs the sensor, recording or not
        assertEquals(true, listening())
        bumps(false); service.onFrame(engine)
        assertEquals(false, listening())
    }
}
