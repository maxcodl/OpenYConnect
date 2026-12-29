package org.openyconnect.protocol

import java.nio.ByteBuffer

/**
 * Packs about a second of motion samples into one block: the kind, then per sample the ms since the block began and
 * x, y, z times [scale], each 2 bytes, big-endian. tools/pull_ccu.py copies them for working out what a pothole looks like.
 */
class MotionBlock(private val kind: Int, private val scale: Int) {
    private val buf = ByteBuffer.allocate(1 + 8 * MAX_SAMPLES)
    private var start = 0L

    /** Returns the finished block (with its start time) once a second. */
    fun add(ms: Long, x: Float, y: Float, z: Float): Pair<Long, ByteArray>? {
        val done = if (buf.position() > 0 && (ms - start !in 0 until BLOCK_MS || buf.remaining() < 8)) take() else null
        if (buf.position() == 0) { start = ms; buf.put(kind.toByte()) }
        buf.putShort((ms - start).toShort()); put(x); put(y); put(z)
        return done
    }

    fun take(): Pair<Long, ByteArray>? {
        if (buf.position() == 0) return null
        return (start to buf.array().copyOf(buf.position())).also { buf.clear() }
    }

    private fun put(v: Float) { buf.putShort(Math.round(v * scale).coerceIn(-32768, 32767).toShort()) }

    private companion object { const val BLOCK_MS = 1000L; const val MAX_SAMPLES = 500 }
}
