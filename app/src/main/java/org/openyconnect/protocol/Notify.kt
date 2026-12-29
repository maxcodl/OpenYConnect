package org.openyconnect.protocol

/**
 * Phone → bike notification state, mirroring the stock RealDataRepository.
 * Eight 2-bit slots go into 0x62/058B bytes 0-1 (slot 1 = bits 7-6 of byte 0 … slot 8 = bits 1-0 of byte 1):
 * 1 call (1 ringing, 2 in call / missed), 2 missed call, 3 message, 4 SNS app, 5 e-mail, 8 call ended.
 * 0 = nothing, 1 = new, 2 = cleared. Texts go in 0x61 (15 UTF-16BE chars per field), sent every second.
 */
object Notify {
    const val MSG_TEL = 0x61
    const val TEL_INTERVAL_MS = 1000L

    private val SMS_APPS = setOf("com.android.mms", "com.android.mms.service",
        "com.google.android.apps.messaging", "com.samsung.android.messaging")
    private const val GMAIL = "com.google.android.gm"

    private val slots = IntArray(8)
    private var callNumber = ""
    private var callName = ""
    /** A VoIP video call: the dash has no such state, so it shows as a call with "Video" in the name field. Cleared when the call ends. */
    @Volatile var callVideo = false
    private var title = ""
    private var sender = ""
    private var text = ""
    private var sendsLeft = 0 // stock mMessageSendCount: texts go out twice, then are cleared
    private var bumpSeq = false
    private var seq = 0
    private var prevCall = 0
    private var ringAt = 0L
    /** Debug log hook (set by BikeService). */
    var onEvent: ((String) -> Unit)? = null

    /** Slot 4 (SNS) or 5 (e-mail) set alongside slot 3; SMS uses slot 3 only. */
    private fun extraSlot(pkg: String) = when (pkg) { in SMS_APPS -> null; GMAIL -> 4; else -> 3 }

    /** Goes up with every message, for units that are told about each one ([Sccu1]). */
    @Volatile var news = 0
        private set

    private var lastMsg = ""
    private var lastMsgAt = 0L

    @Synchronized fun message(pkg: String, appLabel: String, from: String, body: String, now: Long = System.currentTimeMillis()) {
        if (!connected) return
        // WhatsApp & co. re-post the same notification (updates, read on another device): one message, one alert.
        val key = "$pkg|$from|$body"
        if (key == lastMsg && now - lastMsgAt < 60_000) return
        lastMsg = key; lastMsgAt = now
        slots[2] = 1; news++
        extraSlot(pkg)?.let { slots[it] = 1 }
        title = when (pkg) { in SMS_APPS -> "SMS"; GMAIL -> "Gmail"; else -> appLabel }
        sender = from; text = body
        sendsLeft = 2; bumpSeq = true
        onEvent?.invoke("Notify → bike: $title message, ${body.length} characters")
    }

    @Synchronized fun messageRemoved(pkg: String) {
        if (!connected) return
        slots[2] = 2
        extraSlot(pkg)?.let { slots[it] = 2 }
    }

    /** Contacts lookups (set by BikeService; null without READ_CONTACTS): number → name, name → number. */
    var nameOf: ((String) -> String?)? = null
    var numberOf: ((String) -> String?)? = null

    private val NUMBER = Regex("[+0-9 ()-]{3,}")
    private val INVISIBLE = Regex("[\\u200B-\\u200F\\u202A-\\u202F\\u2060-\\u2069\\uFEFF\\u00A0\\u2011]")

    /** Title of the dialer's / VoIP call notification: a number (unknown caller) or a name (contact). Both fields are kept. */
    @Synchronized fun caller(raw: String, now: Long = System.currentTimeMillis()) {
        if (!connected) return
        val t = raw.replace(INVISIBLE, " ").trim()
        if (t.isEmpty()) return
        val before = callName + callNumber
        if (NUMBER.matches(t)) {
            callNumber = t.filter { it.isDigit() || it == '+' }
            val saved = nameOf?.invoke(callNumber).orEmpty()
            if (saved.isNotEmpty()) callName = saved // saved contact beats any caller-ID name
        } else {
            // Caller-ID apps (Truecaller & co.) post their own call notification with a public name: a saved contact wins.
            val num = numberOf?.invoke(t).orEmpty()
            if (num.isEmpty() && callNumber.isNotEmpty()) return
            callName = t
            if (callNumber.isEmpty()) callNumber = num
        }
        if (callName + callNumber != before && prevCall == 1) onEvent?.invoke("Caller ${if (callName.isEmpty()) "number" else "name"} ready ${now - ringAt} ms after ringing")
    }

    /**
     * The phone dialer's notification. Its title may be a name Google made up from caller ID, so the name shown is only ever a
     * saved contact: looked up from the [number] in the notification, or the title if it is a saved contact's name.
     * Unsaved callers show their number alone.
     */
    @Synchronized fun dialerCaller(number: String?, title: String) {
        if (!connected) return
        val t = title.replace(INVISIBLE, " ").trim()
        val before = callName + callNumber
        if (!number.isNullOrEmpty()) {
            callNumber = number
            callName = nameOf?.invoke(number).orEmpty()
        } else if (NUMBER.matches(t)) {
            callNumber = t.filter { it.isDigit() || it == '+' }
            callName = nameOf?.invoke(callNumber).orEmpty()
        } else {
            val num = numberOf?.invoke(t).orEmpty()
            if (num.isEmpty()) return
            callName = t; callNumber = num
        }
        if (callName + callNumber != before && prevCall == 1) onEvent?.invoke("Caller ${if (callName.isEmpty()) "number" else "name"} ready ${System.currentTimeMillis() - ringAt} ms after ringing")
    }

