package io.github.jackwener.dsh.core.designsystem

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.utils.getUnescapedTextInNode
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.session.MathSpan
import io.github.jackwener.dsh.core.session.MathTokens
import io.ratex.RaTeXEngine
import io.ratex.RaTeXFontLoader
import io.ratex.RaTeXRenderer
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode

// ---- math in the chat (#104) --------------------------------------------------------------------

/** A formula typeset by RaTeX: its box in px, the baseline [ascent] below its top. */
class Formula internal constructor(private val renderer: RaTeXRenderer) {
    val width = renderer.widthPx
    val ascent = renderer.heightPx
    val descent = renderer.depthPx
    fun draw(canvas: android.graphics.Canvas) = renderer.draw(canvas)
}

/**
 * Typesetting with a cache by LaTeX, mode, size and color: a streaming reply sets each formula once, not on
 * every token. A formula RaTeX cannot parse (or a phone where its library cannot load) gives null, and the
 * caller shows the source.
 */
object Formulas {
    private data class Key(val latex: String, val display: Boolean, val px: Float, val color: Int)
    private object Failed
    private val cache = LruCache<Key, Any>(400)
    @Volatile private var unavailable = false

    fun get(context: Context, latex: String, display: Boolean, px: Float, color: Int): Formula? {
        if (unavailable) return null
        val key = Key(latex, display, px, color)
        cache.get(key)?.let { return it as? Formula }
        val f = try {
            RaTeXFontLoader.ensureLoaded(context.applicationContext)
            Formula(RaTeXRenderer(RaTeXEngine.parseBlocking(latex, display, color), px) { RaTeXFontLoader.getTypeface(it) })
        } catch (e: LinkageError) {
            unavailable = true
            null
        } catch (e: Exception) {
            null
        }
        cache.put(key, f ?: Failed)
        return f
    }
}

/** Math is set a little larger than the text around it (KaTeX: 1.21em; CJK text reads larger, so less). */
internal const val MATH_SCALE = 1.1f

/**
 * Where an inline formula sits in its line. Compose's text-center alignment puts a placeholder's middle on
 * the text's middle ([center]: (ascent + descent) / 2 of the font, px below the baseline, so negative); a
 * placeholder tall enough for the formula's [ascent] and [descent] on both sides of that middle puts the
 * formula's baseline on the text's. Returns the placeholder's height and the formula's top in it.
 */
internal fun inlineBox(ascent: Float, descent: Float, center: Float): Pair<Float, Float> {
    val half = maxOf(ascent + center, descent - center, 0f)
    return 2 * half to half - center - ascent
}

/** The inline content of a text's formulas, keyed as [mathKey]; a formula that failed has none (its source stays). */
@Composable
internal fun mathInlineContent(math: List<MathSpan>, formulas: List<Formula?>, textStyle: TextStyle, maxWidth: Dp): Map<String, InlineTextContent> {
    val density = LocalDensity.current
    val label = stringResource(R.string.math_copy)
    return remember(math, formulas, textStyle.fontSize, maxWidth, density, label) { buildMap {
        val center = with(density) {
            val m = Paint().apply { typeface = Typeface.DEFAULT; textSize = textStyle.fontSize.toPx() }.fontMetrics
            (m.ascent + m.descent) / 2
        }
        math.forEachIndexed { i, span ->
            val f = formulas.getOrNull(i) ?: return@forEachIndexed
            val (height, top) = inlineBox(f.ascent, f.descent, center)
            // Lists and quotes indent their text; a wider formula scrolls sideways in its line.
            val cap = with(density) { (maxWidth - NEST_INDENT * span.depth).coerceAtLeast(48.dp).toPx() }
            val width = minOf(f.width, cap)
            put(mathKey(i), InlineTextContent(with(density) { Placeholder(width.toSp(), height.toSp(), PlaceholderVerticalAlign.TextCenter) }) {
                Box(Modifier.fillMaxSize().copyOnLongPress(span.latex, label)
                    .then(if (f.width > width) Modifier.horizontalScroll(rememberScrollState()) else Modifier)) {
                    FormulaCanvas(f, Modifier.offset(y = with(density) { top.toDp() }))
                }
            })
        }
    } }
}

