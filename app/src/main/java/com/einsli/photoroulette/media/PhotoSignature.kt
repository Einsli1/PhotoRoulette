package com.einsli.photoroulette.media

import android.content.ContentResolver
import android.graphics.Bitmap
import androidx.core.net.toUri
import android.util.Size
import java.io.IOException

/** Decode a small, orientation-correct thumbnail. Never hold a gallery of bitmaps. */
internal fun ContentResolver.signature(uri: String): Signature? = try {
    val thumbnail = loadThumbnail(uri.toUri(), Size(96, 96), null)
    try {
        val small = Bitmap.createScaledBitmap(thumbnail, 32, 32, true)
        val pixels = IntArray(32 * 32)
        try {
            small.getPixels(pixels, 0, 32, 0, 0, 32, 32)
        } finally {
            if (small !== thumbnail) small.recycle()
        }
        Signature(averageCells(pixels), thumbnail.width.toFloat() / thumbnail.height)
    } finally {
        thumbnail.recycle()
    }
} catch (_: IOException) {
    null
} catch (_: RuntimeException) {
    // One corrupt or inaccessible item must not terminate the rest of the scan.
    null
}
