package org.openyconnect.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime

class Sccu1Test {
    @Before fun clean() { Notify.reset(); Notify.connected = true }

    private fun flags(f: ByteArray) = Codec.decode(f).also { assertEquals(0xA6, it.type) }.local(0x058B)!!.data.hex()

    @Test fun theUnitIdTellsTheType() {
        assertEquals(true, Sccu1.uses("00001234567890"))
        assertEquals(false, Sccu1.uses("00081234567890"))
    }

    @Test fun clockAndBattery() {
        val f = Sccu1().status(LocalDateTime.of(2026, 12, 28, 18, 30, 45), 43)
        // Battery % in the upper 7 bits; the lowest bit is always set for this unit.
        assertArrayEquals(Codec.encode(0xA6, 0, Local(0x058A, "07 EA 0C 1C 12 1E 2D 57".unhex())), f)
    }

    @Test fun eachMessageKindHasItsOwnCounter() {
        val s = Sccu1(); val now = LocalDateTime.now()
        s.status(now, 50); s.notices(); s.notices()
        assertEquals(1, Codec.decode(s.status(now, 50)).counter)
        assertEquals(2, Codec.decode(s.notices()).counter)
    }

    private fun Sccu1.next(n: Int) = List(n) { flags(notices()) }
    private val off = listOf("A0 00", "A0 00", "A0 00", "00 00") // call and missed call off, three times in case one is lost

    @Test fun theCallIconGoesOffWhenTheCallIsAnsweredAndWhenItEnds() {
        val s = Sccu1()
        assertEquals(listOf("00 00"), s.next(1))
        Notify.callState(1, now = 0)
        assertEquals(listOf("40 00", "00 00"), s.next(2))
        Notify.callState(2)
        assertEquals(off, s.next(4))
        Notify.callState(0)
        assertEquals(off, s.next(4))
    }

    @Test fun aMissedOrRejectedCallLeavesNoIcon() {
        val s = Sccu1()
        Notify.callState(1, now = 0); s.next(1)
        Notify.callState(0); Notify.missedCall(true)
        assertEquals(off, s.next(4))
        Notify.missedCall(true); Notify.missedCall(false)
        assertEquals(listOf("00 00"), s.next(1))
    }

    @Test fun aNewCallStopsSwitchingOff() {
        val s = Sccu1()
        Notify.callState(1, now = 0); s.next(1); Notify.callState(0); s.next(1)
        Notify.callState(1, now = 0)
        assertEquals(listOf("40 00", "00 00"), s.next(2))
    }

    @Test fun everyNewMessageIsReported() {
        val s = Sccu1()
        Notify.message("com.whatsapp", "WhatsApp", "A", "one")
        assertEquals("04 00", flags(s.notices()))
        assertEquals("00 00", flags(s.notices()))
        Notify.message("com.whatsapp", "WhatsApp", "A", "two")
        assertEquals("04 00", flags(s.notices()))
        Notify.messageRemoved("com.whatsapp")
        assertEquals("08 00", flags(s.notices()))
    }
}
