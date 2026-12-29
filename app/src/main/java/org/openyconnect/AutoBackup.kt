package org.openyconnect

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Weekly full backup into a folder the rider picked. Checked when the app opens and after each ride: nothing
 * worth saving changes in between, so no scheduler. State has its own prefs file, so a restore neither
 * clears it nor brings in another phone's folder.
 */
object AutoBackup {
    private const val EVERY_MS = 7 * 86_400_000L
    private const val KEEP = 4
    private val NAME = Regex("""OpenYConnect-auto-\d{8}-\d{4}\.json""")
    private val disk = Executors.newSingleThreadExecutor()

    /** Bumps when the state below changes, for the settings screen. */
    var version by mutableIntStateOf(0); private set

    fun due(now: Long, last: Long) = now - last >= EVERY_MS || last > now

    /** Automatic backups beyond the newest [KEEP]; never any other file in the folder. [keepAll]: the older ones may be the only copy of lost rides. */
    fun expired(names: List<String>, keepAll: Boolean = false): List<String> = if (keepAll) emptyList() else names.filter(NAME::matches).sortedDescending().drop(KEEP)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("autobackup", Context.MODE_PRIVATE)
    fun folder(ctx: Context): Uri? = prefs(ctx).getString("folder", null)?.let(Uri::parse)
    fun last(ctx: Context) = prefs(ctx).getLong("last", 0)
    fun error(ctx: Context): String? = prefs(ctx).getString("error", null)

    /** Remembers the folder and backs up at once, so a folder that doesn't work shows right away. */
    fun enable(ctx: Context, tree: Uri) {
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val old = folder(ctx)
        val granted = runCatching { ctx.contentResolver.takePersistableUriPermission(tree, rw) }
        if (old != null && old != tree) runCatching { ctx.contentResolver.releasePersistableUriPermission(old, rw) }
        prefs(ctx).edit().clear().putString("folder", tree.toString()).putString("error", granted.exceptionOrNull()?.message).apply()
        version++
        if (granted.isSuccess) run(ctx, force = true)
    }

    /** Stops new backups; files already written stay. */
    fun disable(ctx: Context) {
        folder(ctx)?.let {
            runCatching { ctx.contentResolver.releasePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        }
        prefs(ctx).edit().clear().apply()
        version++
    }

    /** Backs up in the background if a folder is set and a week has passed. A failure is shown in Settings and retried next time. */
    fun run(context: Context, force: Boolean = false) {
        val ctx = context.applicationContext
        disk.execute {
            val tree = folder(ctx) ?: return@execute
            val now = System.currentTimeMillis()
            if (!force && !due(now, last(ctx))) return@execute
            val result = runCatching { write(ctx, tree, now) }
            if (folder(ctx) != tree) return@execute // turned off or moved meanwhile
            prefs(ctx).edit().apply {
                if (result.isSuccess) putLong("last", now).remove("error")
                else putString("error", result.exceptionOrNull()?.message ?: "unknown error")
            }.apply()
            version++
        }
    }

    private fun write(ctx: Context, tree: Uri, now: Long) {
        val cr = ctx.contentResolver
        val dirId = DocumentsContract.getTreeDocumentId(tree)
        val name = "OpenYConnect-auto-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now)) + ".json"
        val bytes = Backup.export(ctx, full = true).toByteArray()
        val doc = DocumentsContract.createDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, dirId), "application/json", name)
            ?: error("Couldn't create a file in the folder")
        try {
            (cr.openOutputStream(doc, "wt") ?: error("Couldn't write to the folder")).use { it.write(bytes) }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(cr, doc) } // no half-written backup left behind
            throw e
        }
        // Only after the new one is safely written.
        runCatching {
            val files = HashMap<String, String>()
            cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId), arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID), null, null, null)
                ?.use { while (it.moveToNext()) files[it.getString(0)] = it.getString(1) }
            expired(files.keys.toList(), keepAll = TripStore.damaged(ctx)).forEach { DocumentsContract.deleteDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, files.getValue(it))) }
        }
    }
}
