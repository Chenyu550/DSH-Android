package io.github.jackwener.dsh.feature.conversation

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.core.designsystem.ExpandedWidth
import io.github.jackwener.dsh.core.designsystem.MediumWidth
import io.github.jackwener.dsh.core.designsystem.WindowFold

/**
 * How home divides its window (#122): session list | conversation | trajectory.
 *
 * - under 600 dp: the conversation, the list in a modal drawer (a phone);
 * - from 600 dp: the list stands beside the conversation and can be folded away;
 * - from 840 dp: the trajectory opens beside the conversation instead of replacing it;
 * - half-folded like a book: always two panes, divided at the hinge;
 * - half-folded like a laptop: the messages end above the hinge, the composer sits below it.
 */
data class HomeLayout(
    /** The list has a place of its own; false: it is a modal drawer. */
    val docked: Boolean,
    /** Its width while shown, 0 when folded away. */
    val sidebar: Dp = 0.dp,
    /** The list was folded away for the trajectory, not by the user: asking for it closes the trajectory. */
    val sidebarYields: Boolean = false,
    /** The hinge decides that the list shows: it cannot be folded away. */
    val sidebarPinned: Boolean = false,
    /** Width of the trajectory beside the conversation, 0 when it takes the conversation's place. */
    val side: Dp = 0.dp,
    /** The hinge itself, left empty between the two panes. */
    val gap: Dp = 0.dp,
    /** Least height of the composer's area, so the messages end above a horizontal hinge. */
    val dockMin: Dp = 0.dp,
) {
    val beside get() = side > 0.dp

    companion object {
        private val SIDEBAR = 300.dp
        private val SIDEBAR_MEDIUM = 280.dp
        /** Least width for the conversation and the trajectory next to each other. */
        private val TWO_PANES = 720.dp
        private val MIN_HALF = 280.dp
        private val MIN_HALF_HEIGHT = 200.dp

        fun of(window: DpSize, fold: WindowFold?, sidebarOpen: Boolean, trajectory: Boolean): HomeLayout {
            val w = window.width
            if (fold != null && fold.vertical && w >= MediumWidth && fold.start >= MIN_HALF && w - fold.end >= MIN_HALF) {
                val gap = fold.end - fold.start
                return if (trajectory) HomeLayout(docked = true, sidebarYields = true, side = w - fold.end, gap = gap)
                else HomeLayout(docked = true, sidebar = fold.start, sidebarPinned = true, gap = gap)
            }
            val dockMin = if (fold != null && !fold.vertical && fold.start >= MIN_HALF_HEIGHT && window.height - fold.end >= MIN_HALF_HEIGHT) window.height - fold.start else 0.dp
            if (w < MediumWidth) return HomeLayout(docked = false, dockMin = dockMin)
            val expanded = w >= ExpandedWidth
            val list = if (expanded) SIDEBAR else SIDEBAR_MEDIUM
            val beside = expanded && trajectory
            val yields = beside && sidebarOpen && w - list < TWO_PANES
            val sidebar = if (sidebarOpen && !yields) list else 0.dp
            return HomeLayout(docked = true, sidebar = sidebar, sidebarYields = yields,
                side = if (beside) ((w - sidebar) * 0.42f).coerceIn(340.dp, 480.dp) else 0.dp, dockMin = dockMin)
        }
    }
}
