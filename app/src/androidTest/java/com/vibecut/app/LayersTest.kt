package com.vibecut.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ColorGrade
import com.vibecut.app.model.Easing
import com.vibecut.app.model.Keyframe
import com.vibecut.app.model.Layers
import com.vibecut.app.model.OverlayClip
import com.vibecut.app.model.Project
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.Transform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Операции над видеослоями и их сохранение. */
@RunWith(AndroidJUnit4::class)
class LayersTest {

    private val total = 20_000L
    private val uri = Uri.parse("content://test/v")

    private fun ov(len: Long = 2000L, src: Long = 5000L, start: Long = 0L, keys: List<Keyframe> = emptyList()) =
        OverlayClip(uri = uri, sourceMs = src, startMs = start, endMs = start + len, atMs = 0L, keyframes = keys)

    @Test
    fun addPicksNextRowAndNullWhenFull() {
        var l = Layers.add(emptyList(), ov(), 1000, total)!!
        assertEquals(0, l[0].row)
        l = Layers.add(l, ov(), 1500, total)!!
        assertEquals(1, l[1].row)
        l = Layers.add(l, ov(), 2000, total)!!
        assertEquals(2, l[2].row)
        assertNull(Layers.add(l, ov(), 2000, total))
        // Вне занятого места — снова нижняя дорожка.
        assertEquals(0, Layers.add(l, ov(), 10_000, total)!!.last().row)
        assertEquals(3, Layers.rowCount(l))
    }

    @Test
    fun addClipsEndToTotal() {
        val l = Layers.add(emptyList(), ov(len = 4000), 19_000, total)!!
        assertEquals(total, l[0].endAtMs)
    }

    @Test
    fun moveResolvesOverlapAndClamps() {
        var l = Layers.add(emptyList(), ov(), 0, total)!!
        l = Layers.add(l, ov(), 5000, total)!!
        val id = l[1].id
        // Заезд на первый слой: ближайшее свободное место — сразу после него.
        assertEquals(2000L, Layers.move(l, id, 1000, 0, total).first { it.id == id }.atMs)
        // Не дальше totalMs - длина.
        assertEquals(total - 2000, Layers.move(l, id, 99_000, 0, total).first { it.id == id }.atMs)
        // Не раньше нуля, на другую дорожку.
        val r = Layers.move(l, id, -500, 2, total).first { it.id == id }
        assertEquals(0L, r.atMs)
        assertEquals(2, r.row)
    }

    @Test
    fun trimBothWaysKeepsRightEdgeAndShiftsKeys() {
        val keys = listOf(Keyframe(0, Transform(), Easing.LINEAR), Keyframe(2000, Transform(x = 1f)))
        var l = Layers.add(emptyList(), ov(len = 2000, start = 1000, keys = keys), 3000, total)!!
        val id = l[0].id
        val before = l[0].endAtMs
        // Внутрь: начало +500.
        l = Layers.trim(l, id, 1500, 3000)
        var c = l[0]
        assertEquals(3500L, c.atMs)
        assertEquals(before, c.endAtMs)
        assertEquals(1500L, c.keyframes.last().timeMs)
        // Наружу: начало обратно к 1000.
        l = Layers.trim(l, id, 1000, 3000)
        c = l[0]
        assertEquals(3000L, c.atMs)
        assertEquals(before, c.endAtMs)
        assertEquals(2000L, c.keyframes.first().timeMs)
        // Не короче MIN_MS и не за файл.
        assertEquals(Clip.MIN_MS, Layers.trim(l, id, 1000, 1001)[0].lengthMs)
        assertEquals(5000L, Layers.trim(l, id, 1000, 99_000)[0].endMs)
    }

