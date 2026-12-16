package org.openyconnect.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicTest {
    @Test fun textIsUtf16beIn30Bytes() {
        val b = Music.text("AB")
        assertEquals(30, b.size)
        assertArrayEquals(byteArrayOf(0, 'A'.code.toByte(), 0, 'B'.code.toByte()), b.copyOf(4))
        assertEquals(0, b[4].toInt())
        assertEquals(30, Music.text("x".repeat(40)).size) // stock caps at 15 chars
    }

    @Test fun playingBitRidesInWeatherByte0() {
        assertEquals((63 shl 2) or 1, Weather.bytes(null, music = 1)[0].toInt() and 0xFF)
    }
}
