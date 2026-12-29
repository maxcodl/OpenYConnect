package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class HealthWatchTest {
    private val fine = Telemetry(rpm = 3000, kmh = 30, coolant = 85, volts = 14.2, fresh = true)

    /** Alerts raised while [t] is sent twice a second for [seconds]. */
    private fun HealthWatch.send(t: Telemetry, from: Int, seconds: Int) =
        (from * 2..(from + seconds) * 2).flatMap { check(t, it * 500L) }

    @Test fun aHealthyRideIsQuiet() = assertEquals(emptyList<Health>(), HealthWatch().send(fine, 0, 600))

    @Test fun overheatingAlertsOnceARide() {
        val w = HealthWatch()
        assertEquals(listOf(Health.HOT), w.send(fine.copy(coolant = 112), 0, 60))
        w.send(fine, 60, 60)
        assertEquals(emptyList<Health>(), w.send(fine.copy(coolant = 112), 120, 60))
    }

    @Test fun oneOddReadingIsIgnored() {
        val w = HealthWatch()
        assertEquals(emptyList<Health>(), w.send(fine.copy(coolant = 140), 0, 1) + w.send(fine, 2, 10) + w.send(fine.copy(coolant = 140), 12, 1))
    }

    @Test fun heatAfterSwitchingTheEngineOffIsNormal() =
        assertEquals(emptyList<Health>(), HealthWatch().send(fine.copy(rpm = 0, coolant = 112), 0, 60))

    @Test fun batteryNotChargingAlertsWithTheEngineRunning() {
        assertEquals(listOf(Health.NOT_CHARGING), HealthWatch().send(fine.copy(volts = 12.4), 0, 60))
        assertEquals(emptyList<Health>(), HealthWatch().send(fine.copy(volts = 12.4), 0, 20)) // just started
        assertEquals(emptyList<Health>(), HealthWatch().send(fine.copy(rpm = 0, volts = 12.4), 0, 240)) // ignition only
    }

    @Test fun aFaultAlertsAlsoWithTheEngineOff() =
        assertEquals(listOf(Health.FAULT), HealthWatch().send(fine.copy(rpm = 0, faults = 1), 0, 30))

    @Test fun ignitionLeftOnAlertsAfterFiveMinutes() {
        val w = HealthWatch(); val off = fine.copy(rpm = 0, kmh = 0)
        assertEquals(emptyList<Health>(), w.send(off, 0, 299))
        assertEquals(listOf(Health.LEFT_ON), w.send(off, 299, 900)) // once, not every five minutes
    }

    @Test fun ignitionLeftOnAlertsAgainAfterTheEngineRan() {
        val w = HealthWatch(); val off = fine.copy(rpm = 0, kmh = 0)
        w.send(off, 0, 400)
        assertEquals(emptyList<Health>(), w.send(fine, 401, 60))
        assertEquals(listOf(Health.LEFT_ON), w.send(off, 462, 400))
    }

    @Test fun aPauseInTheDataStartsTheCountAgain() {
        val w = HealthWatch(); val low = fine.copy(volts = 12.4)
        assertEquals(emptyList<Health>(), w.send(low, 0, 20) + w.send(low, 100, 20))
    }

    @Test fun theFaultCountIsRead() {
        val d = ByteArray(33).also { it[23] = 2; it[24] = 0x01; it[25] = 0x18 }
        val t = Telemetry().update(Frame(0x55, listOf(Local(0x0001, d)), 0))
        assertEquals(2, t.faults); assertEquals("0118", t.faultCode)
    }

    private fun lamp(type: Int, hex: String) = Telemetry(fresh = true).update(Frame(type, listOf(Local(0x023A, hex.unhex())), 0)).warningLamp

    @Test fun theWarningLampIsReadFromTheAeroxOnly() { // the R15M uses this field for something else
        assertEquals(true, lamp(0x56, "00 01")); assertEquals(true, lamp(0x56, "01 00"))
        assertEquals(false, lamp(0x56, "00 00")); assertEquals(false, lamp(0x6C, "00 01"))
    }

    @Test fun aLastingWarningLampAlerts() {
        assertEquals(listOf(Health.FAULT), HealthWatch().send(fine.copy(warningLamp = true), 0, 30))
        // Seen on 2026-12-28: lit for 5 s around switching the ignition off, without a fault.
        assertEquals(emptyList<Health>(), HealthWatch().send(fine.copy(rpm = 0, warningLamp = true), 0, 6))
    }
}
