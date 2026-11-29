package io.github.jackwener.dsh.feature.conversation

import androidx.compose.foundation.text.input.selectAll
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #90: the draft carries its caret; programmatic text keeps working on top of it. */
class ComposerStateTest {
    @Test fun `setting the text puts the caret at the end`() {
        val s = ComposerState()
        s.text = "hello world"
        assertEquals("hello world", s.editor.text.toString())
        assertEquals(TextRange(11), s.editor.selection)
    }

    @Test fun `the caret moved in the editor stays when the same text is set again`() {
        val s = ComposerState()
        s.text = "hello world"
        s.editor.edit { placeCursorBeforeCharAt(5) }
        s.text = "hello world"
        assertEquals(TextRange(5), s.editor.selection)
        s.editor.edit { selectAll() }
        assertEquals(TextRange(0, 11), s.editor.selection)
    }

    @Test fun `edits in the editor are the draft text`() {
        val s = ComposerState()
        s.text = "/mo"
        s.editor.edit { replace(1, 3, "model") }
        assertEquals("/model", s.text)
        assertEquals("model", SlashCommands.query(s.text))
        s.clear()
        assertTrue(s.isEmpty)
        assertNull(SlashCommands.query(s.text))
    }
}
