package org.openyconnect

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.openyconnect.protocol.MapsParser
import org.openyconnect.protocol.NaviState
import org.openyconnect.protocol.Notify

/**
 * Forwards notifications from the apps picked in the UI to the bike. Needs "Notification access".
 * Calls from selected VoIP apps (WhatsApp, Telegram, Signal…) are turned into real call states,
 * so the dash shows them like a phone call: ringing, in call, ended or missed.
 */
class NotifListener : NotificationListenerService() {
    companion object {
        /** Phone calls come from TelephonyCallback in BikeService; these only provide the caller name. */
        private val DIALERS = setOf("com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer",
            "com.android.incallui", "com.android.server.telecom", "com.android.phone")
        private val MISSED_CALL_TEXT = Regex("missed (voice |video )?call", RegexOption.IGNORE_CASE)
        /** WhatsApp's placeholder when it can't fetch messages yet: not a real message, so it stays off the dash. */
        private val PLACEHOLDER_TEXT = Regex("(you may have|checking for) new messages", RegexOption.IGNORE_CASE)
        private val VIDEO_CALL = Regex("video", RegexOption.IGNORE_CASE)
        private const val MAPS = "com.google.android.apps.maps"
        private val ANSWER = Regex("answer|accept|pick", RegexOption.IGNORE_CASE)
        private val DECLINE = Regex("decline|reject|hang|end|dismiss|cancel", RegexOption.IGNORE_CASE)
        /** Maps removes and re-posts its notification on every maneuver: wait this long for the re-post before clearing guidance. */
        private const val NAV_CLEAR_MS = 6000L

        @Volatile private var instance: NotifListener? = null

        /** Answer/decline/hang up the mirrored VoIP call (WhatsApp & co.) through its notification buttons. False if none is active. */
        fun voipCall(answer: Boolean): Boolean = instance?.pressVoip(answer) == true

        /** Sends [msg] through the reply button of a message notification from [name] (WhatsApp). False if there is none. */
        fun reply(name: String, msg: String): Boolean = instance?.pressReply(name, msg) == true

        val voipActive get() = instance?.voipKey != null
    }

    /** Notification key of the VoIP call being mirrored, so its removal ends the call. */
    @Volatile private var voipKey: String? = null
    @Volatile private var voipActions: List<Notification.Action> = emptyList()
    /** Latest reply button per WhatsApp chat title (lower-case), for auto-replies. */
    private val replies = java.util.concurrent.ConcurrentHashMap<String, Notification.Action>()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val clearNav = Runnable { if (!GNav.guiding) NaviState.step = null }
    private var loggedDialer = false

    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { if (instance === this) instance = null }

    private fun pressVoip(answer: Boolean): Boolean {
        if (voipKey == null) return false
        val acts = voipActions.filter { it.actionIntent != null }
        Notify.onEvent?.invoke("VoIP buttons: ${acts.joinToString { it.title }} → ${if (answer) "answer" else "end"}")
        val a = acts.firstOrNull { (if (answer) ANSWER else DECLINE).containsMatchIn(it.title) }
            ?: (if (answer) acts.getOrNull(1) else acts.firstOrNull()) ?: return false
        return runCatching { a.actionIntent.send(); true }.getOrDefault(false)
    }

    private fun pressReply(name: String, msg: String): Boolean {
        val a = replies[name.lowercase()] ?: return false
        val ri = a.remoteInputs?.firstOrNull() ?: return false
        return runCatching {
            val i = android.content.Intent()
            android.app.RemoteInput.addResultsToIntent(a.remoteInputs, i, android.os.Bundle().apply { putCharSequence(ri.resultKey, msg) })
            a.actionIntent.send(this, 0, i); true
        }.getOrDefault(false)
    }