    val inCall get() = prevCall != 0
    val ringing get() = prevCall == 1
    @get:Synchronized val callerNumber get() = callNumber
    @get:Synchronized val callerName get() = callName

    /** Set false on disconnect: nothing is queued or logged while the bike isn't there. */
    @Volatile var connected = false
        set(v) { if (!v) reset(); field = v }

    /**
     * Dialer's missed-call notification posted (true) or dismissed (false). Separate from the call state because
     * ringing → idle is also what a rejected call looks like, and that one has no missed-call notification.
     */
    @Synchronized fun missedCall(on: Boolean) {
        if (!connected) return
        slots[1] = if (on) 1 else 2
        onEvent?.invoke("Missed call ${if (on) "posted" else "cleared"} → bike slots ${slots.joinToString("")}")
    }

    /** TelephonyManager.CALL_STATE_*: 0 idle, 1 ringing, 2 off-hook. */
    @Synchronized fun callState(state: Int, now: Long = System.currentTimeMillis()) {
        if (!connected) return
        if (state != 1 && state == prevCall) return
        when (state) {
            1 -> { if (prevCall != 1) ringAt = now; slots[0] = 1; slots[7] = 0 }
            2 -> { slots[0] = 2; slots[1] = 0; slots[7] = 1 }
            0 -> {
                // Missed or rejected: end the ringing only; [missedCall] sets the missed icon if the dialer reports one
                // (stock set it here, so a rejected call left a missed-call icon on the dash).
                if (prevCall == 1) { slots[0] = 2; slots[7] = 0 }
                else if (prevCall == 2) { slots[0] = 0; slots[1] = 0; slots[7] = 2 } // ended
                callName = ""; callNumber = ""; callVideo = false
            }
        }
        prevCall = state
        onEvent?.invoke("Call state $state → bike slots ${slots.joinToString("")}")
    }

    /**
     * The dash takes the caller name when the ringing slot arrives, but the dialer's notification (our only source of
     * the name) can come a moment after the phone starts ringing: hold "ringing" up to 1.5 s until the name or number is in.
     */
    @Synchronized fun slotBytes(now: Long = System.currentTimeMillis()): ByteArray = byteArrayOf(
        ((if (slots[0] == 1 && callNumber.isEmpty() && callName.isEmpty() && now - ringAt < 1500) 0 else slots[0]) shl 6 or (slots[1] shl 4) or (slots[2] shl 2) or slots[3]).toByte(),
        (slots[4] shl 6 or (slots[5] shl 4) or (slots[6] shl 2) or slots[7]).toByte(),
    )

    @Synchronized fun telFrame(counter: Int): ByteArray {
        if (sendsLeft == 0) { title = ""; sender = ""; text = ""; bumpSeq = true; sendsLeft = -1 }
        else if (sendsLeft > 0) sendsLeft--
        if (bumpSeq) { seq = if (seq >= 15) 1 else seq + 1; bumpSeq = false }
        val s = byteArrayOf(seq.toByte())
        return Codec.encode(
            MSG_TEL, counter,
            // Saved contact: name only, no number.
            Local(0x058C, utf16(if (callName.isEmpty()) callNumber else "")), Local(0x058D, utf16(if (!callVideo) callName else if (callName.isEmpty()) "Video call" else "Video: $callName")),
            Local(0x058E, s + utf16(title)), Local(0x058F, s + utf16(text)), Local(0x0591, s + utf16(sender)),
        )
    }

    private fun utf16(s: String) = dashText(s).take(15).toByteArray(Charsets.UTF_16BE).copyInto(ByteArray(30))

    /**
     * The dash font draws anything it lacks as "□" (emoji, bidi marks, ①, private use) and each one uses up a
     * character slot. Drop those classes; keep letters of any script (names), digits, marks and ordinary punctuation,
     * and map look-alikes (nbsp, curly quotes, long dashes) to ASCII.
     */
    private val DROP = setOf(Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
        Character.OTHER_SYMBOL, Character.OTHER_NUMBER, Character.MODIFIER_SYMBOL, Character.LETTER_NUMBER).map { it.toInt() }.toSet()

    fun dashText(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) when {
            c == '\u00A0' || c == '\u2007' || c == '\u202F' || c == '\u2009' || c == '\u3000' || Character.isISOControl(c) -> sb.append(' ')
            c in '\u2010'..'\u2015' || c == '\u2212' -> sb.append('-')
            c == '\u2018' || c == '\u2019' || c == '\u201B' -> sb.append('\'')
            c == '\u201C' || c == '\u201D' -> sb.append('"')
            c == '\u2026' -> sb.append("...")
            c in '\uFE00'..'\uFE0F' || Character.getType(c) in DROP -> {}
            else -> sb.append(c)
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    /** For tests. */
    @Synchronized fun reset() { slots.fill(0); callName = ""; callNumber = ""; callVideo = false; title = ""; sender = ""; text = ""; sendsLeft = 0; bumpSeq = false; seq = 0; prevCall = 0; ringAt = 0; lastMsg = ""; lastMsgAt = 0 }
}
