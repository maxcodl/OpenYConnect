package org.openyconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RawLogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dir get() = File(tmp.root, "raw")
    private fun files() = dir.listFiles().orEmpty().sortedBy { it.name }

    @Test fun savesEveryPacketWithItsTime() {
        val log = RawLog(dir)
        log.add(1_000, byteArrayOf(0x55, 0x00, 0xFF.toByte()))
        log.add(1_100, byteArrayOf(0x56))
        assertEquals("ms,hex\n1000,5500FF\n1100,56\n", files().single().readText()) // on disk before close
    }

    @Test fun eachConnectionGetsItsOwnFile() {
        val log = RawLog(dir)
        log.add(1_000, byteArrayOf(1)); log.close()
        log.add(9_000, byteArrayOf(2)); log.close()
        assertEquals(listOf("ms,hex\n1000,01\n", "ms,hex\n9000,02\n"), files().map { it.readText() })
    }

    @Test fun stopsAtTheLimitAndKeepsWhatItHas() {
        val log = RawLog(dir, maxBytes = 20)
        repeat(10) { log.add(1_000L + it, byteArrayOf(1)) }
        val text = files().single().readText()
        assertTrue(text.startsWith("ms,hex\n1000,01\n"))
        assertTrue(text.length <= 20)
    }
}