    /** Caller's number from the dialer notification (people list / call person), digits and +; null when it only names them. */
    private fun dialerNumber(n: Notification): String? {
        val e = n.extras
        @Suppress("DEPRECATION")
        val raw = buildList<Any?> {
            e.getParcelableArrayList<android.os.Parcelable>(Notification.EXTRA_PEOPLE_LIST)?.let { addAll(it) }
            add(e.get("android.callPerson"))
        }
        if (!loggedDialer) { loggedDialer = true; Notify.onEvent?.invoke("Dialer notification extras: ${e.keySet().joinToString()} people=$raw") }
        for (r in raw) {
            val uri = when (r) { is android.app.Person -> r.uri; is String -> r; else -> null } ?: continue
            val u = android.net.Uri.parse(uri)
            if (u.scheme == "tel") return u.schemeSpecificPart?.let { android.net.Uri.decode(it) }?.filter { it.isDigit() || it == '+' }?.takeIf { it.isNotEmpty() }
        }
        return null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = (n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: n.extras.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
        if (sbn.packageName == MAPS && n.category == Notification.CATEGORY_NAVIGATION) {
            if (GNav.guiding || !getSharedPreferences("bike", MODE_PRIVATE).getBoolean("naviMaps", true)) return
            handler.removeCallbacks(clearNav)
            val fields = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_BIG_TEXT,
                Notification.EXTRA_INFO_TEXT).mapNotNull { n.extras.getCharSequence(it)?.toString() }
            val prev = NaviState.step
            // A half-filled re-post parses to nothing: keep showing the last good step instead of blanking the dash.
            MapsParser.parse(fields)?.let { NaviState.step = it }
            if (prev?.instruction != NaviState.step?.instruction)
                Notify.onEvent?.invoke("Navi ← Maps: ${fields.joinToString(" | ")} → ${NaviState.step}")
            return
        }
        if (!Notify.connected) return
        if (missedCall(sbn)) return Notify.missedCall(true)
        if (n.category == Notification.CATEGORY_CALL) {
            if (sbn.packageName in DIALERS) { if (Notify.inCall) Notify.dialerCaller(dialerNumber(n), title); return }
            if (!selected(sbn)) { if (Notify.inCall) Notify.caller(title); return }
            voipKey = sbn.key
            voipActions = n.actions?.toList().orEmpty()
            // Judged on the text, not the title (a contact may be called "Video ..."); stays set until the call ends.
            if (VIDEO_CALL.containsMatchIn(text) || n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.let { VIDEO_CALL.containsMatchIn(it) } == true) Notify.callVideo = true
            Notify.caller(title)
            val st = voipState(n, text)
            // Once in a call, a re-post never means ringing again.
            if (!(st == 1 && Notify.inCall && !Notify.ringing)) Notify.callState(st)
            return
        }
        if (!selected(sbn) || sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        // The call itself already set the dash's missed-call slot.
        if (MISSED_CALL_TEXT.containsMatchIn(text)) return
        if (PLACEHOLDER_TEXT.containsMatchIn(text) || PLACEHOLDER_TEXT.containsMatchIn(title)) return
        n.actions?.firstOrNull { a -> a.remoteInputs?.isNotEmpty() == true && a.actionIntent != null }?.let { replies[title.lowercase()] = it }
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }
            .getOrDefault(sbn.packageName)
        Notify.message(sbn.packageName, label, title, text)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == MAPS && sbn.notification.category == Notification.CATEGORY_NAVIGATION) { handler.removeCallbacks(clearNav); handler.postDelayed(clearNav, NAV_CLEAR_MS); return }
        if (sbn.key == voipKey) { voipKey = null; voipActions = emptyList(); return Notify.callState(0) }
        if (missedCall(sbn)) return Notify.missedCall(false)
        if (selected(sbn) && sbn.notification.category != Notification.CATEGORY_CALL) Notify.messageRemoved(sbn.packageName)
    }

    /**
     * 1 = ringing, 2 = in call. CallStyle (Android 12+) states it in android.callType
     * (1 incoming, 2 ongoing, 3 screening); older styles: ringing only when it is incoming (an Answer button
     * or "incoming" text). Outgoing calls ("Calling…", "Ringing…") only have Hang up, so they count as in call.
     */
    private fun voipState(n: Notification, text: String): Int = when (n.extras.getInt("android.callType", 0)) {
        1, 3 -> 1
        2 -> 2
        else -> when {
            n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) || text.contains("ongoing", ignoreCase = true) -> 2
            n.actions?.any { ANSWER.containsMatchIn(it.title) } == true || text.contains("incoming", ignoreCase = true) -> 1
            else -> 2
        }
    }

    /** Google Dialer: channel "phone_missed_call"; others: the Android 13+ category. */
    private fun missedCall(sbn: StatusBarNotification) = sbn.packageName in DIALERS &&
        (sbn.notification.channelId == "phone_missed_call" || sbn.notification.category == "missed_call")

    private fun selected(sbn: StatusBarNotification) =
        sbn.packageName in getSharedPreferences("bike", MODE_PRIVATE).getStringSet("apps", emptySet())!!
}
