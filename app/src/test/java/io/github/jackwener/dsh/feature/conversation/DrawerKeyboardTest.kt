package io.github.jackwener.dsh.feature.conversation

import android.app.Application
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalView
import io.github.jackwener.dsh.core.data.Effort
import io.github.jackwener.dsh.core.model.PermissionPreset
import io.github.jackwener.dsh.core.provider.ModelChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

/** #118: the drawer sliding out takes the composer's focus (and so the keyboard) but leaves its draft. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@Suppress("DEPRECATION") @SQLiteMode(SQLiteMode.Mode.LEGACY)
class DrawerKeyboardTest {
    @Test fun `opening the drawer drops the composer's focus and keeps the draft`() {
        val state = ComposerState()
        var view: View? = null
        lateinit var drawer: DrawerState
        lateinit var scope: CoroutineScope
        var composerFocused = false
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            view = LocalView.current
            drawer = rememberDrawerState(DrawerValue.Closed)
            scope = rememberCoroutineScope()
            DrawerTakesKeyboard(drawer)
            ModalNavigationDrawer(drawerState = drawer, drawerContent = { ModalDrawerSheet { Text("sessions") } }) {
                Box(Modifier.onFocusChanged { composerFocused = it.hasFocus }) {
                    Composer(state, running = false, preset = PermissionPreset.Ask, onPreset = {}, model = ModelChoice(null, Models.first().first),
                        providers = emptyList(), effort = Effort.High, onModel = { _, _ -> }, onEffort = {}, contextTokens = 0,
                        onSend = {}, onStop = {}, actions = ComposerActions(onNewSession = {}, onAutomation = {}))
                }
            }
        }
        idle()
        state.focusRequest++
        idle()
        val host = view!!
        // A phone in touch mode: outside it, View.clearFocus hands focus straight back to the first focusable (the editor).
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(host, "mAttachInfo"), "mInTouchMode", true)
        assertTrue(composerFocused)
        host.onCreateInputConnection(EditorInfo())!!.run { setComposingText("half a thou", 1) }
        idle()

        scope.launch { drawer.snapTo(DrawerValue.Open) }
        idle()
        assertEquals(DrawerValue.Open, drawer.targetValue)
        assertFalse(composerFocused)
        assertEquals("half a thou", state.text)

        // Back from the drawer, the composer picks up where it was.
        scope.launch { drawer.snapTo(DrawerValue.Closed) }
        idle()
        state.focusRequest++
        idle()
        assertTrue(composerFocused)
        host.onCreateInputConnection(EditorInfo())!!.commitText("ght", 1)
        idle()
        assertEquals("half a thought", state.text)
    }

    private fun idle() = repeat(3) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
}
