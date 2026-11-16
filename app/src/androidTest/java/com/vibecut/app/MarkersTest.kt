package com.vibecut.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.model.Clip
import com.vibecut.app.model.Marker
import com.vibecut.app.model.Markers
import com.vibecut.app.model.ProjectStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Маркеры шкалы: операции и сохранение. */
@RunWith(AndroidJUnit4::class)
class MarkersTest {

    @Test
    fun addKeepsSortedAndRejectsNeighbours() {
        var l = Markers.add(emptyList(), 2000)
        l = Markers.add(l, 1000)
        assertEquals(listOf(1000L, 2000L), l.map { it.ms })
        assertEquals(2, Markers.add(l, 1030).size)
        assertEquals(3, Markers.add(l, 1040).size)
    }

    @Test
    fun removeAndMove() {
        var l = Markers.add(Markers.add(emptyList(), 1000), 3000)
        val id = l[0].id
        l = Markers.move(l, id, 5000, 4000)
        assertEquals(listOf(3000L, 4000L), l.map { it.ms })
        assertEquals(listOf(3000L, 4000L), Markers.move(l, id, 3010, 4000).map { it.ms })
        l = Markers.remove(l, id)
        assertEquals(listOf(3000L), l.map { it.ms })
    }

    @Test
    fun fromBeatsNoDuplicates() {
        val base = listOf(Marker(ms = 500, label = "моя"))
        val l = Markers.fromBeats(base, listOf(500L, 520L, 1000L, 1500L))
        assertEquals(listOf(500L, 1000L, 1500L), l.map { it.ms })
        assertEquals("моя", l[0].label)
        assertEquals(l, Markers.fromBeats(l, listOf(1000L, 1500L)))
    }

    @Test
    fun clampDropsOutside() {
        val l = listOf(Marker(ms = 100), Marker(ms = 5000))
        assertEquals(listOf(100L), Markers.clampTo(l, 3000).map { it.ms })
    }

    @Test
    fun snapPicksNearest() {
        val t = listOf(1000L, 1100L, 5000L)
        assertEquals(1100L, Markers.snap(1080, t, 50))
        assertEquals(1000L, Markers.snap(1040, t, 50))
        assertEquals(3000L, Markers.snap(3000, t, 50))
        assertEquals(5000L, Markers.snap(4950, t, 50))
    }

    @Test
    fun storeRoundTrip() {
        val store = ProjectStore(InstrumentationRegistry.getInstrumentation().targetContext)
        val clip = Clip(uri = Uri.parse("content://x/m"), sourceMs = 5000)
        val created = store.create("Тест маркеров", listOf(clip))
        try {
            val ms = listOf(Marker(ms = 700, color = 2, label = "дроп"), Marker(ms = 1900))
            store.save(created.copy(markers = ms))
            val loaded = store.load(created.id)
            assertNotNull(loaded)
            assertEquals(ms.map { Triple(it.ms, it.color, it.label) }, loaded!!.markers.map { Triple(it.ms, it.color, it.label) })
            store.save(created)
            assertTrue(store.load(created.id)!!.markers.isEmpty())
        } finally {
            store.delete(created.id)
        }
    }
}
