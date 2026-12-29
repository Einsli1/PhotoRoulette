package com.einsli.photoroulette.media

import android.content.ContentResolver
import android.graphics.Bitmap
import android.util.Size
import androidx.core.net.toUri
import com.einsli.photoroulette.model.PhotoItem
import kotlinx.coroutines.*
import java.io.InputStream
import java.security.MessageDigest

internal enum class Problem(val title: String) { Dark("过暗"), Bright("过曝"), Soft("疑似模糊") }

internal fun quality(grid: IntArray, width: Int): Problem? {
    if (grid.count { it <= 30 } > grid.size * 0.80) return Problem.Dark
    if (grid.count { it >= 235 } > grid.size * 0.80) return Problem.Bright
    var energy = 0L
    for (y in 1 until grid.size / width - 1) for (x in 1 until width - 1) {
        val i = y * width + x
        val lap = 4 * grid[i] - grid[i - 1] - grid[i + 1] - grid[i - width] - grid[i + width]
        energy += lap * lap
    }
    return if (energy < 65L * grid.size) Problem.Soft else null
}

internal fun digest(stream: InputStream, check: () -> Unit = {}): List<Byte> {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        check()
        val count = stream.read(buffer)
        if (count < 0) break
        hash.update(buffer, 0, count)
    }
    return hash.digest().toList()
}

private fun ContentResolver.inspect(photo: PhotoItem): Problem? {
    val source = loadThumbnail(photo.uri.toUri(), Size(256, 256), null)
    try {
        val bitmap = Bitmap.createScaledBitmap(source, 192, 192, true)
        val grid = IntArray(192 * 192)
        try {
            bitmap.getPixels(grid, 0, 192, 0, 0, 192, 192)
        } finally {
            if (source !== bitmap) bitmap.recycle()
        }
        for (i in grid.indices) {
            val rgb = grid[i]
            grid[i] = ((rgb shr 16 and 255) * 77 + (rgb shr 8 and 255) * 150 + (rgb and 255) * 29) shr 8
        }
        return quality(grid, 192)
    } finally {
        source.recycle()
    }
}

internal data class Findings(val title: String, val photos: List<PhotoItem>)

internal suspend fun ContentResolver.analyze(
    items: List<PhotoItem>, duplicates: Boolean, progress: (String) -> Unit
): List<Findings> = withContext(Dispatchers.IO) {
    val photos = items.filter { it.mimeType.startsWith("image/") }
    val pool = if (duplicates) photos.groupBy { it.size }.values.filter { it.size > 1 }.flatten() else photos
    val equal = mutableMapOf<List<Byte>, MutableList<PhotoItem>>()
    val issues = mutableMapOf<Problem, MutableList<PhotoItem>>()
    var skipped = 0
    pool.forEachIndexed { index, photo ->
        ensureActive()
        try {
            if (duplicates) {
                val key = openInputStream(photo.uri.toUri())?.use { digest(it) { ensureActive() } } ?: error("Unavailable")
                equal.getOrPut(key) { mutableListOf() }.add(photo)
            } else inspect(photo)?.let { issues.getOrPut(it) { mutableListOf() }.add(photo) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            skipped++
        }
        if (index % 8 == 0) progress("已检查 $index / ${pool.size}")
    }
    progress("已检查 ${pool.size} 张 · 无法读取 $skipped 张")
    if (duplicates) equal.values.filter { it.size > 1 }.mapIndexed { i, group -> Findings("重复组 ${i + 1}", group) }
    else issues.map { Findings(it.key.title, it.value) }
}
