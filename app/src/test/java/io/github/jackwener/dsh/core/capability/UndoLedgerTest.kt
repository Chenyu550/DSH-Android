package io.github.jackwener.dsh.core.capability

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** docs/RESULT-CARDS.md §3: only that call's item, only after its turn and for 10 minutes, never over someone else's change. */
class UndoLedgerTest {
    private var value = "8"
    private var restored = 0
    private val call = CallContext("s1", "c1", unattended = false)
    private fun ledger() = UndoLedger().apply {
        value = "8"
        record(call, UndoLedger.Entry("volume_set", "媒体音量", "30%", "80%", "8", { value }, { value = "3"; restored++ }, recordedAt = 0))
    }

    @Test fun `undo restores the old value once, inside the window after the turn`() = runBlocking {
        val l = ledger()
        val o = l.undo("s1", "c1", turnEnd = 1_000, now = 1_000 + UndoLedger.WINDOW_MS)
        assertTrue(o is UndoLedger.Outcome.Done)
        assertEquals("3", value); assertEquals(1, restored)
        assertFalse(l.has("s1", "c1"))
        assertEquals(UndoLedger.Outcome.Gone, l.undo("s1", "c1", 1_000, 2_000))
    }

    @Test fun `not while the turn runs, not after the window`() = runBlocking {
        val l = ledger()
        assertEquals(UndoLedger.Outcome.TooEarly, l.undo("s1", "c1", turnEnd = null, now = 5))
        assertTrue("a refusal keeps it for later", l.has("s1", "c1"))
        assertEquals(UndoLedger.Outcome.Expired, l.undo("s1", "c1", turnEnd = 1_000, now = 1_001 + UndoLedger.WINDOW_MS))
        assertEquals(0, restored)
    }

    @Test fun `a value someone else changed since is left alone`() = runBlocking {
        val l = ledger()
        value = "12"
        assertEquals(UndoLedger.Outcome.Changed("12"), l.undo("s1", "c1", turnEnd = 0, now = 1))
        assertEquals("12", value); assertEquals(0, restored)
    }

    @Test fun `only the same call of the same conversation`() = runBlocking {
        val l = ledger()
        assertEquals(UndoLedger.Outcome.Gone, l.undo("s1", "c2", 0, 1))
        assertEquals(UndoLedger.Outcome.Gone, l.undo("s2", "c1", 0, 1))
        l.record(CallContext("", "c9", false), UndoLedger.Entry("x", "x", "a", "b", "b", { "b" }, {}))
        assertFalse(l.has("", "c9"))
    }
}
