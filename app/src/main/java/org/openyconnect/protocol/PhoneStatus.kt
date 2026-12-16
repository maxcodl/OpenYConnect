package org.openyconnect.protocol

import java.time.LocalDateTime

/**
 * SCCU2 periodic "media" message the stock app sends every 2 s after connecting
 * (MessageId0x62_Groups0x07 built from BleMediaData.pattern0). Carries the phone's clock,
 * battery %, signal bars, the notification slots (see [Notify]) and what's playing (see [Music]).
 */
object PhoneStatus {
    /** Latest signal bars (0-4) from a live telephony callback; -1 until the first report. TelephonyManager.signalStrength alone goes stale. */
    @Volatile var signal = -1
    /** SystemClock.elapsedRealtime() of the last callback report: with the screen off Android reports rarely, so old values get re-read. */
    @Volatile var signalAt = 0L

    const val MSG = 0x62
    const val INTERVAL_MS = 2000L

    fun frame(now: LocalDateTime, batteryPct: Int, signalBars: Int, counter: Int, notif: ByteArray = ByteArray(2)): ByteArray {
        // 0x058A: year(2, BE) month day hour min sec | battery%<<1 | connectionCheckFlg(0)
        val clock = byteArrayOf(
            (now.year shr 8).toByte(), now.year.toByte(), now.monthValue.toByte(), now.dayOfMonth.toByte(),
            now.hour.toByte(), now.minute.toByte(), now.second.toByte(), ((batteryPct.coerceIn(0, 100) and 0x7F) shl 1).toByte(),
        )
        // 0x058B: notifications(2) | headset(bit7) | reserved 0x55 ×4 | mobileSignal<<4 | gnss
        val status = byteArrayOf(notif[0], notif[1], if (Music.headset) 0x80.toByte() else 0, 0x55, 0x55, 0x55, 0x55, (signalBars.coerceIn(0, 4) shl 4).toByte())
        return Codec.encode(
            MSG, counter,
            Local(0x058A, clock), Local(0x058B, status),
            Local(0x059A, Music.text(Music.artist)), Local(0x059B, Music.text(Music.album)), Local(0x059C, Music.text(Music.title)),
            Local(0x059D, "00 F8 30 55 FF FF FF FF".unhex()), Local(0x059E, ByteArray(8) { -1 }),
        )
    }
}
