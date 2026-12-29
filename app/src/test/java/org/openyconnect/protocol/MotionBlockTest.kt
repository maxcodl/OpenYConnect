package org.openyconnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class MotionBlockTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }

    @Test fun aSecondOfSamplesBecomesOneBlock() {
        val m = MotionBlock(1, 200)
        assertEquals(null, m.add(5_000, 0f, 1f, -1f)); assertEquals(null, m.add(5_010, 9.81f, 0f, 0f))
        val (ms, b) = m.add(6_000, 0f, 0f, 0f)!!
        assertEquals(5_000L, ms)
        // kind, then per sample: ms since the block began, x, y, z (x 200)
        assertEquals("01" + "0000000000C8FF38" + "000A07AA00000000", hex(b))
        assertEquals(6_000L, m.take()!!.first) // the sample that closed the block opens the next
        assertEquals(null, m.take())
    }

    @Test fun aHardHitIsCappedNotWrapped() {
        val m = MotionBlock(2, 900); m.add(0, 100f, -100f, 0f)
        assertEquals("0200007FFF80000000", hex(m.take()!!.second))
    }
}
