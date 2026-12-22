package io.github.imrkhn03.cathode.automation

/**
 * Who of the household is home, read from their remote phones' connections to the TV. A phone off the
 * Wi-Fi cannot say it left, so a dropped connection counts as leaving only after [graceMs], which also keeps
 * a weak spot in the Wi-Fi from looking like a trip out. Not thread-safe: call from one place.
 */
class HomePresence(private val graceMs: Long) {
    private val connections = mutableMapOf<String, Int>()
    private val droppedAt = mutableMapOf<String, Long>()
    private var known = false
    private var home = false

    val anyoneHome: Boolean get() = home

    /** Returns the arrival, if this phone is the first one back after everyone left. */
    fun connected(id: String, nowMs: Long): RoutineEvent? {
        connections[id] = (connections[id] ?: 0) + 1
        droppedAt.remove(id)
        val arrived = known && !home
        known = true
        home = true
        return RoutineEvent.PRESENCE_ARRIVED.takeIf { arrived }
    }

    fun disconnected(id: String, nowMs: Long) {
        val left = (connections[id] ?: return) - 1
        if (left > 0) {
            connections[id] = left
        } else {
            connections.remove(id)
            droppedAt[id] = nowMs
        }
    }

    /** Returns the leaving, once the last phone's grace has run out. */
    fun tick(nowMs: Long): RoutineEvent? {
        droppedAt.entries.removeAll { nowMs - it.value >= graceMs }
        val gone = home && connections.isEmpty() && droppedAt.isEmpty()
        if (gone) home = false
        return RoutineEvent.PRESENCE_LEFT.takeIf { gone }
    }

    fun nextCheckAtMs(): Long? = droppedAt.values.minOrNull()?.plus(graceMs)
}
