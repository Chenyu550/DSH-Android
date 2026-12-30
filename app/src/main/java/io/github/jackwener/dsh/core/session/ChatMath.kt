package io.github.jackwener.dsh.core.session

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.flavours.gfm.HighlightDelimiterParser
import org.intellij.markdown.flavours.gfm.StrikeThroughDelimiterParser
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser
import org.intellij.markdown.parser.sequentialparsers.EmphasisLikeParser
import org.intellij.markdown.parser.sequentialparsers.SequentialParser
import org.intellij.markdown.parser.sequentialparsers.SequentialParserManager
import org.intellij.markdown.parser.sequentialparsers.impl.AutolinkParser
import org.intellij.markdown.parser.sequentialparsers.impl.BacktickParser
import org.intellij.markdown.parser.sequentialparsers.impl.EmphStrongDelimiterParser
import org.intellij.markdown.parser.sequentialparsers.impl.ImageParser
import org.intellij.markdown.parser.sequentialparsers.impl.InlineLinkParser
import org.intellij.markdown.parser.sequentialparsers.impl.ReferenceLinkParser

// ---- math in the chat (#104) --------------------------------------------------------------------

/**
 * A formula: its LaTeX, as written ([source], delimiters included), display or inline. [depth]: the lists
 * and quotes it is nested in (a display formula there stays in its block, on a line of its own).
 */
data class MathSpan(val latex: String, val source: String, val display: Boolean, val depth: Int = 0)

/**
 * A formula's place in a text: [start, end) of its source. [source] is that text with the lines after the
 * first unindented (and out of the quote the formula is in); [latex] is what the delimiters hold.
 */
data class MathMatch(val start: Int, val end: Int, val latex: String, val display: Boolean, val source: String = latex)

/**
 * Where the formulas of a markdown text are, by the delimiters mature renderers use: `$$…$$` and `\[…\]`
 * (display, may span lines), `$…$` and `\(…\)` (inline, within a paragraph). For `$` the pandoc rules keep
 * prices and shell variables text: the opening `$` is not followed by a space, the closing one is not
 * preceded by a space nor followed by a digit ("$5 and $10", "$HOME" stay as they are). `\$` is a dollar;
 * code spans and fenced code are skipped. An unclosed formula (still streaming) is text until it closes.
 */
object MathDelimiters {
    fun find(text: String): List<MathMatch> {
        val out = mutableListOf<MathMatch>()
        val n = text.length
        var fence: String? = null
        var lineStart = true
        var i = 0
        while (i < n) {
            if (lineStart) {
                lineStart = false
                val eol = text.indexOf('\n', i).let { if (it < 0) n else it }
                var body = i
                while (body < eol && (text[body] == ' ' || text[body] == '\t' || text[body] == '>')) body++
                val run = fenceRun(text, body, eol)
                val open = fence
                if (open != null) {
                    if (run != null && run[0] == open[0] && run.length >= open.length && text.substring(body + run.length, eol).isBlank()) fence = null
                    i = eol + 1
                    lineStart = true
                    continue
                }
                if (run != null) {
                    fence = run
                    i = eol + 1
                    lineStart = true
                    continue
                }
            }
            when (text[i]) {
                '\n' -> { lineStart = true; i++ }
                '\\' -> {
                    val next = text.getOrNull(i + 1)
                    val m = when (next) {
                        '(' -> closed(text, i, 2, "\\)", display = false)
                        '[' -> closed(text, i, 2, "\\]", display = true)
                        else -> null
                    }
                    if (m != null) { out += m; i = m.end } else i += if (next == '\n') 1 else 2
                }
                '`' -> i = afterCodeSpan(text, i)
                '$' -> {
                    val m = if (text.getOrNull(i + 1) == '$') closed(text, i, 2, "$$", display = true) else inlineDollar(text, i)
                    if (m != null) { out += m; i = m.end } else i += if (text.getOrNull(i + 1) == '$') 2 else 1
                }
                else -> i++
            }
        }
        return out
    }

    /** The backtick or tilde run that opens or closes a code fence at [at], or null. */
    private fun fenceRun(text: String, at: Int, eol: Int): String? {
        val c = text.getOrNull(at)?.takeIf { it == '`' || it == '~' } ?: return null
        var e = at
        while (e < eol && text[e] == c) e++
        // A backtick fence's info string has no backticks: "```x```" is a code span.
        if (c == '`' && text.indexOf('`', e).let { it in e until eol }) return null
        return if (e - at >= 3) text.substring(at, e) else null
    }

    /** Past the code span opening at [at] (CommonMark: closed by a backtick run of the same length), or past its backticks when none closes it. */
    private fun afterCodeSpan(text: String, at: Int): Int {
        var e = at
        while (e < text.length && text[e] == '`') e++
        val len = e - at
        var k = e
        while (k < text.length) {
            val c = text[k]
            if (c == '\n' && blankLineAfter(text, k)) break
            if (c == '`') {
                var r = k
                while (r < text.length && text[r] == '`') r++
                if (r - k == len) return r
                k = r
            } else k++
        }
        return e
    }

