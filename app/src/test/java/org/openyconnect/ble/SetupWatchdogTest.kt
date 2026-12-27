package org.openyconnect.ble

import org.junit.Assert.assertEquals
import org.junit.Test

class SetupWatchdogTest {
    private val pending = ArrayList<Pair<Long, () -> Unit>>()
    private val failures = ArrayList<String>()
    private val dog = SetupWatchdog({ ms, run -> pending += ms to run }, failures::add)
    private fun elapse() = pending.toList().also { pending.clear() }.forEach { it.second() }

    @Test fun firesOnceWhenSetupStalls() {
        dog.arm(30_000, "setup timed out")
        assertEquals(30_000L, pending.single().first)
        elapse()
        assertEquals(listOf("setup timed out"), failures)
    }

    @Test fun silentOnceSetupFinished() {
        dog.arm(30_000, "setup timed out")
        dog.disarm()
        elapse()
        assertEquals(emptyList<String>(), failures)
    }

    @Test fun rearmingReplacesTheEarlierDeadline() {
        dog.arm(30_000, "setup timed out")
        dog.arm(6_000, "auth timed out")
        elapse()
        assertEquals(listOf("auth timed out"), failures)
    }
}
