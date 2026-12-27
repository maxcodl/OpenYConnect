package org.openyconnect.protocol

import java.io.ByteArrayOutputStream
import java.lang.ref.SoftReference

/**
 * Rows of ints (a ride's speed trace or GPS track) kept as compact bytes: each number is stored as the change from
 * the row before, mostly 1 byte. Unpacked on first use and droppable again, so a long ride history stays light.
 */
class PackedRows(val bytes: ByteArray) : AbstractList<IntArray>() {
    private var pos = 0
    private val body: Int
    private val cols: Int
    override val size: Int
    private var cache = SoftReference<Array<IntArray>>(null)

    init { size = next(); cols = next(); body = pos }

    override fun get(index: Int) = rows()[index]

    @Synchronized private fun rows(): Array<IntArray> = cache.get() ?: run {
        pos = body
        var prev = IntArray(cols)
        Array(size) { IntArray(cols) { c -> prev[c] + next().let { z -> (z ushr 1) xor -(z and 1) } }.also { prev = it } }
            .also { cache = SoftReference(it) }
    }

    private fun next(): Int {
        var v = 0; var shift = 0
        while (true) { val b = bytes[pos++].toInt(); v = v or ((b and 127) shl shift); if (b >= 0) return v; shift += 7 }
    }

    override fun equals(other: Any?) = if (other is PackedRows) bytes.contentEquals(other.bytes) else super.equals(other)
    override fun hashCode() = bytes.contentHashCode()

    companion object {
        /** All rows must have the same length. */
        fun pack(rows: List<IntArray>): ByteArray {
            if (rows is PackedRows) return rows.bytes
            val out = ByteArrayOutputStream()
            fun put(x: Int) { var v = x; while (v and 127.inv() != 0) { out.write(v and 127 or 128); v = v ushr 7 }; out.write(v) }
            val cols = rows.firstOrNull()?.size ?: 0
            put(rows.size); put(cols)
            var prev = IntArray(cols)
            for (r in rows) { for (c in 0 until cols) { val d = r[c] - prev[c]; put((d shl 1) xor (d shr 31)) }; prev = r }
            return out.toByteArray()
        }
    }
}
