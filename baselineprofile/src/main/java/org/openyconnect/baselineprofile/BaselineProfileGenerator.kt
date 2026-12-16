package org.openyconnect.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Startup plus a pass through every tab: the code these touch gets precompiled at install. */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = "org.openyconnect") {
        // Grant up front so the launch-time permission dialog doesn't cover the UI.
        for (p in listOf("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS", "READ_PHONE_STATE",
            "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"))
            device.executeShellCommand("pm grant $packageName android.permission.$p")
        pressHome()
        startActivityAndWait()
        for (tab in listOf("Trips", "Fuel", "Bike", "Settings", "Ride", "Trips", "Settings", "Ride")) {
            device.wait(Until.findObject(By.desc(tab)), 3_000)?.click()
            // Let the tab slide finish: the outgoing screen's list goes stale mid-transition.
            Thread.sleep(600)
            device.waitForIdle()
            // Scroll down and back so list/card code paths are recorded too. Re-find each time.
            for (dir in listOf(Direction.DOWN, Direction.UP)) {
                runCatching { device.findObject(By.scrollable(true))?.fling(dir) }
                device.waitForIdle()
            }
        }
    }
}
