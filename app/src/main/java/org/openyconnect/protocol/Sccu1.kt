package org.openyconnect.protocol

import java.time.LocalDateTime

/**
 * What the older unit type (Aerox 155; the stock app calls it SCCU1) wants from the phone: two short 0xA6 messages a
 * second instead of the R15M's 0x60/0x61/0x62, which it ignores. It shows the phone's battery and call/message icons;
 * there is no field for names, texts, music, weather or navigation. One instance per connection.
 */
class Sccu1 {
    private var statusCounter = 0
    private var noticeCounter = 0
    private var sent = 0
    private var offLeft = 0
    private var news = Notify.news

    /** 058A as for the R15M (see [PhoneStatus]), but with the lowest bit of the battery byte set. */
    fun status(now: LocalDateTime, batteryPct: Int): ByteArray = Codec.encode(MSG, statusCounter++ and 0xFF, Local(0x058A, byteArrayOf(
        (now.year shr 8).toByte(), now.year.toByte(), now.monthValue.toByte(), now.dayOfMonth.toByte(),
        now.hour.toByte(), now.minute.toByte(), now.second.toByte(), ((batteryPct.coerceIn(0, 100) shl 1) or 1).toByte())))

    /**
     * 058B: 2 bits each for incoming call, missed call and app notification (1 = on, 2 = off), as in [Notify.slotBytes].
     * A change is sent once, then zeros; switching the call icon off is repeated in case one message is lost.
     * The missed-call icon is never lit: it would stay until the rider dismisses the notification on the phone.
     * The remaining bits are further apps, not the R15M's slots.
     */
    fun notices(): ByteArray {
        val slots = Notify.slotBytes()[0].toInt() and 0xCC
        val seen = Notify.news
        var out = 0
        val call = slots and CALL
        if (call == RINGING) { offLeft = 0; if (sent and CALL != RINGING) out = RINGING }
        else {
            if (call != sent and CALL) offLeft = 3
            if (offLeft > 0) { offLeft--; out = CALLS_OFF }
        }
        if (slots and APP != sent and APP || seen != news) out = out or (slots and APP)
        sent = slots; news = seen
        return Codec.encode(MSG, noticeCounter++ and 0xFF, Local(0x058B, byteArrayOf(out.toByte(), 0)))
    }

    companion object {
        const val MSG = 0xA6
        private const val CALL = 0xC0; private const val RINGING = 0x40; private const val CALLS_OFF = 0xA0; private const val APP = 0x0C
        const val INTERVAL_MS = 1000L

        /** The unit's ID starts with its type: 0000 is this one, 0008 the R15M's (SCCU2). */
        fun uses(ccuId: String) = ccuId.startsWith("0000")
    }
}
