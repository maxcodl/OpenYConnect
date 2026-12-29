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
    private var news = Notify.news

    /** 058A as for the R15M (see [PhoneStatus]), but with the lowest bit of the battery byte set. */
    fun status(now: LocalDateTime, batteryPct: Int): ByteArray = Codec.encode(MSG, statusCounter++ and 0xFF, Local(0x058A, byteArrayOf(
        (now.year shr 8).toByte(), now.year.toByte(), now.monthValue.toByte(), now.dayOfMonth.toByte(),
        now.hour.toByte(), now.minute.toByte(), now.second.toByte(), ((batteryPct.coerceIn(0, 100) shl 1) or 1).toByte())))

    /**
     * 058B: 2 bits each for incoming call, missed call and app notification (1 = on, 2 = off), as in [Notify.slotBytes].
     * Like the stock app each change is sent once, then zeros. The remaining bits are further apps, not the R15M's slots.
     */
    fun notices(): ByteArray {
        val slots = Notify.slotBytes()[0].toInt() and 0xFC
        val seen = Notify.news
        var out = 0
        for (mask in intArrayOf(0xC0, 0x30, 0x0C)) {
            val again = mask == 0x0C && seen != news
            if (slots and mask != sent and mask || again) out = out or (slots and mask)
        }
        sent = slots; news = seen
        return Codec.encode(MSG, noticeCounter++ and 0xFF, Local(0x058B, byteArrayOf(out.toByte(), 0)))
    }

    companion object {
        const val MSG = 0xA6
        const val INTERVAL_MS = 1000L

        /** The unit's ID starts with its type: 0000 is this one, 0008 the R15M's (SCCU2). */
        fun uses(ccuId: String) = ccuId.startsWith("0000")
    }
}
