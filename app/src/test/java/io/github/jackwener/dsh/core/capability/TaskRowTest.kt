package io.github.jackwener.dsh.core.capability

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRowTest {
    private val raw = """
        12	0	com.tencent.mm	com.tencent.mm.ui.LauncherUI	1	1
        30	5	com.android.settings	com.android.settings.Settings	1	1
        3	0	com.miui.home	com.miui.home.launcher.Launcher	0	0
        bad line
    """.trimIndent()

    @Test fun parse() {
        val rows = TaskRow.parse(raw)
        assertEquals(3, rows.size)
        assertEquals(TaskRow(30, 5, "com.android.settings", "com.android.settings.Settings", true, true), rows[1])
        assertFalse(rows[2].standard)
        assertTrue(TaskRow.parse(null).isEmpty())
    }

    @Test fun inUseOnMain() {
        val rows = TaskRow.parse(raw)
        assertTrue(TaskRow.inUseOnMain(rows, "com.tencent.mm"))
        assertFalse(TaskRow.inUseOnMain(rows, "com.android.settings"))
        // Visibility unknown: only the top task counts.
        val unknown = listOf(TaskRow(1, 0, "a", "", true, null), TaskRow(2, 0, "b", "", true, null))
        assertTrue(TaskRow.inUseOnMain(unknown, "a"))
        assertFalse(TaskRow.inUseOnMain(unknown, "b"))
    }

    @Test fun spilled() {
        val pay = TaskRow(40, 0, "com.eg.android.AlipayGphone", "Pay", true, true)
        val rows = listOf(pay, TaskRow(12, 0, "com.tencent.mm", "", true, false))
        assertEquals(pay, TaskRow.spilled(rows, topBefore = 12, excluded = setOf("io.github.jackwener.dsh"), handedOver = null))
        assertNull("still the same top", TaskRow.spilled(rows, 40, emptySet(), null))
        assertNull("given to the user", TaskRow.spilled(rows, 12, emptySet(), 40))
        assertNull("excluded", TaskRow.spilled(rows, 12, setOf("com.eg.android.AlipayGphone"), null))
        assertNull("home", TaskRow.spilled(listOf(TaskRow(3, 0, "launcher", "", false, true)), 12, emptySet(), null))
    }

    // #116: HyperOS's sidebar opens an app as a small window (mode 5) without a click event reaching us.
    @Test fun userWindowIsNotSpilled() {
        val before = TaskRow.parse("31129\t0\tio.github.jackwener.dsh\tMainActivity\t1\t1\t1")
        val rows = TaskRow.parse("31173\t0\tcom.indidevs.virtumic\tMainActivity\t1\t1\t5\n31129\t0\tio.github.jackwener.dsh\tMainActivity\t1\t1\t1")
        assertEquals(5, rows[0].windowingMode)
        assertNull(TaskRow.spilled(rows, TaskRow.mainTop(before)?.taskId, emptySet(), null))
        for (mode in listOf(2, 6)) assertNull(TaskRow.spilled(listOf(rows[0].copy(windowingMode = mode), rows[1]), 31129, emptySet(), null))
        // The window was there before the action and is closed after it: the app underneath did not spill over.
        assertNull(TaskRow.spilled(rows.drop(1), TaskRow.mainTop(rows)?.taskId, emptySet(), null))
        // A real spill under the user's window is still found; so is one on a ROM that does not tell the mode.
        val pay = TaskRow(40, 0, "com.eg.android.AlipayGphone", "Pay", true, true, 1)
        assertEquals(pay, TaskRow.spilled(listOf(rows[0], pay, rows[1]), 31129, emptySet(), null))
        val unknown = TaskRow.parse("40\t0\tcom.eg.android.AlipayGphone\tPay\t1\t1\t-1").single()
        assertNull(unknown.windowingMode)
        assertEquals(unknown, TaskRow.spilled(listOf(unknown), 31129, emptySet(), null))
    }

    @Test fun chooser() {
        assertTrue(TaskRow.isChooser(TaskRow(1, 0, "android", "com.android.internal.app.ResolverActivity", true, true)))
        assertTrue(TaskRow.isChooser(TaskRow(1, 0, "com.android.intentresolver", "x", true, true)))
        assertFalse(TaskRow.isChooser(TaskRow(1, 0, "com.tencent.mm", "x", true, true)))
    }

    @Test fun muteLedgerModes() {
        assertEquals("ignore", io.github.jackwener.dsh.core.platform.MuteLedger.parseMode("PLAY_AUDIO: ignore; time=+1m"))
        assertEquals("default", io.github.jackwener.dsh.core.platform.MuteLedger.parseMode("No operations."))
        assertEquals("allow", io.github.jackwener.dsh.core.platform.MuteLedger.restoreMode("default"))
    }
}
