package io.github.jackwener.dsh.core.designsystem

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test

/** #90: a value replaced from outside (trimmed, filtered, loaded) keeps the caret sensibly. */
class TextSyncTest {
    @Test fun `a caret at the end follows the end`() {
        assertEquals(TextRange(9), TextSync.selectionAfter("", TextRange(0), "loaded…!!"))
        assertEquals(TextRange(4), TextSync.selectionAfter("host ", TextRange(5), "host"))
    }

    @Test fun `a caret or selection inside stays, clamped to the new text`() {
        assertEquals(TextRange(3), TextSync.selectionAfter("12a34", TextRange(3), "1234"))
        assertEquals(TextRange(2), TextSync.selectionAfter("abcdef", TextRange(2), "ab"))
        assertEquals(TextRange(1, 3), TextSync.selectionAfter("abcdef", TextRange(1, 3), "abcd"))
        assertEquals(TextRange(1, 2), TextSync.selectionAfter("abcdef", TextRange(1, 5), "ab"))
    }
}
