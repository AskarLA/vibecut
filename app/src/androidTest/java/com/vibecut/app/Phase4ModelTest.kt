package com.vibecut.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ai.TrackPoint
import com.vibecut.app.ai.Tracking
import com.vibecut.app.export.faceZoom
import com.vibecut.app.model.Clip
import com.vibecut.app.model.FxCategory
import com.vibecut.app.model.FxKind
import com.vibecut.app.model.FxType
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.TextLayer
import com.vibecut.app.ui.fxMatches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Фаза 4 без видео: зум за лицом не открывает края, трек лица из кэша, текст «за человеком» сохраняется. */
@RunWith(AndroidJUnit4::class)
class Phase4ModelTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val uri = Uri.parse("content://media/external/video/media/424242")

    @Test
    fun faceZoomKeepsEdges() {
        for (cx in listOf(0f, 0.1f, 0.5f, 0.9f, 1f)) for (cy in listOf(0f, 0.5f, 1f)) for (a in listOf(0f, 0.5f, 1f)) {
            val (s, x, y) = faceZoom(TrackPoint(0, cx, cy, 0.2f, 1f), a, 0.1f)
            val half = 0.5f / s
            assertTrue("край по x: s=$s x=$x", x - half >= -1e-5f && x + half <= 1f + 1e-5f)
            assertTrue("край по y: s=$s y=$y", y - half >= -1e-5f && y + half <= 1f + 1e-5f)
        }
        // Лицо в середине — центр зума на лице (с поправкой headroom вниз).
        val (s, x, y) = faceZoom(TrackPoint(0, 0.5f, 0.5f, 0.2f, 1f), 1f, 0f)
        assertEquals(2.5f, s, 1e-5f); assertEquals(0.5f, x, 1e-5f); assertEquals(0.5f, y, 1e-5f)
    }

    @Test
    fun faceTrackFromCache() {
        val clip = Clip(uri = uri, sourceMs = 3000, startMs = 1000, endMs = 2000)
        Tracking.writeTrack(ctx, clip, listOf(TrackPoint(1000, 0.2f, 0.4f, 0.1f, 1f), TrackPoint(2000, 0.6f, 0.4f, 0.1f, 1f)))
        val p = Tracking.faceAt(ctx, clip, 1500)!!
        assertEquals(0.4f, p.cx, 1e-4f)
        assertTrue(Tracking.isReady(ctx, clip))
    }

    @Test
    fun kindsAndSearch() {
        assertEquals(FxKind.PERSON, FxType.BG_BW.kind)
        assertEquals(FxKind.PERSON, FxType.PERSON_TRAIL.kind)
        assertEquals(FxKind.FACE, FxType.FACE_ZOOM.kind)
        assertEquals(FxCategory.AI, FxType.BG_REPLACE.category)
        assertTrue(fxMatches(FxType.PERSON_TRAIL, "клоны"))
        assertTrue(fxMatches(FxType.BG_REPLACE, "фон"))
    }

    @Test
    fun behindPersonSaved() {
        val store = ProjectStore(ctx)
        val created = store.create("Тест текста за человеком", listOf(Clip(uri = uri, sourceMs = 2000)))
        try {
            val p = store.load(created.id)!!
            val t = TextLayer(id = 3, text = "за", startMs = 0, endMs = 1000, behindPerson = true)
            store.save(p.copy(texts = listOf(t)), android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888))
            assertTrue(store.load(created.id)!!.texts.single().behindPerson)
        } finally {
            store.delete(created.id)
        }
    }
}