    @Test
    fun trimDoesNotOverlapNeighbour() {
        var l = Layers.add(emptyList(), ov(len = 2000), 0, total)!!
        l = Layers.add(l, ov(len = 2000, start = 1000), 2000, total)!!
        // Второй слой: добавлен на дорожку 0 встык (0..2000 занято, 2000 свободно).
        val id = l[1].id
        val c = Layers.trim(l, id, 0, 3000).first { it.id == id }
        assertTrue(c.atMs >= 2000L)
    }

    @Test
    fun splitKeepsLengthAndKeyContinuity() {
        val keys = listOf(Keyframe(0, Transform(), Easing.LINEAR), Keyframe(2000, Transform(x = 1f)))
        val l = Layers.add(emptyList(), ov(keys = keys), 1000, total)!!
        val s = Layers.split(l, l[0].id, 2000)!!
        assertEquals(2, s.size)
        assertEquals(l[0].lengthMs, s[0].lengthMs + s[1].lengthMs)
        assertEquals(s[0].endAtMs, s[1].atMs)
        assertEquals(0.5f, s[0].keyframes.last().t.x, 0.01f)
        assertEquals(0.5f, s[1].keyframes.first().t.x, 0.01f)
        assertNull(Layers.split(l, l[0].id, 1100))
    }

    @Test
    fun clampToCutsAndDrops() {
        var l = Layers.add(emptyList(), ov(), 1000, total)!!
        l = Layers.add(l, ov(), 10_000, total)!!
        val c = Layers.clampTo(l, 11_000)
        assertEquals(2, c.size)
        assertEquals(11_000L, c[1].endAtMs)
        assertEquals(1, Layers.clampTo(l, 5000).size)
    }

    @Test
    fun duplicateGoesAfterOriginalOrUp() {
        var l = Layers.add(emptyList(), ov(), 1000, total)!!
        var d = Layers.duplicate(l, l[0].id, total)!!
        assertEquals(3000L, d[1].atMs)
        assertEquals(0, d[1].row)
        // Место справа занято на дорожке 0 — копия уходит выше.
        l = Layers.add(l, ov(), 3000, total)!!
        d = Layers.duplicate(l, l[0].id, total)!!
        assertEquals(1, d.last().row)
        assertNull(Layers.duplicate(l, l[0].id, 2500))
    }

    @Test
    fun activeAtAndRow() {
        var l = Layers.add(emptyList(), ov(), 1000, total)!!
        l = Layers.add(l, ov(), 1500, total)!!
        assertEquals(listOf(0, 1), Layers.activeAt(l, 1600).map { it.row })
        // Слои 1000–3000 и 1500–3500: в 3200 мс остаётся только второй.
        assertEquals(1, Layers.activeAt(l, 3200).size)
        assertEquals(1, Layers.row(l, 1).size)
    }

    @Test
    fun projectStoreRoundTrip() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ProjectStore(ctx)
        val keys = listOf(Keyframe(0, Transform(0.1f, 0.2f, 0.5f, 10f)), Keyframe(1500, Transform(x = -0.3f)))
        val a = OverlayClip(
            uri = uri, sourceMs = 5000, startMs = 500, endMs = 3500, atMs = 1000, row = 0,
            keyframes = keys, opacity = 0.6f, volume = 0.8f,
        )
        val b = OverlayClip(uri = uri, sourceMs = 4000, atMs = 2000, row = 2, transform = Transform(0.2f, 0f, 0.7f, 5f))
        val now = System.currentTimeMillis()
        val p = Project(
            "layers-test", "t", now, now, listOf(Clip(uri = uri, sourceMs = 8000)), null, 1f,
            emptyList(), ColorGrade.NEUTRAL, listOf(a, b),
        )
        try {
            store.save(p)
            val q = store.load("layers-test")
            assertNotNull(q)
            val o = q!!.overlays
            assertEquals(2, o.size)
            assertEquals(a.copy(id = o[0].id), o[0])
            assertEquals(b.copy(id = o[1].id), o[1])
        } finally {
            store.delete("layers-test")
        }
    }
}
