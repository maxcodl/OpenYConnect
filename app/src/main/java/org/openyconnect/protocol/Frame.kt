package org.openyconnect.protocol

/**
 * Wire format (all message types, from Message.MessageBuilder in the stock app):
 *   start(1) | localCount(1) | localCount × [id(2, BE) | len(1) | data(len)] | counter(1) | checksum(1)
 * checksum = 256 - (sum of all preceding bytes & 0xFF)
 */
class Local(val id: Int, val data: ByteArray) {
    override fun toString() = "%04X[%s]".format(id, data.hex())
}

class Frame(val type: Int, val locals: List<Local>, val counter: Int) {
    fun local(id: Int) = locals.firstOrNull { it.id == id }
    /** What the message is for, as the R15M's type: other units (Aerox 155) send the same locals under other types. */
    val role get() = when (type) {
        0x55 -> 0x6B // engine data, odometer
        0x56 -> 0x6C // fuel flow
        0x5B -> 0x6A // VIN, ECU info
        else -> type
    }
    override fun toString() = "%02X #%d %s".format(type, counter, locals.joinToString(" "))
}

object Codec {
    /** Start bytes seen in the stock app (SCCU1, SCCU2, SCCU2EV identifier tables). */
    val START_BYTES = setOf(0x55, 0x56, 0x59, 0x5A, 0x5B, 0x60, 0x61, 0x62, 0x6A, 0x6B, 0x6C, 0x6E, 0xA6, 0xA9, 0xAA)

    fun checksum(b: ByteArray, len: Int = b.size): Byte {
        var sum = 0
        for (i in 0 until len) sum += b[i].toInt() and 0xFF
        return (256 - (sum and 0xFF)).toByte()
    }

    fun encode(type: Int, counter: Int, vararg locals: Local): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(type); out.write(locals.size)
        for (l in locals) {
            out.write(l.id shr 8); out.write(l.id and 0xFF); out.write(l.data.size); out.write(l.data)
        }
        out.write(counter)
        val body = out.toByteArray()
        return body + checksum(body)
    }

    /** Length of the frame at the start of [buf], or -1 if more bytes are needed. */
    fun frameLength(buf: ByteArray, len: Int): Int {
        if (len < 2) return -1
        var pos = 2
        repeat(buf[1].toInt() and 0xFF) {
            if (pos + 3 > len) return -1
            pos += 3 + (buf[pos + 2].toInt() and 0xFF)
        }
        pos += 2
        return if (pos <= len) pos else -1
    }

    fun decode(b: ByteArray): Frame {
        val locals = ArrayList<Local>()
        var pos = 2
        repeat(b[1].toInt() and 0xFF) {
            val id = ((b[pos].toInt() and 0xFF) shl 8) or (b[pos + 1].toInt() and 0xFF)
            val n = b[pos + 2].toInt() and 0xFF
            locals += Local(id, b.copyOfRange(pos + 3, pos + 3 + n))
            pos += 3 + n
        }
        return Frame(b[0].toInt() and 0xFF, locals, b[pos].toInt() and 0xFF)
    }
}

/**
 * Reassembles frames from BLE notifications. Unlike the stock app it doesn't assume a
 * notification starts on a frame boundary: bad start byte or checksum → drop one byte, resync.
 */
class FrameParser(private val maxFrame: Int = 4096) {
    private var buf = ByteArray(0)

    fun feed(chunk: ByteArray): List<Frame> {
        buf += chunk
        val out = ArrayList<Frame>()
        while (buf.isNotEmpty()) {
            if ((buf[0].toInt() and 0xFF) !in Codec.START_BYTES) { buf = buf.copyOfRange(1, buf.size); continue }
            val n = Codec.frameLength(buf, buf.size)
            if (n < 0) {
                if (buf.size > maxFrame) { buf = buf.copyOfRange(1, buf.size); continue }
                break
            }
            if (Codec.checksum(buf, n - 1) != buf[n - 1]) { buf = buf.copyOfRange(1, buf.size); continue }
            out += Codec.decode(buf.copyOfRange(0, n))
            buf = buf.copyOfRange(n, buf.size)
        }
        return out
    }
}

fun ByteArray.hex() = joinToString(" ") { "%02X".format(it) }
fun String.unhex() = trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()
