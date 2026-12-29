package com.einsli.photoroulette

import com.einsli.photoroulette.model.CleanupCategory.*
import com.einsli.photoroulette.model.PhotoItem
import com.einsli.photoroulette.ui.swipeDirection
import org.junit.Assert.*
import org.junit.Test

class CleanupTest {
    private val image = PhotoItem(1, "content://photo/1", "IMG_123.jpg", 0, "image/jpeg")
    private val video = image.copy(mimeType = "video/mp4", displayName = "movie.mp4")

    @Test fun detectsScreenshotsInFoldersAndNames() {
        assertTrue(Screenshots.includes(image.copy(album = "DCIM/Screenshots/")))
        assertTrue(Screenshots.includes(image.copy(displayName = "屏幕截图_1.png")))
        assertTrue(Screenshots.includes(image.copy(displayName = "Screen Shot 2025-09-01.png")))
        assertFalse(Screenshots.includes(video.copy(album = "DCIM/Screenshots/")))
        assertFalse(Screenshots.includes(image))
    }

    @Test fun distinguishesRecordingsAndLargeVideos() {
        val large = video.copy(size = 100L * 1024 * 1024, album = "Movies/Screen recordings/")
        assertTrue(Recordings.includes(large))
        assertTrue(Recordings.includes(video.copy(displayName = "录屏_01.mp4")))
        assertFalse(Recordings.includes(image.copy(album = large.album)))
        assertTrue(LargeVideos.includes(large))
        assertFalse(LargeVideos.includes(large.copy(size = large.size - 1)))
        assertFalse(LargeVideos.includes(image.copy(size = large.size)))
    }

    @Test fun downloadPathUsesWholeDirectoryName() {
        assertTrue(Downloads.includes(image.copy(album = "Download/2026/")))
        assertTrue(Downloads.includes(image.copy(album = "Pictures/DOWNLOADS/")))
        assertFalse(Downloads.includes(video.copy(album = "Download/")))
        assertFalse(Downloads.includes(image.copy(album = "NotDownloads/")))
    }

    @Test fun thresholdAndReleaseUseTheSameBoundary() {
        assertEquals(-1, swipeDirection(-120f, 120f))
        assertEquals(1, swipeDirection(120f, 120f))
        assertEquals(0, swipeDirection(119.99f, 120f))
        assertEquals(0, swipeDirection(-119.99f, 120f))
    }
}
