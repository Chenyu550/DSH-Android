package io.github.jackwener.dsh.feature.conversation

import android.app.Application
import android.graphics.Bitmap
import android.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #96: a camera photo stored sideways (EXIF orientation) is attached upright. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class PhotoOrientationTest {
    private val landscape = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888)

    @Test fun `a normal photo is kept as is`() {
        assertSame(landscape, upright(landscape, ExifInterface.ORIENTATION_NORMAL))
        assertSame(landscape, upright(landscape, ExifInterface.ORIENTATION_UNDEFINED))
    }

    @Test fun `quarter turns swap the sides`() {
        for (o in listOf(ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSPOSE)) {
            val b = upright(landscape, o)
            assertEquals(30 to 40, b.width to b.height)
        }
        val b = upright(landscape, ExifInterface.ORIENTATION_ROTATE_180)
        assertEquals(40 to 30, b.width to b.height)
    }
}