/** How far a list or quote level indents its text (a little more than markdownPadding's, to be safe). */
private val NEST_INDENT = 28.dp

internal fun mathKey(i: Int) = "dsh-math-$i"

/**
 * Formula tokens in the markdown's text become inline content (their source is the alternate text: what
 * selecting and copying gives); a formula that failed is its source. A display formula nested in a block
 * gets a line of its own: the line breaks and indentation around it are dropped and it puts its own.
 */
internal fun AnnotatedString.Builder.annotateMath(content: String, child: ASTNode, math: List<MathSpan>, formulas: List<Formula?>): Boolean =
    when (child.type) {
        MarkdownTokenTypes.TEXT -> {
            val raw = child.getUnescapedTextInNode(content)
            if (!MathTokens.has(raw)) false
            else {
                val pieces = MathTokens.pieces(raw)
                pieces.forEachIndexed { p, piece ->
                    when (piece) {
                        is MathTokens.Piece.Text -> append(piece.text)
                        is MathTokens.Piece.Math -> {
                            val span = math.getOrNull(piece.index)
                            if (span == null) return@forEachIndexed
                            val display = piece.display
                            if (display && length > 0 && !toAnnotatedString().text.endsWith('\n')) append('\n')
                            if (formulas.getOrNull(piece.index) != null) appendInlineContent(mathKey(piece.index), span.source) else append(span.source)
                            val more = pieces.drop(p + 1).any { it !is MathTokens.Piece.Text || it.text.isNotBlank() } ||
                                child.parent?.children?.dropWhile { it !== child }?.drop(1)
                                    ?.any { it.type != MarkdownTokenTypes.EOL && it.type != MarkdownTokenTypes.WHITE_SPACE } == true
                            if (display && more) append('\n')
                        }
                    }
                }
                true
            }
        }
        MarkdownTokenTypes.EOL, MarkdownTokenTypes.WHITE_SPACE ->
            MathTokens.displayBefore(content, child.startOffset) || MathTokens.displayAfter(content, child.endOffset)
        else -> false
    }

/** A display formula as a block: centered, scrolls sideways when wider than [maxWidth]; its source if it failed. */
@Composable
internal fun MathBlock(span: MathSpan, f: Formula?, maxWidth: Dp, textStyle: TextStyle) {
    if (f == null) {
        Text(span.source, Modifier.padding(vertical = 4.dp), style = textStyle)
        return
    }
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Box(Modifier.widthIn(min = if (maxWidth == Dp.Infinity) 0.dp else maxWidth).padding(vertical = 4.dp).copyOnLongPress(span.latex, stringResource(R.string.math_copy)),
            contentAlignment = Alignment.Center) {
            FormulaCanvas(f)
        }
    }
}

@Composable
private fun FormulaCanvas(f: Formula, modifier: Modifier = Modifier) {
    val size = with(LocalDensity.current) { Modifier.size(f.width.toDp(), (f.ascent + f.descent).toDp()) }
    Spacer(modifier.then(size).drawBehind { drawIntoCanvas { f.draw(it.nativeCanvas) } })
}

/** A long press copies the formula's LaTeX (also a TalkBack action); TalkBack reads the LaTeX. */
@Composable
private fun Modifier.copyOnLongPress(latex: String, label: String): Modifier {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    return pointerInput(latex) { detectTapGestures(onLongPress = { copyFormula(context, haptics, latex) }) }
        .semantics {
            contentDescription = latex
            onLongClick(label) { copyText(context, latex); true }
        }
}

private fun copyFormula(context: Context, haptics: HapticFeedback, latex: String) {
    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    copyText(context, latex)
}

/** The formulas of a text typeset at [textStyle]'s size (× [MATH_SCALE]) in [color]. */
internal fun typeset(context: Context, density: Density, math: List<MathSpan>, textStyle: TextStyle, color: Int): List<Formula?> {
    val px = with(density) { textStyle.fontSize.toPx() } * MATH_SCALE
    return math.map { Formulas.get(context, it.latex, it.display, px, color) }
}
