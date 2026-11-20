package com.vibecut.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vibecut.app.model.AdjustLayer
import com.vibecut.app.model.AdjustLayers
import com.vibecut.app.model.FrameFormat
import com.vibecut.app.model.LookParams
import com.vibecut.app.model.LookState
import com.vibecut.app.model.adjustLayersFromJson
import com.vibecut.app.model.frameFormatFromJson
import com.vibecut.app.model.lookParamsFromJson
import com.vibecut.app.model.toJson
import com.vibecut.app.model.toJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdjustLayersTest {
    private val warm = LookParams(exposure = 1f, saturation = 0.4f, shadowColor = 0xFF000000.toInt(), highlightColor = 0xFFFFFFFF.toInt())
    private fun layer(at: Long, end: Long, amount: Float = 1f, fade: Long = 0L, p: LookParams = warm) =
        AdjustLayer(atMs = at, endMs = end, look = LookState("x", p, amount), fadeMs = fade)

    @Test fun addClampsToProjectEnd() {
        val l = AdjustLayers.add(emptyList(), 9000, 10000).single()
        assertEquals(9000L, l.atMs); assertEquals(10000L, l.endMs)
    }

    @Test fun addShiftsBackWhenNoRoom() {
        val l = AdjustLayers.add(emptyList(), 9900, 10000).single()
        assertEquals(10000L, l.endMs)
        assertEquals(AdjustLayers.MIN_MS, l.lengthMs)
    }

    @Test fun setRangeEnforcesMinAndBounds() {
        val a = layer(1000, 4000)
        val r = AdjustLayers.setRange(listOf(a), a.id, -500, 1100, 10000).single()
        assertEquals(0L, r.atMs)
        assertEquals(1100L, r.endMs)
        // Слишком короткий отрезок растягивается до минимума.
        val short = AdjustLayers.setRange(listOf(a), a.id, 500, 600, 10000).single()
        assertEquals(500L + AdjustLayers.MIN_MS, short.endMs)
        val r2 = AdjustLayers.setRange(listOf(a), a.id, 9990, 20000, 10000).single()
        assertEquals(10000L, r2.endMs)
        assertTrue(r2.lengthMs >= AdjustLayers.MIN_MS)
    }

    @Test fun clampDropsAndTrims() {
        val a = layer(0, 5000); val b = layer(8000, 9000); val c = layer(2000, 3000)
        val out = AdjustLayers.clampTo(listOf(a, b, c), 4000)
        assertEquals(listOf(a.id, c.id), out.map { it.id })
        assertEquals(4000L, out[0].endMs)
    }

    @Test fun splitDuplicateDelete() {
        val a = layer(0, 4000)
        val s = AdjustLayers.split(listOf(a), a.id, 1500)
        assertEquals(2, s.size); assertEquals(1500L, s[0].endMs); assertEquals(1500L, s[1].atMs)
        assertEquals(1, AdjustLayers.split(listOf(a), a.id, 100).size)
        val d = AdjustLayers.duplicate(listOf(a), a.id, 10000)
        assertEquals(2, d.size); assertEquals(4000L, d[1].atMs)
        assertEquals(0, AdjustLayers.delete(listOf(a), a.id).size)
    }

    @Test fun amountHalfGivesMiddle() {
        val p = AdjustLayers.lookAt(listOf(layer(0, 1000, amount = 0.5f)), 500)
        assertNotNull(p)
        assertEquals(0.5f, p!!.exposure, 1e-4f)
        assertEquals(0.2f, p.saturation, 1e-4f)
        // Тени: между серым 0x80 и чёрным 0x00.
        assertEquals(0x40, p.shadowColor and 0xFF)
    }

    @Test fun inactiveOrNeutralIsNull() {
        assertNull(AdjustLayers.lookAt(listOf(layer(0, 1000)), 1000))
        assertNull(AdjustLayers.lookAt(listOf(layer(0, 1000, amount = 0f)), 500))
        assertNull(AdjustLayers.lookAt(listOf(layer(0, 1000, p = LookParams.NEUTRAL)), 500))
    }

    @Test fun fadeIsSmoothAtEdges() {
        val l = listOf(layer(0, 4000, fade = 1000))
        assertNull(AdjustLayers.lookAt(l, 0))
        assertEquals(0.5f, AdjustLayers.lookAt(l, 500)!!.exposure, 1e-4f)
        assertEquals(1f, AdjustLayers.lookAt(l, 2000)!!.exposure, 1e-4f)
        assertEquals(0.25f, AdjustLayers.lookAt(l, 3750)!!.exposure, 1e-4f)
    }

    @Test fun laterLayerWins() {
        val a = layer(0, 4000, p = LookParams(exposure = 1f))
        val b = layer(1000, 3000, p = LookParams(exposure = -1f))
        assertEquals(-1f, AdjustLayers.lookAt(listOf(a, b), 2000)!!.exposure, 1e-4f)
        assertEquals(1f, AdjustLayers.lookAt(listOf(a, b), 500)!!.exposure, 1e-4f)
    }

    @Test fun jsonRoundTrip() {
        val l = AdjustLayer(
            id = 77L, atMs = 120, endMs = 3400,
            look = LookState("teal", warm.copy(grain = 0.3f, chroma = 0.7f, vignette = 0.2f), 0.6f), fadeMs = 400,
        )
        val back = adjustLayersFromJson(listOf(l).toJsonArray()).single()
        assertEquals(l, back)
        assertEquals(warm, lookParamsFromJson(warm.toJson()))
        assertEquals(FrameFormat.CINEMA, frameFormatFromJson(FrameFormat.CINEMA.toJson()))
        // Старые проекты: пустота -> значения по умолчанию.
        assertEquals(LookParams(), lookParamsFromJson(null))
        assertEquals(FrameFormat(), frameFormatFromJson(null))
        assertTrue(adjustLayersFromJson(null).isEmpty())
    }
}
