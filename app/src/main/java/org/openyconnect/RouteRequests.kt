package org.openyconnect

/** Tells whether a route result still matters: a stop or a newer request makes earlier ones stale. Not thread-safe; callers hold a lock. */
class RouteRequests {
    private var latest = 0
    fun begin() = ++latest
    fun cancel() { latest++ }
    fun isCurrent(id: Int) = id == latest
}
