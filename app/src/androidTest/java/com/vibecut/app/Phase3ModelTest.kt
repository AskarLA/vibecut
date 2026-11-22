package com.vibecut.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.model.CubeLut
import com.vibecut.app.model.FxCategory
import com.vibecut.app.model.FxType
import com.vibecut.app.model.LookParams
import com.vibecut.app.model.Looks
import com.vibecut.app.model.lookParamsFromJson
import com.vibecut.app.model.toJson
import com.vibecut.app.ui.fxMatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Фаза 3 без видео: разбор .cube, применение таблицы, сохранение LUT в луке, группы и поиск эффектов. */
@RunWith(AndroidJUnit4::class)
class Phase3ModelTest {

    /** Текст .cube размера n: f — функция цвета. Порядок строк: красный быстрее всех. */
    private fun cube(n: Int, f: (Float, Float, Float) -> Triple<Float, Float, Float>): String = buildString {
        append("# тест\nTITLE \"Тест\"\nLUT_3D_SIZE $n\n")
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val (x, y, z) = f(r / (n - 1f), g / (n - 1f), b / (n - 1f))
            append("$x $y $z\n")
        }
    }

    @Test
    fun parseAndApply3d() {
        val id = CubeLut.parse(cube(5) { r, g, b -> Triple(r, g, b) })
        assertEquals("Тест", id.title)
        assertEquals(5, id.size)
        val inv = CubeLut.parse(cube(9) { r, g, b -> Triple(1 - r, 1 - g, 1 - b) })
        // Перекрёсток каналов: красный на выходе зависит только от красного на входе.
        val swap = CubeLut.parse(cube(17) { r, g, b -> Triple(b, r, g) })
        for (c in listOf(floatArrayOf(0.1f, 0.5f, 0.9f), floatArrayOf(0.33f, 0.77f, 0.02f), floatArrayOf(1f, 0f, 0.5f))) {
            val a = c.copyOf(); id.apply(a)
            for (k in 0..2) assertEquals(c[k], a[k], 1e-4f)
            val b = c.copyOf(); inv.apply(b)
            for (k in 0..2) assertEquals(1 - c[k], b[k], 1e-4f)
            val s = c.copyOf(); swap.apply(s)
            assertEquals(c[2], s[0], 1e-4f); assertEquals(c[0], s[1], 1e-4f); assertEquals(c[1], s[2], 1e-4f)
        }
    }

    @Test
    fun domainAnd1d() {
        // Таблица в диапазоне 0..255 (DOMAIN_MAX) приводится к 0..1.
        val t = "LUT_3D_SIZE 2\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 255 255 255\n" +
            (0 until 8).joinToString("\n") { i -> val r = i % 2; val g = (i / 2) % 2; val b = i / 4; "${r * 255} ${g * 255} ${b * 255}" }
        val c = floatArrayOf(.25f, .5f, .75f)
        CubeLut.parse(t).apply(c)
        assertEquals(.25f, c[0], 1e-4f); assertEquals(.75f, c[2], 1e-4f)
        // 1D: каждый канал своей кривой — квадрат.
        val n = 11
        val d1 = "LUT_1D_SIZE $n\n" + (0 until n).joinToString("\n") { i -> val x = i / (n - 1f); "${x * x} ${x * x} ${x * x}" }
        val q = floatArrayOf(.5f, .2f, 1f)
        CubeLut.parse(d1).apply(q)
        assertEquals(.25f, q[0], 0.01f); assertEquals(.04f, q[1], 0.01f); assertEquals(1f, q[2], 0.01f)
    }

    @Test
    fun badFiles() {
        for (bad in listOf("просто текст", "LUT_3D_SIZE 3\n0 0 0\n1 1 1", "LUT_3D_SIZE 100\n")) {
            try { CubeLut.parse(bad); fail("принят плохой файл: $bad") } catch (_: Exception) {}
        }
    }

    @Test
    fun rgbaLayoutMatchesApply() {
        // Текстура шейдера: пиксель (r + b·n, g) — проверяем раскладку на несимметричной таблице.
        val n = 4
        val lut = CubeLut.parse(cube(n) { r, g, b -> Triple(r * 0.5f, g, b * 0.25f + 0.5f) })
        val px = lut.toRgba()
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val i = (g * n * n + b * n + r) * 4
            assertEquals((r / (n - 1f) * 0.5f * 255f + 0.5f).toInt(), px[i].toInt() and 0xFF)
            assertEquals((g / (n - 1f) * 255f + 0.5f).toInt(), px[i + 1].toInt() and 0xFF)
            assertEquals(((b / (n - 1f) * 0.25f + 0.5f) * 255f + 0.5f).toInt(), px[i + 2].toInt() and 0xFF)
        }
    }

    @Test
    fun lookKeepsLut() {
        val p = LookParams(contrast = .2f, lut = "lut_123", lutAmount = .7f)
        assertEquals(p, lookParamsFromJson(p.toJson()))
        assertEquals(LookParams(), lookParamsFromJson(LookParams().toJson()))
        // Сила лука ослабляет и таблицу.
        val half = Looks.mix(p, .5f)
        assertEquals("lut_123", half.lut)
        assertEquals(.35f, half.lutAmount, 1e-5f)
        assertTrue(!LookParams(lut = "x").isNeutral)
    }

    @Test
    fun categoriesAndSearch() {
        assertEquals(FxCategory.COLOR, FxType.DUOTONE.category)
        assertEquals(FxCategory.STYLE, FxType.VHS.category)
        assertTrue(fxMatches(FxType.VHS, "кассета"))
        assertTrue(fxMatches(FxType.CRT, "телевизор"))
        assertTrue(fxMatches(FxType.BW, "ч/б"))
        assertTrue(fxMatches(FxType.HALFTONE, "комикс"))
        // «На бит» есть у всех новых, кроме сплит-скрина.
        for (t in FxType.entries.filter { it.ordinal >= FxType.TWIRL.ordinal && it.category != FxCategory.AI }) {
            if (t == FxType.SPLIT_SCREEN || t == FxType.SMOOTH_SLOWMO || t == FxType.POSTERIZE_TIME || t == FxType.MIRROR) continue
            assertTrue("$t без главного параметра", t.intensityId != null)
        }
    }
}
