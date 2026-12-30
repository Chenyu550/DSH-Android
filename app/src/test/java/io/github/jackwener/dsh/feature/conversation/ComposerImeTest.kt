package io.github.jackwener.dsh.feature.conversation

import android.app.Application
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.LocalView
import io.github.jackwener.dsh.core.data.Effort
import io.github.jackwener.dsh.core.model.PermissionPreset
import io.github.jackwener.dsh.core.provider.ModelChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * #100: "/" opens the command list while the keyboard keeps typing into the same editor. The list is part of
 * the composer, not a popup: a popup took the keyboard's key taps (switching 符号 → 字母) as taps outside it,
 * closed, cleared the "/" and dropped the keyboard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ComposerImeTest {
    @Test fun `the slash list keeps the editor, its input connection and the keyboard`() {
        val state = ComposerState()
        var view: View? = null
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            view = LocalView.current
            Composer(state, running = false, preset = PermissionPreset.Ask, onPreset = {}, model = ModelChoice(null, Models.first().first),
                providers = emptyList(), effort = Effort.High, onModel = { _, _ -> }, onEffort = {}, contextTokens = 0,
                onSend = {}, onStop = {}, actions = ComposerActions(onNewSession = {}, onAutomation = {}))
        }
        idle()
        state.focusRequest++ // focus the editor, keyboard up
        idle()
        val host = view!!
        assertTrue(host.hasFocus())
        // The keyboard's connection; a restarted input session (the field replaced, refocused) would orphan it.
        val ic: InputConnection = host.onCreateInputConnection(EditorInfo())!!

        ic.commitText("/", 1)
        idle()
        assertEquals("/", state.text)
        assertEquals("", SlashCommands.query(state.text)) // the full command list is up

        // Gboard / Simple Keyboard switching layouts: it settles any composition and re-reads around the caret.
        ic.beginBatchEdit(); ic.finishComposingText(); ic.endBatchEdit()
        ic.getTextBeforeCursor(64, 0); ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
        ic.setComposingRegion(0, 1); ic.finishComposingText()
        idle()
        assertEquals("/", state.text)
        assertTrue(host.hasFocus())
        assertNotNull(host.onCreateInputConnection(EditorInfo()))

        // Typing on: the same connection still edits the draft; the list filters and then gives way to plain text.
        ic.setComposingText("rew", 1); ic.finishComposingText()
        idle()
        assertEquals("/rew", state.text)
        ic.commitText("ind", 1)
        idle()
        assertEquals("/rewind", state.text)
        assertTrue(host.hasFocus())
    }

    private fun idle() = repeat(3) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
}
