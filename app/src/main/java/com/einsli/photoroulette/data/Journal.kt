package com.einsli.photoroulette.data

import android.content.Context
import androidx.core.net.toUri
import android.provider.MediaStore
import androidx.core.content.edit
import com.einsli.photoroulette.model.PhotoItem
import java.time.LocalDate

/** Small, device-local annotations. A capsule is a reference, never a second image. */
class Journal(context: Context) {
    private val prefs = context.getSharedPreferences("journal", Context.MODE_PRIVATE)
    var weeklyGoal: Int
        get() = prefs.getInt("weekly", 70)
        set(value) = prefs.edit { putInt("weekly", value) }
    var locked: Boolean
        get() = prefs.getBoolean("lock", false)
        set(value) = prefs.edit { putBoolean("lock", value) }
    var privateMode: Boolean
        get() = prefs.getBoolean("private", false)
        set(value) = prefs.edit { putBoolean("private", value) }

    fun note(id: Long) = prefs.getString("note.$id", "").orEmpty()
    fun annotate(id: Long, value: String) = prefs.edit {
        if (value.isBlank()) remove("note.$id") else putString("note.$id", value.trim())
    }

    fun due(id: Long) = prefs.getString("due.$id", null)?.let(LocalDate::parse)
    fun seal(id: Long, date: LocalDate?) = prefs.edit {
        if (date == null) remove("due.$id") else putString("due.$id", date.toString())
        remove("sent.$id")
    }

    fun annotated() = prefs.all.keys.filter { it.startsWith("note.") }
        .mapNotNull { it.substringAfter('.').toLongOrNull() }.toSet()

    fun capsules() = prefs.all.keys.filter { it.startsWith("due.") }
        .mapNotNull { it.substringAfter('.').toLongOrNull() }.toSet()

    fun ready(today: LocalDate) = capsules().filter {
        due(it)?.let { day -> day <= today } == true && !prefs.getBoolean("sent.$it", false)
    }
    fun notified(ids: List<Long>) = prefs.edit { ids.forEach { putBoolean("sent.$it", true) } }
}

/** Recheck at submission because favorites can change after a scan. Fail closed. */
fun Context.canTrash(item: PhotoItem): Boolean = try {
    Journal(this).due(item.mediaId) == null && contentResolver.query(
        item.uri.toUri(), arrayOf(MediaStore.MediaColumns.IS_FAVORITE, MediaStore.MediaColumns.IS_TRASHED),
        null, null, null
    )?.use { it.moveToFirst() && !it.isNull(0) && it.getInt(0) == 0 && it.getInt(1) == 0 } == true
} catch (_: Exception) {
    false
}
