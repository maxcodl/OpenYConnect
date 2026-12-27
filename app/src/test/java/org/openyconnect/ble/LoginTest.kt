package org.openyconnect.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openyconnect.protocol.Frame
import org.openyconnect.protocol.Local

class LoginTest {
    private val login = Login()
    private fun reply(flag: Int) = Frame(0x5A, listOf(Local(0x7F01, byteArrayOf(flag.toByte()))), 0)

    @Test fun sentOnceNotificationsAndPacketSizeAreReady() {
        login.notificationsOn()
        assertTrue(login.packetSizeKnown())
        assertFalse(login.packetSizeKnown()) // the size can be reported again later
    }

    @Test fun notSentBeforeNotificationsAreOn() { // a link that was still open reports its size at once
        assertFalse(login.packetSizeKnown())
        login.notificationsOn()
        assertTrue(login.packetSizeKnown())
    }

    @Test fun acceptedByTheReply() {
        assertFalse(login.accepts(reply(0)))
        assertTrue(login.accepts(reply(1)))
        assertFalse(login.accepts(reply(1))) // reported once
    }

    @Test fun engineDataMeansAlreadyLoggedIn() { // the CCU doesn't answer a second login on an open link
        for (type in listOf(0x55, 0x56, 0x6B, 0x6C)) assertTrue(Login().accepts(Frame(type, emptyList(), 0)))
        assertEquals(false, Login().accepts(Frame(0x59, emptyList(), 0)))
    }

    @Test fun notSentWhenAlreadyIn() {
        login.accepts(Frame(0x55, emptyList(), 0)); login.notificationsOn()
        assertFalse(login.packetSizeKnown())
    }
}
