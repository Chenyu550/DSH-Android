package io.github.jackwener.dsh.core.designsystem

import android.app.Activity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker

/*
 * Large screens (#122): layouts follow the window's size, never the device model, so split screen,
 * small windows, tablets and both sides of a foldable go through the same rules.
 */

/** From this window width the session list can stand beside the conversation. */
val MediumWidth = 600.dp
/** From this window width a second pane (trajectory, settings detail) opens beside the first. */
val ExpandedWidth = 840.dp
/** The widest a column of messages, cards or settings gets; a wider pane centres it. */
val ReadableWidth = 760.dp

/** The app window's size (not the screen's). */
@Composable
fun windowSize(): DpSize = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { DpSize(it.width.toDp(), it.height.toDp()) } }

/** Fills the pane up to [max], centred beyond it. */
fun Modifier.readable(max: Dp = ReadableWidth): Modifier =
    fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = max).fillMaxWidth()

/**
 * A hinge that splits the window in two (half-folded, or a physical gap), in window coordinates from
 * the left ([vertical]: held like a book) or from the top (standing like a laptop). A flat inner
 * screen has none.
 */
data class WindowFold(val vertical: Boolean, val start: Dp, val end: Dp)

val LocalFold = compositionLocalOf<WindowFold?> { null }

@Composable
fun ProvideFold(activity: Activity, content: @Composable () -> Unit) {
    val bounds by produceState<FoldingFeature?>(null, activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity)
            .collect { info -> value = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { it.isSeparating } }
    }
    val density = LocalDensity.current
    val fold = bounds?.let { f ->
        val vertical = f.orientation == FoldingFeature.Orientation.VERTICAL
        with(density) {
            if (vertical) WindowFold(true, f.bounds.left.toDp(), f.bounds.right.toDp()) else WindowFold(false, f.bounds.top.toDp(), f.bounds.bottom.toDp())
        }
    }
    CompositionLocalProvider(LocalFold provides fold, content = content)
}

/** A dialog's content, kept off the hinge: in the right half (book), or the upper one (laptop; the keyboard takes the lower). */
@Composable
fun Modifier.besideFold(): Modifier {
    val fold = LocalFold.current ?: return this
    return layout { m, cs ->
        val start = fold.start.roundToPx(); val end = fold.end.roundToPx()
        when {
            fold.vertical && cs.hasBoundedWidth && cs.maxWidth > end -> {
                val half = cs.maxWidth - end
                val p = m.measure(Constraints(maxWidth = half, maxHeight = cs.maxHeight))
                layout(cs.maxWidth, p.height) { p.place(end + (half - p.width) / 2, 0) }
            }
            // Not taller than the upper half (the keyboard is up, or a short window): nothing to avoid.
            !fold.vertical && cs.hasBoundedHeight && cs.maxHeight > end && start > 0 -> {
                val p = m.measure(Constraints(maxWidth = cs.maxWidth, maxHeight = start))
                layout(p.width, cs.maxHeight) { p.place(0, (start - p.height) / 2) }
            }
            else -> m.measure(cs).let { p -> layout(p.width, p.height) { p.place(0, 0) } }
        }
    }
}
