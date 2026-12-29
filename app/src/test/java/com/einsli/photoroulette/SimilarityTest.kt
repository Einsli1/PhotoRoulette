package com.einsli.photoroulette

import com.einsli.photoroulette.media.Signature
import com.einsli.photoroulette.media.averageCells
import com.einsli.photoroulette.media.SimilarityIndex
import com.einsli.photoroulette.model.PhotoComparison
import org.junit.Assert.*
import org.junit.Test

class SimilarityTest {
    private fun sample(exposure: Int = 0, aspect: Float = 1f, invert: Boolean = false): Signature {
        val grid = IntArray(64) { i ->
            val grey = if ((i % 8 < 4) xor invert) 40 else 180
            (grey + exposure) * 0x010101
        }
        return Signature(grid, aspect)
    }

    @Test fun gridAveragesColourAndPreservesCellPositions() {
        val pixels = IntArray(1024) { if (it % 2 == 0) 0xff0000 else 0x0000fe }
        pixels[1023] = 0x00ff00
        val grid = averageCells(pixels)
        assertEquals(0x7f007f, grid.first())
        assertEquals(0x7f0f6f, grid.last())
    }

    @Test fun similarExposureButNotReversedLayoutOrDifferentAspect() {
        val photo = sample()
        assertTrue(photo.matches(sample(15)))
        assertFalse(photo.matches(sample(invert = true)))
        assertFalse(photo.matches(sample(aspect = 1.5f)))
        assertFalse(photo.matches(sample(40)))
    }

    @Test fun flatImagesRequireNearlyIdenticalColour() {
        val red = Signature(IntArray(64) { 0xff0000 }, 1f)
        assertTrue(red.matches(Signature(IntArray(64) { 0xfe0000 }, 1f)))
        assertFalse(red.matches(Signature(IntArray(64) { 0x008200 }, 1f)))
    }

    @Test fun lookupFindsDistantDuplicatesAndAvoidsTransitiveDrift() {
        val index = SimilarityIndex<Int>()
        index.add(1, sample())
        repeat(30) { n -> index.add(n + 10, Signature(IntArray(64) { n * 7 * 0x010101 }, 1f)) }
        index.add(2, sample(20))
        index.add(3, sample(40))
        assertEquals(listOf(listOf(1, 2)), index.results())
    }

    @Test fun boundedGroupsNeverRepeatPhotos() {
        val index = SimilarityIndex<Int>()
        repeat(102) { index.add(it, sample()) }
        assertEquals(listOf(100, 2), index.results().map { it.size })
        assertEquals((0..101).toList(), index.results().flatten())
    }

    @Test fun winnerAndSparedPhotosNeverEnterTrash() {
        val first = PhotoComparison(listOf(1L, 2L, 3L)).choose(2)
        assertTrue(first.trash.isEmpty())
        val last = first.choose(3)
        assertEquals(listOf(1L, 2L), last.trash)
        assertEquals(listOf(2L), last.toggle(1).trash)
        assertTrue(last.toggle(1).toggle(2).trash.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { last.toggle(3) }
        assertEquals(first, last.toggle(1).undo())
        assertEquals(listOf(1L, 3L), last.undo().choose(2).trash)
    }
}
