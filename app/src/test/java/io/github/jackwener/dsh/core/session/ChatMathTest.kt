package io.github.jackwener.dsh.core.session

import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMathTest {
    /** The formulas found in [text], as `latex` (inline) or `[latex]` (display). */
    private fun found(text: String) = MathDelimiters.find(text).map { if (it.display) "[${it.latex}]" else it.latex }

    // ---- delimiters ------------------------------------------------------------------------------

    @Test fun `the four delimiters`() {
        assertEquals(listOf("x^2", "[\\frac{a}{b}]", "y", "[z]"), found("a \$x^2\$ b \$\$\\frac{a}{b}\$\$ c \\(y\\) d \\[z\\]"))
        assertEquals(listOf("[\n\\int_0^1 f\n]"), found("\$\$\n\\int_0^1 f\n\$\$"))
        assertEquals(listOf("[\n\\sum_i x_i\n]"), found("\\[\n\\sum_i x_i\n\\]"))
    }

    @Test fun `prices and shell variables are not formulas`() {
        assertEquals(emptyList<String>(), found("It costs \$5 and \$10."))
        assertEquals(emptyList<String>(), found("from \$5 to \$10"))
        assertEquals(emptyList<String>(), found("\$5/\$10 a month"))
        assertEquals(emptyList<String>(), found("价格是\$5和\$10"))
        assertEquals(emptyList<String>(), found("echo \$HOME then \$PATH"))
        assertEquals(emptyList<String>(), found("| \$5 | \$10 |\n|---|---|"))
        assertEquals(emptyList<String>(), found("run \$ ls -la \$"))
        assertEquals(emptyList<String>(), found("a lone \$ sign"))
    }

    @Test fun `pandoc rules for single dollars`() {
        // Opening $ followed by a space, closing $ preceded by a space: no formula.
        assertEquals(emptyList<String>(), found("\$ x\$"))
        assertEquals(emptyList<String>(), found("\$x \$"))
        // Closing $ followed by a digit: no formula.
        assertEquals(emptyList<String>(), found("\$x\$5"))
        // Followed by letters or punctuation is fine: "the \$n\$th term", "\$x\$-axis", Chinese right after.
        assertEquals(listOf("n", "x", "x"), found("the \$n\$th term, the \$x\$-axis, 设\$x\$为实数"))
        // A failed opener does not swallow the next formula.
        assertEquals(listOf("y"), found("a \$x \$y\$"))
    }

    @Test fun `escaped dollars and backslashes`() {
        assertEquals(emptyList<String>(), found("\\\$5 and \\\$6\$"))
        assertEquals(listOf("\\\$5"), found("\$\\\$5\$"))
        // An escaped backslash before ( is not \( .
        assertEquals(emptyList<String>(), found("a \\\\(b\\\\)"))
        // \\ inside a display formula (a line break) does not close \] early.
        assertEquals(listOf("[a \\\\[2pt] b]"), found("\\[a \\\\[2pt] b\\]"))
        assertEquals(listOf("[\\text{cost \$5}]"), found("\$\$\\text{cost \$5}\$\$"))
    }

    @Test fun `code spans and fences are untouched`() {
        assertEquals(emptyList<String>(), found("`\$x\$` and ``a \$y\$ ` b``"))
        assertEquals(emptyList<String>(), found("```sh\necho \$HOME\$x\$\n```"))
        assertEquals(emptyList<String>(), found("~~~~\n\$\$a\$\$\n~~~~"))
        assertEquals(listOf("z"), found("```\n\$x\$\n```\n\$z\$"))
        // A fence still open (streaming) keeps the rest as code.
        assertEquals(emptyList<String>(), found("```py\nprint('\$x\$')"))
        // In a list or a quote.
        assertEquals(emptyList<String>(), found("- item\n  ```\n  \$x\$\n  ```"))
        assertEquals(emptyList<String>(), found("> ```\n> \$x\$\n> ```"))
        // A fence after a backslash line break; a one-line triple-backtick code span is no fence.
        assertEquals(emptyList<String>(), found("a\\\n```\n\$x\$\n```"))
        assertEquals(listOf("y"), found("```\$x\$``` then \$y\$"))
        // A backtick that opens no span is text.
        assertEquals(listOf("x"), found("a ` b \$x\$"))
        // `$` between code spans does not pair across them.
        assertEquals(emptyList<String>(), found("`\$x` and `\$y`"))
    }

    @Test fun `unclosed formulas stay text while streaming`() {
        assertEquals(emptyList<String>(), found("设 \$x^2 + "))
        assertEquals(emptyList<String>(), found("\$\$\n\\frac{a}{b}\n\$"))
        assertEquals(emptyList<String>(), found("\\[\\sum"))
        assertEquals(emptyList<String>(), found("\\(x"))
        assertEquals(listOf("a"), found("\$a\$ and \$b"))
    }

    @Test fun `inline formulas stay within a paragraph, display ones may span blank lines`() {
        assertEquals(emptyList<String>(), found("\$a\n\nb\$"))
        assertEquals(listOf("a\nb"), found("\$a\nb\$"))
        assertEquals(emptyList<String>(), found("\\(a\n\nb\\)"))
        assertEquals(listOf("[a\n\nb]"), found("\$\$a\n\nb\$\$"))
        assertEquals(emptyList<String>(), found("\$\$  \$\$"))
    }

    // ---- markdown ----------------------------------------------------------------------------------

    private fun md(t: String) = MathPart.Markdown(t)
    private fun t(i: Int, display: Boolean = false) = MathTokens.of(i, display)

    @Test fun `a reply without delimiters is returned as is`() {
        val text = "# Title\n\nplain *text*"
        assertEquals(MathDoc(listOf(md(text)), emptyList()), MathMarkdown.prepare(text))
    }

    @Test fun `inline formulas become tokens, their LaTeX safe from markdown`() {
        val doc = MathMarkdown.prepare("设 \$a_1 * b_1\$ 与 \\(x_*\\)。")
        assertEquals(listOf(md("设 ${t(0)} 与 ${t(1)}。")), doc.parts)
        assertEquals(listOf(MathSpan("a_1 * b_1", "\$a_1 * b_1\$", false), MathSpan("x_*", "\\(x_*\\)", false)), doc.math)
    }

    @Test fun `a top-level display formula is a block of its own`() {
        val doc = MathMarkdown.prepare("求根公式：\n\n\$\$\nx = \\frac{-b \\pm \\sqrt{b^2-4ac}}{2a}\n\$\$\n\n其中 \$a \\ne 0\$。")
        assertEquals(listOf(md("求根公式："), MathPart.Block(0), md("其中 ${t(1)}。")), doc.parts)
        assertEquals("x = \\frac{-b \\pm \\sqrt{b^2-4ac}}{2a}", doc.math[0].latex)
        assertTrue(doc.math[0].display)
        // One inside a paragraph cuts it.
        assertEquals(listOf(md("where"), MathPart.Block(0), md("and so on")), MathMarkdown.prepare("where\n\\[ E = mc^2 \\]\nand so on").parts)
    }

    @Test fun `a display formula whose lines look like markdown stays one formula`() {
        val text = "\$\$\n\\begin{aligned}\na &= b \\\\\n- c &= d \\\\\n# e &= f\n\\end{aligned}\n\$\$"
        val doc = MathMarkdown.prepare(text)
        assertEquals(listOf(MathPart.Block(0)), doc.parts)
        assertEquals("\\begin{aligned}\na &= b \\\\\n- c &= d \\\\\n# e &= f\n\\end{aligned}", doc.math[0].latex)
    }

    @Test fun `a display formula in a list stays in its item`() {
        val doc = MathMarkdown.prepare("1. 第一步：\n   \$\$\n   x = 1\n   \$\$\n2. 第二步")
        assertEquals(listOf(md("1. 第一步：\n   ${t(0, true)}\n2. 第二步")), doc.parts)
        assertEquals(MathSpan("x = 1", "\$\$\nx = 1\n\$\$", true, depth = 1), doc.math[0])
    }

    @Test fun `a display formula in a quote leaves the quote markers out of its LaTeX`() {
        val doc = MathMarkdown.prepare("> 由\n> \$\$\n> a \\\\\n>  b > c\n> \$\$\n> 得")
        assertEquals(MathSpan("a \\\\\nb > c", "\$\$\na \\\\\nb > c\n\$\$", true, depth = 1), doc.math.single())
    }

    @Test fun `formulas the markdown puts in code stay text`() {
        // An indented code block, raw HTML and a link address.
        val text = "para\n\n    code \$x\$\n\n<div>\$y\$</div>\n\n[l](http://a/\$b\$c) and \$z\$"
        val doc = MathMarkdown.prepare(text)
        assertEquals(listOf("z"), doc.math.map { it.latex })
        assertEquals(listOf(md("para\n\n    code \$x\$\n\n<div>\$y\$</div>\n\n[l](http://a/\$b\$c) and ${t(0)}")), doc.parts)
    }

    @Test fun `tokens survive the markdown parser as plain text`() {
        val text = "**粗 ${t(0)}** ${t(12, true)}\n- ${t(3)}x"
        val root = DshFlavour.parser.buildMarkdownTreeFromString(text)
        val texts = mutableListOf<String>()
        fun visit(n: ASTNode) {
            if (n.type == MarkdownTokenTypes.TEXT) texts += text.substring(n.startOffset, n.endOffset)
            n.children.forEach(::visit)
        }
        visit(root)
        assertTrue(texts.toString(), t(0) in texts && t(12, true) in texts && texts.any { it.startsWith(t(3)) })
    }

    @Test fun `a dollar the delimiters leave alone stays a dollar, not GFM math`() {
        val text = "costs \$100 and \$50"
        val root = DshFlavour.parser.buildMarkdownTreeFromString(text)
        fun types(n: ASTNode): List<String> = listOf(n.type.name) + n.children.flatMap(::types)
        assertFalse(types(root).toString(), types(root).any { it.contains("MATH") })
    }

    // ---- tokens ------------------------------------------------------------------------------------

    @Test fun `token pieces and display neighbours`() {
        val s = "a ${t(0)} b ${t(1, true)}"
        assertEquals(listOf(MathTokens.Piece.Text("a "), MathTokens.Piece.Math(0, false), MathTokens.Piece.Text(" b "), MathTokens.Piece.Math(1, true)),
            MathTokens.pieces(s))
        assertEquals(listOf(MathTokens.Piece.Text("x\uE000y")), MathTokens.pieces("x\uE000y"))
        val d = "Step:\n   ${t(4, true)}\n> then"
        assertTrue(MathTokens.displayAfter(d, d.indexOf('\n')))
        assertTrue(MathTokens.displayBefore(d, d.lastIndexOf('\n')))
        assertFalse(MathTokens.displayBefore(d, d.indexOf('\n')))
        val i = "a ${t(4)}\nb"
        assertFalse(MathTokens.displayBefore(i, i.indexOf('\n')))
    }
}
