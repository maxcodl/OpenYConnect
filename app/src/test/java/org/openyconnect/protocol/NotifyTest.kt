package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class NotifyTest {
    @Test fun repostedNotificationAlertsOnce() {
        Notify.reset(); Notify.connected = true
        val events = mutableListOf<String>()
        Notify.onEvent = { events += it }
        Notify.message("com.whatsapp", "WhatsApp", "A", "hi", now = 1_000)
        Notify.message("com.whatsapp", "WhatsApp", "A", "hi", now = 1_001)    // same post twice
        Notify.message("com.whatsapp", "WhatsApp", "A", "hi", now = 7_000)    // re-post seconds later
        Notify.message("com.whatsapp", "WhatsApp", "A", "next", now = 8_000)  // new text
        Notify.message("com.whatsapp", "WhatsApp", "A", "next", now = 70_000) // same text a minute later = new message
        Notify.onEvent = null
        assertEquals(3, events.size)
    }

    private fun slot(n: Int, now: Long = 100_000): Int { // 1-based slot from the 0x62 bytes
        val b = Notify.slotBytes(now); val i = n - 1
        return (b[i / 4].toInt() shr (6 - 2 * (i % 4))) and 3
    }

    @Test fun rejectedCallLeavesNoMissedIcon() {
        Notify.reset(); Notify.connected = true
        Notify.caller("Ann"); Notify.callState(1, now = 0); Notify.callState(0, now = 5_000)
        assertEquals(2, slot(1)); assertEquals(0, slot(2))
    }

    @Test fun dialerMissedNotificationSetsAndClearsIcon() {
        Notify.reset(); Notify.connected = true
        Notify.callState(1, now = 0); Notify.callState(0, now = 5_000)
        Notify.missedCall(true); assertEquals(1, slot(2))
        Notify.missedCall(false); assertEquals(2, slot(2))
    }

    @Test fun ringingWaitsUpTo1500msForCaller() {
        Notify.reset(); Notify.connected = true
        Notify.callState(1, now = 0)
        assertEquals(0, slot(1, now = 500))   // no name yet: hold
        assertEquals(1, slot(1, now = 1_600)) // gave up waiting
        Notify.caller("Ann")
        assertEquals(1, slot(1, now = 600))   // name in: ring at once
    }

    @Test fun emojiStrippedForDash() {
        assertEquals("Voice message (0:06)", Notify.dashText("🎤 Voice message (0:06)"))
        assertEquals("ok", Notify.dashText("ok ❤️"))
        assertEquals("Malayalam ok: മ", Notify.dashText("Malayalam ok: മ"))
    }

    @Test fun invisibleAndSymbolCharsDropped() {
        assertEquals("Voice message", Notify.dashText("‎‪① Voice message‏"))
        assertEquals("it's - ok...", Notify.dashText("it’s – ok…"))
    }

    @Test fun callKeepsNameAndNumber() {
        Notify.reset(); Notify.connected = true
        Notify.numberOf = { "+919876543210" }
        Notify.callState(1, now = 0)
        Notify.caller("Ann")
        val f = Notify.telFrame(0)
        Notify.numberOf = null
        val hex = f.joinToString("") { "%02X".format(it) }
        assertEquals(false, hex.contains("002B003900310039")) // saved contact: no number on the dash
        assertEquals(true, hex.contains("0041006E006E"))     // "Ann" in the name field
    }

    @Test fun videoCallIsLabelledAndClearedAtTheEnd() {
        Notify.reset(); Notify.connected = true
        Notify.callVideo = true
        Notify.callState(1, now = 0)
        Notify.caller("Ann")
        val hex = Notify.telFrame(0).joinToString("") { "%02X".format(it) }
        assertEquals(true, hex.contains("0056006900640065006F003A0020")) // "Video: " ahead of the name
        Notify.callState(0)
        assertEquals(false, Notify.callVideo)
    }

    @Test fun nothingQueuedWhileDisconnected() {
        Notify.reset(); Notify.connected = false
        Notify.message("com.whatsapp", "WhatsApp", "A", "hi")
        Notify.callState(1)
        assertEquals(0, slot(1)); assertEquals(0, slot(3))
    }

    @Test fun logHoldsNoNamesNumbersOrMessageText() {
        val log = StringBuilder()
        Notify.reset(); Notify.connected = true; Notify.onEvent = { log.append(it) }
        try {
            Notify.message("com.whatsapp", "WhatsApp", "Asha Rao", "meet at nine")
            Notify.callState(1); Notify.caller("Asha Rao"); Notify.dialerCaller("+911234567890", "")
        } finally { Notify.onEvent = null; Notify.connected = false }
        assertEquals(emptyList<String>(), listOf("Asha", "meet", "12345").filter { it in log })
        assertEquals(true, "WhatsApp" in log)
    }
}
