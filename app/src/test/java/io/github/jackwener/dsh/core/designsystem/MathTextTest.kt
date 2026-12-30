package io.github.jackwener.dsh.core.designsystem

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import com.mikepenz.markdown.annotator.DefaultAnnotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotatorConfig
import io.github.jackwener.dsh.core.session.DshFlavour
import io.github.jackwener.dsh.core.session.MathMarkdown
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.junit.Assert.assertEquals
import org.junit.Test

class MathTextTest {
    /** The text the renderer shows for each paragraph of [markdown], formulas as their source (none typeset). */
    private fun shown(markdown: String): List<String> {
        val doc = MathMarkdown.prepare(markdown)
        val text = (doc.parts.single() as io.github.jackwener.dsh.core.session.MathPart.Markdown).text
        val formulas = doc.math.map { null }
        val settings = DefaultAnnotatorSettings(TextLinkStyles(), SpanStyle(), markdownAnnotator(markdownAnnotatorConfig()) { content, child ->
            annotateMath(content, child, doc.math, formulas)
        }, highlightSpanStyle = SpanStyle())
        val out = mutableListOf<String>()
        fun visit(n: ASTNode) {
            if (n.type == MarkdownElementTypes.PARAGRAPH) out += buildAnnotatedString { buildMarkdownAnnotatedString(text, n, settings) }.text
            else n.children.forEach(::visit)
        }
        visit(DshFlavour.parser.buildMarkdownTreeFromString(text))
        return out
    }

    @Test fun `a formula that cannot be typeset shows its source`() {
        assertEquals(listOf("设 \$a_1 * b_1\$ 与 \\(x\\)。"), shown("设 \$a_1 * b_1\$ 与 \\(x\\)。"))
    }

    @Test fun `a display formula in a list item gets a line of its own`() {
        assertEquals(listOf("第一步：\n\$\$\nx = 1\n\$\$\n然后"), shown("1. 第一步：\n   \$\$\n   x = 1\n   \$\$\n   然后"))
        assertEquals(listOf("\\[x\\]"), shown("- \\[x\\]"))
        assertEquals(listOf("a\n\\[x\\]"), shown("> a\n> \\[x\\]"))
    }

    @Test fun `an inline formula's baseline sits on the text's`() {
        // Text middle 4 px above the baseline; formula 10 px above, 3 below.
        val (h, top) = inlineBox(ascent = 10f, descent = 3f, center = -4f)
        val baselineInBox = h / 2 + 4f // where text-center alignment puts the text baseline in the box
        assertEquals(baselineInBox, top + 10f, 0.001f)
        assertEquals(true, top >= 0f && top + 13f <= h + 0.001f)
        // A deep formula (a fraction below the line) too.
        val (h2, top2) = inlineBox(ascent = 8f, descent = 12f, center = -4f)
        assertEquals(h2 / 2 + 4f, top2 + 8f, 0.001f)
        assertEquals(true, top2 >= 0f && top2 + 20f <= h2 + 0.001f)
    }
}
