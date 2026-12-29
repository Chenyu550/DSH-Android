package io.github.jackwener.dsh.feature.conversation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.jackwener.dsh.core.designsystem.LocalFold
import io.github.jackwener.dsh.core.designsystem.WindowFold
import io.github.jackwener.dsh.core.designsystem.besideFold
import io.github.jackwener.dsh.core.designsystem.readable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** #122: widths follow the pane, dialogs keep off the hinge, and a fold does not restart the activities. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w1200dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@Suppress("DEPRECATION") @SQLiteMode(SQLiteMode.Mode.LEGACY)
class WindowChangeTest {
    private var pane by mutableStateOf(400.dp)
    private var fold by mutableStateOf<WindowFold?>(null)
    private lateinit var at: Rect

    @Test fun `a bubble is 82 percent of its pane, not of the screen`() {
        show { Box(Modifier.requiredWidth(pane)) { Box(Modifier.bubbleWidth().fillMaxWidth().height(10.dp).onGloballyPositioned { at = it.boundsInRoot() }) } }
        // A phone's: (item + its margins) * 0.82, as before.
        assertEquals((432 * 0.82f).toInt(), at.width.toInt())
        pane = 260.dp; idle()
        assertEquals((292 * 0.82f).toInt(), at.width.toInt())
    }

    @Test fun `messages stop growing and stand in the middle of a wide pane`() {
        show { Column(Modifier.fillMaxSize()) { Box(Modifier.readable().height(10.dp).onGloballyPositioned { at = it.boundsInRoot() }) } }
        assertEquals(760, at.width.toInt()); assertEquals(220, at.left.toInt())
    }

    @Test fun `a dialog keeps to one side of the hinge`() {
        show {
            CompositionLocalProvider(LocalFold provides fold) {
                Box(Modifier.besideFold().fillMaxWidth().height(100.dp)) { Box(Modifier.fillMaxSize().onGloballyPositioned { at = it.boundsInRoot() }) }
            }
        }
        assertEquals(1200, at.width.toInt())
        fold = WindowFold(true, 590.dp, 610.dp); idle()
        assertTrue("$at", at.left >= 610 && at.right <= 1200)
        fold = WindowFold(false, 390.dp, 410.dp); idle()
        assertTrue("$at", at.top >= 0 && at.bottom <= 390 && at.height > 0)
    }

    @Test fun `folding keeps the activities, their keyboard and their web pages`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        for (name in listOf(".MainActivity", ".feature.quick.QuickActivity")) {
            val tag = manifest.substringAfter("<activity\n            android:name=\"$name\"").substringBefore(">")
            val handled = Regex("configChanges=\"([^\"]*)\"").find(tag)?.groupValues?.get(1).orEmpty().split('|')
            assertTrue("$name: $handled", handled.containsAll(listOf("orientation", "screenSize", "smallestScreenSize", "screenLayout", "density")))
        }
    }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f), content = content)
        }
        idle()
    }

    private fun idle() = repeat(3) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
}
