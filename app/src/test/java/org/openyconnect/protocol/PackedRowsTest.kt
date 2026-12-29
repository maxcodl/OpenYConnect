package org.openyconnect.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PackedRowsTest {
    @Test fun roundTripsAnyInts() {
        val rows = listOf(intArrayOf(0, Int.MAX_VALUE, -5), intArrayOf(7, Int.MIN_VALUE, 1297160))
        val back = PackedRows(PackedRows.pack(rows))
        assertEquals(2, back.size)
        rows.zip(back).forEach { (a, b) -> assertArrayEquals(a, b) }
    }

    @Test fun empty() = assertEquals(0, PackedRows(PackedRows.pack(emptyList())).size)

    @Test fun gpsTrackPacksSmall() {
        val track = List(1000) { intArrayOf(it * 2, 1297160 + it * 9, 7759460 - it * 7) }
        assertTrue(PackedRows.pack(track).size < 3100) // about 1 byte per number, was ~22 characters per fix
    }
}
