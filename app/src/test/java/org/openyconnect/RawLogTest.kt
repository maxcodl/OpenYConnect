package org.openyconnect

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RawLogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val file get() = File(tmp.root, "raw.db")
    private fun rows() = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery("SELECT session, ms, hex(data) FROM packets ORDER BY rowid", null).use { c -> buildList { while (c.moveToNext()) add("${c.getLong(0)} ${c.getLong(1)} ${c.getString(2)}") } }
    }

    @Test fun savesEveryPacketWithItsTimePerConnection() {
        val log = RawLog(file)
        log.add(1_000, byteArrayOf(0x55, 0x00, 0xFF.toByte())); log.add(1_100, byteArrayOf(0x56)); log.close()
        log.add(9_000, byteArrayOf(2)); log.close()
        assertEquals(listOf("1000 1000 5500FF", "1000 1100 56", "9000 9000 02"), rows())
        assertEquals(2, log.count())
    }

    @Test fun anAppKillLosesAtMostASecond() {
        val log = RawLog(file)
        log.add(1_000, byteArrayOf(1)); log.add(1_500, byteArrayOf(2)); log.add(2_000, byteArrayOf(3))
        assertEquals(3, rows().size) // never closed
    }

    @Test fun stopsAtTheLimitAndKeepsWhatItHas() {
        val log = RawLog(file, maxBytes = 60_000)
        repeat(200) { log.add(1_000L * it, ByteArray(1000)) }
        log.close()
        val n = rows().size
        assertTrue("$n", n in 5..100)
    }

    @Test fun clearStartsOver() {
        val log = RawLog(file)
        log.add(1_000, byteArrayOf(1)); log.clear()
        assertFalse(file.exists())
        log.add(5_000, byteArrayOf(2)); log.close()
        assertEquals(listOf("5000 5000 02"), rows())
    }
}
