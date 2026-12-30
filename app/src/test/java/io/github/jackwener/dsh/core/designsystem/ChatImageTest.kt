package io.github.jackwener.dsh.core.designsystem

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatImageTest {
    @Test fun `stickers keep their size, large images shrink to fit and never grow`() {
        assertEquals(DpSize(240.dp, 200.dp), fitImage(240, 200, 360.dp, 320.dp))
        assertEquals(DpSize(144.dp, 320.dp), fitImage(1080, 2400, 360.dp, 320.dp))
        assertEquals(DpSize(360.dp, 240.dp), fitImage(1200, 800, 360.dp, 320.dp))
        assertEquals(DpSize(24.dp, 24.dp), fitImage(16, 16, 360.dp, 320.dp))
    }

    @Test fun `saved images keep their real type`() {
        assertEquals("image/gif", ImageFiles.sniff("GIF89a".toByteArray()))
        assertEquals("image/png", ImageFiles.sniff(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D)))
        assertEquals("image/webp", ImageFiles.sniff("RIFF\u0000\u0000\u0000\u0000WEBPVP8".toByteArray()))
        assertNull(ImageFiles.sniff("<svg".toByteArray()))
    }
}