    /** A formula opened at [at] by a delimiter [open] chars long and closed by [close]; display ones may hold blank lines. */
    private fun closed(text: String, at: Int, open: Int, close: String, display: Boolean): MathMatch? {
        var j = at + open
        while (j < text.length) {
            if (text.startsWith(close, j)) {
                return if (text.substring(at + open, j).isBlank()) null else match(text, at, j + close.length, open, close.length, display)
            }
            when (text[j]) {
                '\\' -> j += 2
                '\n' -> if (!display && blankLineAfter(text, j)) return null else j++
                else -> j++
            }
        }
        return null
    }

    private fun inlineDollar(text: String, at: Int): MathMatch? {
        val first = text.getOrNull(at + 1) ?: return null
        if (first.isWhitespace()) return null
        var j = at + 1
        while (j < text.length) {
            when (text[j]) {
                '\\' -> j += 2
                '\n' -> if (blankLineAfter(text, j)) return null else j++
                '$' -> {
                    if (text[j - 1].isWhitespace() || text.getOrNull(j + 1)?.isDigit() == true) return null
                    return match(text, at, j + 1, 1, 1, display = false)
                }
                else -> j++
            }
        }
        return null
    }

    private fun match(text: String, start: Int, end: Int, open: Int, close: Int, display: Boolean): MathMatch {
        // The quote the formula starts in: its later lines carry the same `>` markers, which are not LaTeX.
        var k = start
        while (k > 0 && text[k - 1] != '\n') k--
        var quote = 0
        while (k < start && (text[k] == ' ' || text[k] == '\t' || text[k] == '>')) { if (text[k] == '>') quote++; k++ }
        val source = text.substring(start, end).split('\n').mapIndexed { i, line ->
            if (i == 0) line else {
                var b = 0
                var q = 0
                while (b < line.length && (line[b] == ' ' || line[b] == '\t' || (line[b] == '>' && q < quote))) { if (line[b] == '>') q++; b++ }
                line.substring(b)
            }
        }.joinToString("\n")
        return MathMatch(start, end, source.substring(open, source.length - close), display, source)
    }

    /** Whether the line after the line break at [nl] is blank (a paragraph ends there). */
    private fun blankLineAfter(text: String, nl: Int): Boolean {
        var k = nl + 1
        while (k < text.length && (text[k] == ' ' || text[k] == '\t')) k++
        return k < text.length && text[k] == '\n'
    }
}

/**
 * Formulas stand in the markdown the renderer parses as tokens of private-use characters, so their LaTeX
 * (`_`, `*`, `\\`, a line starting with `-`) is never read as markdown: `U+E000 <index> U+E001` inline,
 * `U+E002 <index> U+E001` display.
 */
object MathTokens {
    const val INLINE = ''
    const val DISPLAY = ''
    const val END = ''

    sealed interface Piece {
        data class Text(val text: String) : Piece
        data class Math(val index: Int, val display: Boolean) : Piece
    }

    fun of(index: Int, display: Boolean) = "${if (display) DISPLAY else INLINE}$index$END"

    fun has(s: CharSequence) = s.any { it == INLINE || it == DISPLAY }

    /** [s] cut into text and formula tokens, in order. */
    fun pieces(s: String): List<Piece> {
        val out = mutableListOf<Piece>()
        var cursor = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == INLINE || c == DISPLAY) {
                val end = s.indexOf(END, i + 1)
                val index = if (end > i + 1) s.substring(i + 1, end).toIntOrNull() else null
                if (index != null) {
                    if (i > cursor) out += Piece.Text(s.substring(cursor, i))
                    out += Piece.Math(index, c == DISPLAY)
                    i = end + 1
                    cursor = i
                    continue
                }
            }
            i++
        }
        if (cursor < s.length) out += Piece.Text(s.substring(cursor))
        return out
    }

    /** Whether only blanks (and quote markers) separate [at] from a display token that ends before it. */
    fun displayBefore(s: CharSequence, at: Int): Boolean {
        var k = at - 1
        while (k >= 0 && s[k].isGap()) k--
        if (k < 0 || s[k] != END) return false
        k--
        while (k >= 0 && s[k].isDigit()) k--
        return k >= 0 && s[k] == DISPLAY
    }

    /** Whether only blanks (and quote markers) separate [at] from a display token that starts after it. */
    fun displayAfter(s: CharSequence, at: Int): Boolean {
        var k = at
        while (k < s.length && s[k].isGap()) k++
        return k < s.length && s[k] == DISPLAY
    }

    private fun Char.isGap() = this == ' ' || this == '\t' || this == '\n' || this == '\r' || this == '>'
}

/** A text cut around its display formulas: markdown (formulas as [MathTokens]) and formulas shown as blocks. */
sealed interface MathPart {
    data class Markdown(val text: String) : MathPart
    data class Block(val index: Int) : MathPart
}

