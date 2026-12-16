package org.openyconnect

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SmsManager
import org.openyconnect.protocol.Notify

/**
 * Rider cut an incoming call with the bike's button: text the caller, but only a saved contact.
 * WhatsApp calls go back through WhatsApp's own reply button when its chat notification is up, else SMS.
 */
object AutoReply {
    const val DEFAULT_MSG = "I'm riding, will call you back."
    private const val COOLDOWN_MS = 10 * 60_000L
    private val sent = HashMap<String, Long>()

    @Synchronized
    fun onRejected(ctx: Context, name: String, number: String, voip: Boolean, log: (String) -> Unit) {
        val p = ctx.getSharedPreferences("bike", Context.MODE_PRIVATE)
        if (!p.getBoolean("autoReply", false)) return
        val saved = number.isNotEmpty() && Notify.nameOf?.invoke(number).orEmpty().isNotEmpty()
        if (!saved) return log("Auto-reply skipped: caller is not a saved contact")
        val now = System.currentTimeMillis()
        if (now - (sent[number] ?: 0L) < COOLDOWN_MS) return log("Auto-reply skipped: already replied to $name in the last 10 min")
        val msg = p.getString("autoReplyMsg", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_MSG
        if (voip && name.isNotEmpty() && NotifListener.reply(name, msg)) { sent[number] = now; return log("Auto-reply → $name via WhatsApp") }
        if (ctx.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED)
            return log("Auto-reply skipped: allow the SMS permission")
        runCatching {
            val sms = ctx.getSystemService(SmsManager::class.java)
            sms.sendMultipartTextMessage(number, null, sms.divideMessage(msg), null, null)
            sent[number] = now
            log("Auto-reply → $name by SMS")
        }.onFailure { log("Auto-reply failed: ${it.message}") }
    }
}
