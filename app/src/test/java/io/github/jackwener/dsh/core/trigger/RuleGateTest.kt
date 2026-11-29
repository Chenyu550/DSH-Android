package io.github.jackwener.dsh.core.trigger

import io.github.jackwener.dsh.core.trigger.RuleGate.Admit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleGateTest {
    private fun msg(t: String) = DeviceEvent.Notification("qq", "group", t)

    @Test fun burstWithinCooldownRunsOnce() {
        val g = RuleGate()
        assertEquals(Admit.Start, g.offer(msg("a"), 0, 60_000))
        assertEquals(Admit.Dropped, g.offer(msg("a"), 100, 60_000))
        assertTrue(g.next(1_000).isEmpty())
        assertEquals(Admit.Dropped, g.offer(msg("b"), 30_000, 60_000))
        assertEquals(Admit.Start, g.offer(msg("c"), 60_000, 60_000))
    }

    @Test fun eventsDuringARunCoalesceIntoOneFollowUp() {
        val g = RuleGate()
        assertEquals(Admit.Start, g.offer(msg("a"), 0, 1_000))
        assertEquals(Admit.Queued, g.offer(msg("b"), 2_000, 1_000))
        assertEquals(Admit.Queued, g.offer(msg("c"), 3_000, 1_000))
        assertEquals(Admit.Queued, g.offer(msg("b"), 4_000, 1_000)) // duplicate: kept once, as the newest
        assertEquals(listOf(msg("c"), msg("b")), g.next(10_000))
        // The follow-up is running now: a new event waits for it.
        assertEquals(Admit.Queued, g.offer(msg("d"), 12_000, 1_000))
        assertEquals(listOf(msg("d")), g.next(20_000))
        assertTrue(g.next(30_000).isEmpty())
        assertEquals(Admit.Start, g.offer(msg("e"), 40_000, 1_000))
    }

    @Test fun pendingIsBoundedAndResetFreesTheGate() {
        val g = RuleGate()
        g.offer(msg("0"), 0, 0)
        repeat(RuleGate.MAX_PENDING + 5) { g.offer(msg("m$it"), 1L + it, 0) }
        val next = g.next(1_000)
        assertEquals(RuleGate.MAX_PENDING, next.size)
        assertEquals(msg("m${RuleGate.MAX_PENDING + 4}"), next.last())
        g.reset()
        assertEquals(Admit.Start, g.offer(msg("x"), 2_000, 0))
    }
}
