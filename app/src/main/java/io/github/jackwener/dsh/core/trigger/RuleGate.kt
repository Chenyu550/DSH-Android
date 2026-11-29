package io.github.jackwener.dsh.core.trigger

/**
 * Per-rule admission: at most one run at a time, a cooldown after each start, and the events that
 * arrive during a run coalesced (deduplicated, newest [MAX_PENDING] kept) into one follow-up run.
 */
class RuleGate {
    enum class Admit { Start, Queued, Dropped }

    private var running = false
    private var lastStart = Long.MIN_VALUE / 2
    private val pending = LinkedHashSet<DeviceEvent>()

    @Synchronized fun offer(event: DeviceEvent, now: Long, cooldownMs: Long): Admit {
        if (now - lastStart < cooldownMs) return Admit.Dropped
        if (running) {
            pending.remove(event); pending.add(event)
            while (pending.size > MAX_PENDING) pending.remove(pending.first())
            return Admit.Queued
        }
        running = true; lastStart = now
        return Admit.Start
    }

    /** Called when a run ends: the events for the follow-up run (it starts now), or empty and the gate is idle. */
    @Synchronized fun next(now: Long): List<DeviceEvent> {
        val events = pending.toList()
        pending.clear()
        if (events.isEmpty()) running = false else lastStart = now
        return events
    }

    @Synchronized fun reset() { pending.clear(); running = false }

    companion object { const val MAX_PENDING = 20 }
}
