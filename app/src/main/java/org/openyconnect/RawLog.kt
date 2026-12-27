package org.openyconnect

import java.io.File
import java.io.FileOutputStream

/**
 * Every Bluetooth packet the CCU sends, untouched, for working out unknown fields: one CSV per connection
 * ("ms,hex"). Each line goes straight to the file, so a killed app loses nothing. At [maxBytes] in total it
 * stops instead of deleting older recordings. Only what the bike sends: our own packets hold the passkey and messages.
 */
class RawLog(private val dir: File, private val maxBytes: Long = 1_000_000_000) {
    private var out: FileOutputStream? = null
    private var total = 0L

    @Synchronized fun add(ms: Long, bytes: ByteArray) {
        val line = "$ms," + bytes.joinToString("") { "%02X".format(it) } + "\n"
        val o = out ?: open(ms)
        if (total + line.length > maxBytes) return
        o.write(line.toByteArray()); total += line.length
    }

    private fun open(ms: Long): FileOutputStream {
        dir.mkdirs()
        total = size()
        return FileOutputStream(File(dir, "ccu-$ms.csv"), true).also {
            out = it
            if (total + HEADER.length <= maxBytes) { it.write(HEADER.toByteArray()); total += HEADER.length }
        }
    }

    /** Connection over: the next packet starts a new file. */
    @Synchronized fun close() { out?.close(); out = null }

    fun size() = dir.listFiles().orEmpty().sumOf { it.length() }
    fun count() = dir.listFiles().orEmpty().size

    @Synchronized fun clear() { close(); dir.listFiles().orEmpty().forEach { it.delete() } }

    companion object {
        private const val HEADER = "ms,hex\n"
        @Volatile private var shared: RawLog? = null
        fun of(ctx: android.content.Context) = shared ?: synchronized(this) { shared ?: RawLog(File(ctx.filesDir, "raw")).also { shared = it } }

        /** On by default in test (debug) builds, off in releases. */
        fun enabled(ctx: android.content.Context) = ctx.getSharedPreferences("bike", android.content.Context.MODE_PRIVATE)
            .getBoolean("rawLog", ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
        fun enable(ctx: android.content.Context, on: Boolean) {
            ctx.getSharedPreferences("bike", android.content.Context.MODE_PRIVATE).edit().putBoolean("rawLog", on).apply()
            if (!on) of(ctx).close()
        }
    }
}
