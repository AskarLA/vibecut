package com.vibecut.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.model.FrameFormat
import com.vibecut.app.model.FrameFormats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FrameFormatsTest {
    @Test fun labelPresets() {
        for ((name, f) in FrameFormats.PRESETS) assertEquals(name, FrameFormats.label(f))
    }

    @Test fun labelCustom() {
        assertEquals("1234×567", FrameFormats.label(FrameFormat(1234, 567)))
        assertEquals("9:16", FrameFormats.label(FrameFormat(720, 1280)))
    }

    @Test fun exportSizes() {
        assertEquals(1080 to 1920, FrameFormats.exportSize(FrameFormat.VERTICAL, 1080))
        assertEquals(1920 to 1080, FrameFormats.exportSize(FrameFormat.HORIZONTAL, 1080))
        assertEquals(720 to 900, FrameFormats.exportSize(FrameFormat.PORTRAIT, 720))
    }

    @Test fun exportEvenAndLimit() {
        for ((_, f) in FrameFormats.PRESETS) for (s in listOf(480, 720, 1080, 1440, 2160)) {
            val (w, h) = FrameFormats.exportSize(f, s)
            assertTrue("$w×$h", w % 2 == 0 && h % 2 == 0)
            assertTrue(maxOf(w, h) <= 4096)
        }
        val (w, h) = FrameFormats.exportSize(FrameFormat.CINEMA, 2160)
        assertEquals(4096, w)
        assertTrue(h % 2 == 0 && h < 2160)
    }

    @Test fun sanitize() {
        assertEquals(FrameFormat(240, 4096), FrameFormats.sanitize(10, 9999))
        assertEquals(FrameFormat(1080, 1920), FrameFormats.sanitize(1081, 1921))
    }
}
