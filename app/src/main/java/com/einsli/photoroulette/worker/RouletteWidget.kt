package com.einsli.photoroulette.worker

import android.app.PendingIntent
import com.einsli.photoroulette.data.Journal
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.util.Log
import android.util.Size
import android.widget.RemoteViews
import com.einsli.photoroulette.MainActivity
import com.einsli.photoroulette.PhotoRouletteApp
import com.einsli.photoroulette.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class RouletteWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == SHUFFLE) updateAsync(context)
        else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAsync(context)
    }

    private fun updateAsync(context: Context) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                refresh(context.applicationContext)
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        private const val SHUFFLE = "com.einsli.photoroulette.action.SHUFFLE"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private val lock = Mutex()
        private var lastPhoto: Long? = null

        suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
            try {
                lock.withLock {
                    val manager = AppWidgetManager.getInstance(context)
                    val ids = manager.getAppWidgetIds(ComponentName(context, RouletteWidget::class.java))
                    if (ids.isEmpty()) return@withLock
                    val views = RemoteViews(context.packageName, R.layout.roulette_widget)
                    val start = Intent(context, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_OPEN_REVIEW, true)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    views.setOnClickPendingIntent(R.id.widget_start, PendingIntent.getActivity(context, 3101, start, FLAGS))
                    val shuffle = Intent(context, RouletteWidget::class.java).setAction(SHUFFLE)
                    views.setOnClickPendingIntent(R.id.widget_shuffle, PendingIntent.getBroadcast(context, 3102, shuffle, FLAGS))
                    val container = (context.applicationContext as PhotoRouletteApp).container
                    val dao = container.database.photoDao()
                    val settings = container.settings.settings.first()
                    val zone = ZoneId.systemDefault()
                    val today = LocalDate.now(zone)
                    val startMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
                    val endMs = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val count = dao.widgetProgress(startMs, endMs)
                    val goal = settings.dailyCount.coerceAtLeast(1)
                    views.setTextViewText(R.id.widget_title, context.getString(
                        if (count >= goal) R.string.widget_complete else R.string.widget_today))
                    views.setTextViewText(R.id.widget_count, context.getString(R.string.widget_count, count, goal))
                    views.setProgressBar(R.id.widget_progress, goal, count.coerceAtMost(goal), false)
                    views.setImageViewResource(R.id.widget_photo, R.drawable.icon)
                    views.setTextViewText(R.id.widget_caption, context.getString(R.string.widget_empty))
                    val albums = settings.includedAlbums
                    val journal = Journal(context)
                    val candidates = if (journal.locked || journal.privateMode) emptyList()
                        else dao.widgetMemories(startMs, albums.isEmpty(), albums, settings.includeScreenshots)
                            .filter { journal.due(it.mediaId) == null }
                    for (photo in candidates.sortedBy { it.mediaId == lastPhoto }) {
                        // Never send the original image or a gallery URI to the launcher.
                        val thumb = try {
                            context.contentResolver.loadThumbnail(photo.uri.toUri(), Size(320, 320), null)
                        } catch (_: Exception) {
                            continue
                        }
                        val date = Instant.ofEpochMilli(photo.dateTaken).atZone(zone)
                        views.setImageViewBitmap(R.id.widget_photo, thumb)
                        views.setTextViewText(R.id.widget_caption, date.format(DateTimeFormatter.ofPattern("yyyy.MM.dd")))
                        lastPhoto = photo.mediaId
                        break
                    }
                    manager.updateAppWidget(ids, views)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("RouletteWidget", "Widget refresh failed", e)
            }
        }
    }
}
