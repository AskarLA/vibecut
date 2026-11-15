package com.vibecut.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.model.Clip
import com.vibecut.app.model.ProjectStore
import com.vibecut.app.model.TrFrame
import com.vibecut.app.model.Transition
import com.vibecut.app.model.TransitionType
import com.vibecut.app.model.Transitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Математика переходов: концы половин, выбор половины по времени, лимит длины, сохранение. */
@RunWith(AndroidJUnit4::class)
class TransitionsTest {

    private val uri = Uri.parse("content://media/external/video/media/1")
    private fun clip(len: Long = 2000, tr: Transition? = null) =
        Clip(uri = uri, sourceMs = len, transitionOut = tr)

    private fun strong(f: TrFrame) = !f.move.isIdentity || !f.shaderIdle
    private fun idle(f: TrFrame) = f.move.isIdentity && f.shaderIdle

    @Test
    fun noTransitionIsNone() {
        val clips = listOf(clip(), clip(), clip())
        assertFalse(Transitions.any(clips))
        for (i in clips.indices) for (t in 0L..2000L step 100L)
            assertEquals(TrFrame.NONE, Transitions.frame(clips, i, t))
    }

    @Test
    fun halfEnds() {
        // Растворение — наложение, а не шейдер на половинах; его проверяет dissolveMath.
        for (type in TransitionType.entries.filterNot { it.isDissolve }) {
            assertTrue("$type OUT p=1", strong(Transitions.half(type, true, 1f, 0)))
            assertTrue("$type IN p=0", strong(Transitions.half(type, false, 0f, 0)))
            assertTrue("$type OUT p=0", idle(Transitions.half(type, true, 0f, 0)))
            assertTrue("$type IN p=1", idle(Transitions.half(type, false, 1f, 0)))
        }
    }

    @Test
    fun frameBoundaries() {
        val t = Transition(TransitionType.PUNCH_IN, 400)
        val clips = listOf(clip(tr = t), clip())
        assertTrue(Transitions.any(clips))
        assertEquals(TrFrame.NONE, Transitions.frame(clips, 0, 0))
        assertEquals(TrFrame.NONE, Transitions.frame(clips, 0, 1000))
        assertEquals(TrFrame.NONE, Transitions.frame(clips, 1, 1000))
        assertEquals(TrFrame.NONE, Transitions.frame(clips, 1, 2000)) // у последнего клипа OUT нет
        assertEquals(Transitions.half(t.type, true, 1f, 2000), Transitions.frame(clips, 0, 2000))
        assertEquals(Transitions.half(t.type, false, 0f, 0), Transitions.frame(clips, 1, 0))
        assertTrue(strong(Transitions.frame(clips, 0, 1900)))
        assertTrue(strong(Transitions.frame(clips, 1, 100)))
        assertTrue(idle(Transitions.frame(clips, 1, 200)))
    }

    @Test
    fun shortClipBothHalves() {
        val t = Transition(TransitionType.PUNCH_IN, 1200)
        val clips = listOf(clip(tr = t), clip(300, t), clip())
        // Половины урезаны до 150 мс: у обоих краёв клипа эффект есть, посередине — нет.
        assertTrue(Transitions.frame(clips, 1, 0).move.scale > 1f)
        assertTrue(Transitions.frame(clips, 1, 300).move.scale > 1f)
        assertTrue(idle(Transitions.frame(clips, 1, 150)))
    }

    @Test
    fun halfMsLimited() {
        for (len in listOf(1L, 99L, 400L, 1000L, 5000L)) for (d in listOf(150L, 400L, 1200L))
            assertTrue(Transitions.halfMs(Transition(TransitionType.BLUR, d), len) <= len / 2)
        assertEquals(200L, Transitions.halfMs(Transition(TransitionType.BLUR, 400), 5000))
    }

    @Test
    fun storeRoundTrip() {
        val store = ProjectStore(InstrumentationRegistry.getInstrumentation().targetContext)
        val t = Transition(TransitionType.WHIP_LEFT, 600)
        val created = store.create("Тест переходов", listOf(clip(tr = t), clip()))
        try {
            val loaded = store.load(created.id)!!
            assertEquals(t, loaded.clips[0].transitionOut)
            assertNull(loaded.clips[1].transitionOut)
        } finally {
            store.delete(created.id)
        }
    }

    @Test
    fun dissolveMath() {
        val u = android.net.Uri.parse("content://media/external/video/media/9")
        // У A после точки склейки 2 с исходника; переход 600 мс, B длиной 3 с.
        val a = Clip(uri = u, sourceMs = 5000, startMs = 0, endMs = 3000, transitionOut = Transition(TransitionType.DISSOLVE, 600))
        val b = Clip(uri = u, sourceMs = 5000, startMs = 1000, endMs = 4000)
        val clips = listOf(a, b)
        assertEquals(600L, Transitions.dissolveMs(clips, 0))
        // Хвоста исходника мало — растворение короче.
        assertEquals(200L, Transitions.dissolveMs(listOf(a.copy(endMs = 4800), b), 0))
        assertEquals(1f, Transitions.dissolveAlpha(0, 600), 0.001f)
        assertEquals(0f, Transitions.dissolveAlpha(600, 600), 0.001f)
        val w = Transitions.dissolveWindows(clips, listOf(0L, 3000L, 6000L), emptyList()).single()
        assertEquals(3000L, w.startMs)
        assertEquals(3000L, w.srcStartMs)
        // Конец A не трогается шейдером, растворение — только наложение.
        assertEquals(TrFrame.NONE, Transitions.frame(clips, 0, 2900))
    }
}