/** A markdown text ready to show with its formulas: the parts, and every formula the tokens index. */
data class MathDoc(val parts: List<MathPart>, val math: List<MathSpan>)

/**
 * GFM without its own `$` math: [MathDelimiters] decides what is a formula, and a `$` it leaves alone
 * stays a dollar (GFM's rules would turn "costs $100 and $50" into a "formula").
 */
object DshFlavour : GFMFlavourDescriptor(useSafeLinks = true, absolutizeAnchorLinks = false, makeHttpsAutoLinks = false, useTagFilter = false) {
    override val sequentialParserManager = object : SequentialParserManager() {
        override fun getParserSequence(): List<SequentialParser> = listOf(
            AutolinkParser(listOf(MarkdownTokenTypes.AUTOLINK, GFMTokenTypes.GFM_AUTOLINK)),
            BacktickParser(),
            ImageParser(),
            InlineLinkParser(),
            ReferenceLinkParser(),
            EmphasisLikeParser(EmphStrongDelimiterParser(), StrikeThroughDelimiterParser(), HighlightDelimiterParser()),
        )
    }
    val parser = MarkdownParser(this, cancellationToken = CancellationToken.NonCancellable)
}

/**
 * The formulas of a markdown text (#104), the way [MarkdownImages] takes out images: each becomes a token;
 * a display formula in a top-level paragraph is cut out and shown as a block of its own (full width,
 * scrolls sideways when wide); one nested in a list, quote or table stays in its block, on its own line.
 * A formula the markdown puts in code (an indented code block, raw HTML, a link address) stays text.
 */
object MathMarkdown {
    private val CODE = setOf(MarkdownElementTypes.CODE_FENCE, MarkdownElementTypes.CODE_BLOCK, MarkdownElementTypes.CODE_SPAN,
        MarkdownElementTypes.HTML_BLOCK, MarkdownTokenTypes.HTML_TAG, MarkdownElementTypes.LINK_DESTINATION, MarkdownElementTypes.AUTOLINK)
    private val NESTING = setOf(MarkdownElementTypes.LIST_ITEM, MarkdownElementTypes.BLOCK_QUOTE)

    private class Token(val start: Int, val end: Int)

    fun prepare(text: String): MathDoc {
        val plain = MathDoc(listOf(MathPart.Markdown(text)), emptyList())
        // Cheap exit for the common reply without any delimiter.
        if (!text.contains('$') && !text.contains("\\(") && !text.contains("\\[")) return plain
        var kept = MathDelimiters.find(text)
        // Formulas the markdown puts in code are given back and the rest tokenized again (a round or two at most).
        repeat(3) {
            if (kept.isEmpty()) return plain
            val buf = StringBuilder()
            val tokens = ArrayList<Token>(kept.size)
            var cursor = 0
            kept.forEachIndexed { i, m ->
                buf.append(text, cursor, m.start)
                val start = buf.length
                buf.append(MathTokens.of(i, m.display))
                tokens += Token(start, buf.length)
                cursor = m.end
            }
            buf.append(text, cursor, text.length)
            val tokenized = buf.toString()
            val root = DshFlavour.parser.buildMarkdownTreeFromString(tokenized)
            val code = mutableListOf<IntRange>()
            val nesting = mutableListOf<IntRange>()
            fun visit(node: ASTNode) {
                val range = node.startOffset until node.endOffset
                if (node.type in CODE) { code += range; return }
                if (node.type in NESTING) nesting += range
                node.children.forEach(::visit)
            }
            visit(root)
            val inCode = tokens.indices.filter { t -> code.any { tokens[t].start in it } }
            if (inCode.isNotEmpty()) {
                kept = kept.filterIndexed { i, _ -> i !in inCode }
                return@repeat
            }
            val math = kept.mapIndexed { i, m ->
                MathSpan(m.latex.trim(), m.source, m.display, nesting.count { tokens[i].start in it })
            }
            return MathDoc(split(tokenized, root, tokens, kept), math)
        }
        return plain
    }

    /** Display formulas in top-level paragraphs cut their paragraph; everything else stays markdown. */
    private fun split(text: String, root: ASTNode, tokens: List<Token>, kept: List<MathMatch>): List<MathPart> {
        val paragraphs = root.children.filter { it.type == MarkdownElementTypes.PARAGRAPH }.map { it.startOffset until it.endOffset }
        val blocks = tokens.indices.filter { i -> kept[i].display && paragraphs.any { tokens[i].start in it } }
        if (blocks.isEmpty()) return listOf(MathPart.Markdown(text))
        val parts = mutableListOf<MathPart>()
        var cursor = 0
        fun flush(end: Int) {
            val t = text.substring(cursor, end).trim('\n')
            if (t.isNotBlank()) parts += MathPart.Markdown(t)
        }
        blocks.forEach { i ->
            flush(tokens[i].start)
            parts += MathPart.Block(i)
            cursor = tokens[i].end
        }
        flush(text.length)
        return parts
    }
}
