package org.openyconnect

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Every Bluetooth packet the CCU sends, untouched, for working out unknown fields. Kept in its own database so its
 * size never slows the rides. Written once a second in one go: a killed app loses at most that. At [maxBytes] it stops
 * instead of deleting older recordings. Only what the bike sends: our own packets hold the passkey and messages.
 */
class RawLog(private val file: File, private val maxBytes: Long = 1_000_000_000) {
    private var db: SQLiteDatabase? = null
    private var session = 0L // start time of this connection; 0 = none
    private var written = 0L
    private val waiting = ArrayList<Pair<Long, ByteArray>>()

    private fun open(): SQLiteDatabase = db ?: run {
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).also {
            it.enableWriteAheadLogging()
            it.execSQL("CREATE TABLE IF NOT EXISTS sessions (id INTEGER PRIMARY KEY)")
            it.execSQL("CREATE TABLE IF NOT EXISTS packets (session INTEGER NOT NULL, ms INTEGER NOT NULL, data BLOB NOT NULL)")
            db = it
        }
    }

    @Synchronized fun add(ms: Long, bytes: ByteArray) {
        if (session == 0L) session = ms
        waiting += ms to bytes
        if (ms - written >= BATCH_MS || ms < written) { flush(); written = ms }
    }

    private fun flush() {
        if (waiting.isEmpty()) return
        try {
            if (size() >= maxBytes) return
            val d = open()
            d.transact {
                d.execSQL("INSERT OR IGNORE INTO sessions VALUES (?)", arrayOf<Any>(session))
                d.compileStatement("INSERT INTO packets VALUES (?, ?, ?)").use { st ->
                    for ((ms, b) in waiting) { st.bindLong(1, session); st.bindLong(2, ms); st.bindBlob(3, b); st.executeInsert() }
                }
            }
        } finally { waiting.clear() } // a full disk drops this second, it doesn't pile up in memory
    }

    /** Connection over: the next packet starts a new session. */
    @Synchronized fun close() {
        try { flush() } finally { db?.close(); db = null; session = 0; written = 0 }
    }

    fun size() = listOf("", "-wal").sumOf { File(file.path + it).length() }

    /** Connections recorded. */
    @Synchronized fun count(): Int = if (!file.exists()) 0 else android.database.DatabaseUtils.queryNumEntries(open(), "sessions").toInt()

    @Synchronized fun clear() { waiting.clear(); close(); SQLiteDatabase.deleteDatabase(file) }

    companion object {
        private const val BATCH_MS = 1000L
        @Volatile private var shared: RawLog? = null
        fun of(ctx: android.content.Context) = shared ?: synchronized(this) { shared ?: RawLog(ctx.getDatabasePath("raw.db")).also { shared = it } }

        /** On by default in test (debug) builds, off in releases. */
        fun enabled(ctx: android.content.Context) = ctx.getSharedPreferences("bike", android.content.Context.MODE_PRIVATE)
            .getBoolean("rawLog", ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
        fun enable(ctx: android.content.Context, on: Boolean) {
            ctx.getSharedPreferences("bike", android.content.Context.MODE_PRIVATE).edit().putBoolean("rawLog", on).apply()
            if (!on) of(ctx).close()
        }
    }
}
