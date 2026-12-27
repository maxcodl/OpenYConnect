package org.openyconnect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoStartTest {
    private val boot = "android.intent.action.BOOT_COMPLETED"
    private val updated = "android.intent.action.MY_PACKAGE_REPLACED"

    @Test fun startsForAPairedBikeAfterBootOrUpdate() {
        assertTrue(AutoStart.shouldStart(boot, paired = true, autoConnect = true, bluetoothAllowed = true))
        assertTrue(AutoStart.shouldStart(updated, paired = true, autoConnect = true, bluetoothAllowed = true))
    }

    @Test fun staysOffWhenTheRiderPressedStop() =
        assertFalse(AutoStart.shouldStart(boot, paired = true, autoConnect = false, bluetoothAllowed = true))

    @Test fun staysOffWithoutAPairedBike() =
        assertFalse(AutoStart.shouldStart(boot, paired = false, autoConnect = true, bluetoothAllowed = true))

    @Test fun staysOffWithoutBluetoothPermission() =
        assertFalse(AutoStart.shouldStart(boot, paired = true, autoConnect = true, bluetoothAllowed = false))

    @Test fun ignoresOtherBroadcasts() =
        assertFalse(AutoStart.shouldStart("something.else", paired = true, autoConnect = true, bluetoothAllowed = true))
}
