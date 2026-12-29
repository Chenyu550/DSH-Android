package io.github.jackwener.dsh.feature.conversation

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.core.designsystem.WindowFold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #122: which panes home shows for a window; every combination leaves the conversation a phone's width. */
class HomeLayoutTest {
    private fun of(w: Int, h: Int = 800, fold: WindowFold? = null, open: Boolean = true, trajectory: Boolean = false) =
        HomeLayout.of(DpSize(w.dp, h.dp), fold, open, trajectory)

    @Test fun `a phone keeps the drawer and one pane`() {
        for (w in listOf(320, 360, 411, 599)) for (t in listOf(false, true)) assertEquals(HomeLayout(docked = false), of(w, trajectory = t))
    }

    @Test fun `a foldable's inner screen docks the list, which can be folded away`() {
        assertEquals(HomeLayout(docked = true, sidebar = 280.dp), of(673))
        assertEquals(HomeLayout(docked = true), of(673, open = false))
        // Too narrow for a second pane: the trajectory takes the conversation's place, the list stays.
        assertEquals(HomeLayout(docked = true, sidebar = 280.dp), of(673, trajectory = true))
    }

    @Test fun `a wide window opens the trajectory beside the conversation`() {
        assertFalse(of(900).beside)
        val tight = of(900, trajectory = true)
        assertTrue(tight.beside)
        // No room for three: the list makes way, and asking for it closes the trajectory.
        assertEquals(0.dp, tight.sidebar); assertTrue(tight.sidebarYields)
        val tablet = of(1280, trajectory = true)
        assertTrue(tablet.beside); assertEquals(300.dp, tablet.sidebar); assertFalse(tablet.sidebarYields)
        // Folded away by the user: not something the trajectory did.
        assertFalse(of(900, open = false, trajectory = true).sidebarYields)
    }

    @Test fun `the conversation always keeps a phone's width`() {
        for (w in 600..1600) for (open in listOf(false, true)) for (t in listOf(false, true)) {
            val l = of(w, open = open, trajectory = t)
            val chat: Dp = w.dp - l.sidebar - l.side
            assertTrue("$w open=$open trajectory=$t leaves $chat", chat >= 320.dp)
        }
    }

    @Test fun `half-folded like a book the hinge divides the panes`() {
        val hinge = WindowFold(true, 336.dp, 340.dp)
        // Also when the list was folded away: one pane would run across the hinge.
        for (open in listOf(false, true)) assertEquals(HomeLayout(docked = true, sidebar = 336.dp, sidebarPinned = true, gap = 4.dp), of(676, fold = hinge, open = open))
        assertEquals(HomeLayout(docked = true, sidebarYields = true, side = 336.dp, gap = 4.dp), of(676, fold = hinge, trajectory = true))
        // Split screen on one side: the hinge is at the edge, not between two panes.
        assertEquals(of(620), of(620, fold = WindowFold(true, 40.dp, 40.dp)))
    }

    @Test fun `half-folded like a laptop the messages end above the hinge`() {
        assertEquals(410.dp, of(673, 800, WindowFold(false, 390.dp, 400.dp)).dockMin)
        // A flip phone, too.
        assertEquals(HomeLayout(docked = false, dockMin = 430.dp), of(411, 860, WindowFold(false, 430.dp, 430.dp)))
        assertEquals(0.dp, of(411, 500, WindowFold(false, 430.dp, 430.dp)).dockMin)
    }
}
