package org.openyconnect.ble

/** One deadline at a time for connection setup: arming again replaces the earlier deadline. */
class SetupWatchdog(private val schedule: (Long, () -> Unit) -> Unit, private val onExpired: (String) -> Unit) {
    private var current = 0

    @Synchronized fun arm(ms: Long, reason: String) {
        val id = ++current
        schedule(ms) { if (expire(id)) onExpired(reason) }
    }

    @Synchronized fun disarm() { current++ }

    @Synchronized private fun expire(id: Int) = (id == current).also { if (it) current++ }
}
