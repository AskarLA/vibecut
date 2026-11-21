package com.vibecut.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.TrackPoint
import com.vibecut.app.ai.Tracking
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Transform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class TrackingTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val aspect = 16f / 9f

    private fun staticTrack(cx: Float, cy: Float, len: Long) =
        (0..len step 100).map { TrackPoint(it, cx, cy, 0.2f, 1f) }

    @Test
    fun reframeCentersFaceWithoutBlackEdges() {
        val clip = Clip(uri = Uri.EMPTY, sourceMs = 4000)
        val keys = Tracking.autoReframe(clip, staticTrack(0.8f, 0.5f, 4000), aspect)
        assertTrue(keys.size >= 2)
        assertEquals(clip.lengthMs, keys.last().timeMs)
        val wF = 1f // 16:9 вписано по ширине кадра 9:16
        for (k in keys) {
            assertEquals(3.16f, k.t.scale, 0.01f)
            // Края видео не заходят внутрь кадра: |x| ≤ (scale·wF − 1)/2.
            assertTrue("x=${k.t.x}", abs(k.t.x) <= (k.t.scale * wF - 1f) / 2f + 1e-4f)
            assertTrue(abs(k.t.y) < 1e-3f)
            // Лицо (u = 0.8) оказывается около центра кадра.
            val faceX = k.t.x + k.t.scale * (0.8f - 0.5f) * wF
            assertTrue("faceX=$faceX", abs(faceX) < 0.05f)
            assertTrue("сдвиг влево", k.t.x < 0f)
        }
    }

    @Test
    fun reframeClampsAtSourceEdge() {
        val clip = Clip(uri = Uri.EMPTY, sourceMs = 2000)
        val keys = Tracking.autoReframe(clip, staticTrack(0.98f, 0.5f, 2000), aspect)
        for (k in keys) assertTrue(abs(k.t.x) <= (k.t.scale - 1f) / 2f + 1e-4f)
        // Человек у края: x упирается в границу.
        assertEquals(-(3.16f - 1f) / 2f, keys.first().t.x, 0.01f)
    }

    @Test
    fun reframeSnapsOnSourceCut() {
        val clip = Clip(uri = Uri.EMPTY, sourceMs = 2000)
        // До 1000 мс человек слева, после склейки — справа.
        val track = (0L..2000L step 100).map { TrackPoint(it, if (it < 1000) 0.3f else 0.7f, 0.5f, 0.2f, 1f, cut = it == 1000L) }
        val keys = Tracking.autoReframe(clip, track, aspect)
        val before = keys.last { it.timeMs < 1000 }
        val after = keys.first { it.timeMs >= 1000 }
        // Ступенька: между ключами 1 мс, кадр сразу на новом человеке, без проплыва через середину.
        assertTrue("шаг ${after.timeMs - before.timeMs}", after.timeMs - before.timeMs <= 1)
        assertTrue(before.t.x > 0f && after.t.x < 0f)
    }

    @Test
    fun reframeIgnoresSmallJitter() {
        val clip = Clip(uri = Uri.EMPTY, sourceMs = 3000)
        // Лицо дрожит на ±2% — камера стоит (мёртвая зона), ключей только начало и конец.
        val track = (0L..3000L step 100).map { TrackPoint(it, 0.5f + if ((it / 100) % 2 == 0L) 0.02f else -0.02f, 0.5f, 0.2f, 1f) }
        val keys = Tracking.autoReframe(clip, track, aspect)
        val xs = keys.map { it.t.x }
        assertTrue("камера дёргается: $xs", xs.max() - xs.min() < 1e-4f)
    }

    @Test
    fun followPutsTextAboveHead() {
        val clip = Clip(uri = Uri.EMPTY, sourceMs = 2000)
        val track = staticTrack(0.5f, 0.5f, 2000)
        val keys = Tracking.followKeyframes(clip, 0L, track, 500L, 1500L, -0.05f, aspect) { Transform.IDENTITY }
        assertEquals(0L, keys.first().timeMs)
        assertEquals(1000L, keys.last().timeMs)
        // Лицо по центру, макушка выше центра на size/2·hF (hF = 0.316), плюс offsetY.
        assertEquals(0f, keys[0].t.x, 1e-3f)
        assertEquals(-0.1f * 0.316f - 0.05f, keys[0].t.y, 0.01f)
    }

    @Test
    fun analyzeCountMatchesLength() {
        val f = File("/sdcard/Android/data/com.vibecut.app/files/vibecut_test.mp4")
        assumeTrue("нет тестового видео", f.isFile)
        val clip = Clip.load(ctx, Uri.fromFile(f))!!
        val pts = runBlocking { Tracking.analyze(ctx, clip) { } }
        val expected = (clip.sourceLengthMs + 99) / 100
        assertEquals(expected.toDouble(), pts.size.toDouble(), 2.0)
        assertTrue(pts.all { it.cx in 0f..1f && it.cy in 0f..1f })
        assertTrue(Tracking.isReady(ctx, clip))
        assertEquals(pts.size, Tracking.cached(ctx, clip)?.size)
    }
}
