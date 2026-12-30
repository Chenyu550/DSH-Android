package io.github.jackwener.dsh.service

import io.github.jackwener.dsh.core.data.BallSize
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pixel sizes of the floating ball and its status capsule for a [BallSize] (#117). The ball's window never
 * drops below a 48dp touch target: a smaller ball is drawn inset inside it, and the window docks closer to the
 * edge by that inset so the ball itself keeps its 8dp from the edge at every size.
 */
internal class BallGeometry(size: BallSize, density: Float) {
    private val ball = (size.ballDp * density).roundToInt()
    /** The overlay window's side (the touch target). */
    val window = max(ball, (MIN_TOUCH_DP * density).roundToInt())
    /** Padding around the drawn ball inside the window. */
    val inset = (window - ball) / 2
    /** Window x distance from the screen edge when docked. */
    val margin = (EDGE_DP * density).roundToInt() - inset
    /** The capsule's text grows with the step; everything around it follows the text. */
    private val k = size.textSp / BallSize.Medium.textSp
    val capsulePadH = (12 * density * k).roundToInt()
    val capsuleGap = (6 * density).roundToInt() - inset
    private val capsuleMin = (32 * density * k).roundToInt()
    private val capsulePadV = (6 * density * k).roundToInt()

    /** Capsule height for one line of [lineHeightPx]: a larger system font size makes it taller instead of clipping. */
    fun capsuleHeight(lineHeightPx: Float) = max(capsuleMin, ceil(lineHeightPx).toInt() + 2 * capsulePadV)

    /** Docked x: the nearer side, by the window's center. */
    fun snapX(x: Int, screenW: Int) = if (x + window / 2 < screenW / 2) margin else screenW - window - margin

    /**
     * Where a window of [oldWindow] at ([x], [y]) goes at this size: the same edge, the same center height,
     * kept on screen.
     */
    fun resized(x: Int, y: Int, oldWindow: Int, screenW: Int, screenH: Int): Pair<Int, Int> {
        val side = if (x + oldWindow / 2 < screenW / 2) 0 else screenW
        val cy = y + oldWindow / 2
        return snapX(side, screenW) to (cy - window / 2).coerceIn(0, (screenH - window).coerceAtLeast(0))
    }

    companion object {
        const val MIN_TOUCH_DP = 48
        const val EDGE_DP = 8
    }
}
