package io.github.jackwener.dsh.service

import io.github.jackwener.dsh.core.data.BallSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #117: 悬浮球大小 scales the ball and its capsule together; Medium is the original layout. */
class BallGeometryTest {
    private val density = 3f
    private val screenW = 1080
    private val screenH = 2400

    @Test fun `medium is the original ball and capsule`() {
        val g = BallGeometry(BallSize.Medium, density)
        assertEquals(144, g.window); assertEquals(0, g.inset); assertEquals(24, g.margin)
        assertEquals(36, g.capsulePadH); assertEquals(18, g.capsuleGap)
        assertEquals(96, g.capsuleHeight(45f)) // 13sp at font scale 1 fits the original 32dp
    }

    @Test fun `every size keeps a 48dp touch target and the ball 8dp from the edge`() {
        for (size in BallSize.entries) {
            val g = BallGeometry(size, density)
            assertTrue(size.name, g.window >= 144)
            assertEquals(size.name, size.ballDp * 3, g.window - 2 * g.inset)
            assertEquals(size.name, 24, g.margin + g.inset)
            // The capsule sits 6dp from the drawn ball, not from the window around it.
            assertEquals(size.name, 18, g.capsuleGap + g.inset)
            assertEquals(size.name, g.margin, g.snapX(100, screenW))
            assertEquals(size.name, screenW - 24, g.snapX(900, screenW) + g.window - g.inset)
        }
        val small = BallGeometry(BallSize.Small, density)
        assertEquals(144, small.window); assertEquals(12, small.inset)
        assertEquals(180, BallGeometry(BallSize.Large, density).window)
    }

    @Test fun `the capsule grows with the step and with the system font size`() {
        val heights = BallSize.entries.map { BallGeometry(it, density).capsuleHeight(0f) }
        assertEquals(heights.sorted(), heights)
        assertTrue(BallSize.entries.all { it.textSp >= 12f })
        // A large system font: taller than the minimum instead of clipping the text.
        val g = BallGeometry(BallSize.Medium, density)
        assertEquals(90 + 2 * 18, g.capsuleHeight(90f))
    }

    @Test fun `resizing keeps the docked edge and the center height`() {
        val medium = BallGeometry(BallSize.Medium, density)
        val large = BallGeometry(BallSize.Large, density)
        val right = medium.snapX(900, screenW)
        val (x, y) = large.resized(right, 1000, medium.window, screenW, screenH)
        assertEquals(screenW - 180 - 24, x)
        assertEquals(1000 + 144 / 2, y + 180 / 2)
        val (lx, _) = large.resized(medium.margin, 1000, medium.window, screenW, screenH)
        assertEquals(24, lx)
        // Near the bottom it stays on screen.
        assertEquals(screenH - 180, large.resized(right, screenH - 144, medium.window, screenW, screenH).second)
        // Same size (a font size change): nothing moves.
        assertEquals(right to 500, medium.resized(right, 500, medium.window, screenW, screenH))
    }
}
