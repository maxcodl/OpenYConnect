package org.openyconnect

/**
 * Time since the bike's link dropped mid-ride: back within [graceMs] = same ride. Times are elapsedRealtime,
 * because a Handler alone stalls while the phone sleeps.
 */
class RideGap(private val graceMs: Long) {
    private var since: Long? = null
    val isOpen get() = since != null
    /** Repeated calls (failed reconnects) keep the first drop's time. */
    fun open(now: Long) { if (since == null) since = now }
    fun close() { since = null }
    fun expired(now: Long) = since?.let { now - it >= graceMs } ?: false
}
