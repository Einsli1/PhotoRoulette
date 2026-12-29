package com.einsli.photoroulette

import com.einsli.photoroulette.media.*
import com.einsli.photoroulette.model.*
import com.einsli.photoroulette.ui.gestureDirection
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ExtrasTest {
    @Test fun fourDirectionsUseDominantAxis() {
        assertEquals(-2, gestureDirection(46f, -124f, 120f))
        assertEquals(2, gestureDirection(-121f, 130f, 120f))
        assertEquals(-1, gestureDirection(-135f, -90f, 120f))
        assertEquals(1, gestureDirection(125f, 15f, 120f))
        assertEquals(0, gestureDirection(-110f, 119f, 120f))
    }

    @Test fun qualitySeparatesFlatDarkAndDetailedScenes() {
        assertEquals(Problem.Dark, quality(IntArray(64) { 8 }, 8))
        assertEquals(Problem.Bright, quality(IntArray(64) { 248 }, 8))
        assertEquals(Problem.Soft, quality(IntArray(64) { 110 + it }, 8))
        assertNull(quality(IntArray(64) { if (it % 2 == 0) 50 else 180 }, 8))
    }

    @Test fun duplicateDetectionReadsPastFirstBuffer() {
        val bytes = ByteArray(150000) { it.toByte() }
        val same = bytes.clone()
        assertEquals(digest(bytes.inputStream()), digest(same.inputStream()))
        same[same.lastIndex]++
        assertNotEquals(digest(bytes.inputStream()), digest(same.inputStream()))
    }

    @Test fun wheelOnlyOffersPopulatedThemesAndStableDailyDraws() {
        val date = LocalDate.of(2026, 1, 1)
        assertTrue(themes(emptyList(), date).isEmpty())
        val images = List(16) { PhotoItem(it.toLong(), "content://image/$it", "Screenshot_$it.jpg", 0, "image/jpeg") }
        val choices = themes(images, date)
        assertEquals(choices, themes(images, date))
        assertEquals(listOf(10, 15), choices.map { it.photos.size })
    }
}
