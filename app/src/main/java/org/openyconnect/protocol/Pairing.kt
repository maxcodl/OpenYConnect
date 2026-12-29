package org.openyconnect.protocol

data class Credentials(val ccuId: String, val passkey: String)

object Pairing {
    const val MSG_AUTH = 0xAA
    const val MSG_AUTH_REPLY = 0x5A
    const val LOCAL_AUTH = 0x7F00
    const val LOCAL_AUTH_RESULT = 0x7F01   // "StartProcessingFlg": 1 = authorized

    // From Nt0: the 24-char QR text is scrambled; char i of the plain text is qr[ORDER[i]].
    private val ORDER = intArrayOf(7, 14, 20, 0, 12, 17, 6, 22, 2, 13, 10, 1, 16, 19, 8, 21, 23, 5, 15, 3, 9, 18, 4, 11)
    private val PLAIN = Regex("^[0-9A-F]{14}[0-9]{6}[0-9]{4}$")

    /** Bluetooth names a unit with this ID may advertise; the prefix depends on the model. */
    fun advertisedNames(ccuId: String) = listOf("YCCU_$ccuId", "YSCCU_$ccuId")

    /** Plain text = CCU-ID(14 hex) + passkey(6 digits) + 4 unused digits. Null if not a valid bike QR. */
    fun parseQr(qr: String): Credentials? {
        val s = qr.trim()
        if (s.length != 24) return null
        val plain = String(CharArray(24) { s[ORDER[it]] })
        if (!PLAIN.matches(plain)) return null
        return Credentials(plain.substring(0, 14), plain.substring(14, 20))
    }

    /**
     * MessageId0xAA / LocalId0x7F00: ccuId(14) + passkey(6) + phoneUuid(32) + updateBondingFlag(1), ASCII.
     * Like MessageId0xAA_Local0x7F00.createBytes: flag=1 (first bonding) sends real ccuId/passkey,
     * flag=0 (reconnect) sends "00000000000000" / "000000".
     */
    fun authFrame(c: Credentials, phoneUuid: String, updateBonding: Boolean, counter: Int = 0): ByteArray {
        require(c.ccuId.length == 14 && c.passkey.length == 6 && phoneUuid.length == 32)
        val id = if (updateBonding) c.ccuId + c.passkey else "0".repeat(20)
        val data = (id + phoneUuid).toByteArray(Charsets.US_ASCII) + (if (updateBonding) 1 else 0).toByte()
        return Codec.encode(MSG_AUTH, counter, Local(LOCAL_AUTH, data))
    }
}
