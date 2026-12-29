package org.openyconnect.ble

import org.openyconnect.protocol.Frame
import org.openyconnect.protocol.Pairing

/** When to send the login on one connection, and what counts as being let in. */
class Login {
    private var notifying = false
    private var sent = false
    @Volatile private var accepted = false

    fun notificationsOn() { notifying = true }

    /**
     * True when the login should go out now: once, and not if engine data already showed we're in. A link Android still had open reports its packet size before
     * notifications are on: a login sent then would lose its reply, so wait for the report that follows.
     */
    fun packetSizeKnown() = (notifying && !sent && !accepted).also { if (it) sent = true }

    /**
     * True the first time [f] shows we're in: the reply says so, or engine data arrives. On a link that stayed
     * open the CCU keeps sending data but doesn't answer a second login (Aerox 155, 2026-12-27).
     */
    fun accepts(f: Frame): Boolean {
        if (accepted) return false
        accepted = if (f.type == Pairing.MSG_AUTH_REPLY) f.local(Pairing.LOCAL_AUTH_RESULT)?.data?.firstOrNull()?.toInt() == 1
            else f.role == 0x6B || f.role == 0x6C
        return accepted
    }
}
