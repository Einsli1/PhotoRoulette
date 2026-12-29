package com.einsli.photoroulette.model

import java.time.Instant
import java.time.LocalDate
import kotlin.random.Random

data class DailyTheme(val title: String, val photos: List<PhotoItem>) : java.io.Serializable

internal fun themes(pool: List<PhotoItem>, today: LocalDate): List<DailyTheme> {
    val random = Random(today.toEpochDay())
    val shuffled = pool.shuffled(random)
    val images = shuffled.filter { it.mimeType.startsWith("image/") }
    val dated = images.filter { it.dateTaken > 0 }
    val videos = shuffled.filter { it.mimeType.startsWith("video/") }
    return buildList {
        fun addSet(title: String, items: List<PhotoItem>) {
            if (items.isNotEmpty()) add(DailyTheme(title, items))
        }
        addSet("随机十张", images.take(10))
        addSet("截图大扫除", images.filter(CleanupCategory.Screenshots::includes).take(15))
        addSet("最大的五段视频", videos.sortedByDescending { it.size }.take(5))
        val month = dated.firstOrNull()?.dateTaken?.let {
            java.time.YearMonth.from(Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()))
        }
        if (month != null) addSet("回到 ${month.year} 年 ${month.monthValue} 月", dated.filter {
            java.time.YearMonth.from(Instant.ofEpochMilli(it.dateTaken).atZone(java.time.ZoneId.systemDefault())) == month
        }.take(15))
        val year = today.minusYears(3).year
        addSet("${year} 年的我", dated.filter {
            Instant.ofEpochMilli(it.dateTaken).atZone(java.time.ZoneId.systemDefault()).year == year
        }.take(12))
        val large = shuffled.sortedByDescending { it.size }.take(30)
        if (large.sumOf { it.size } >= 100L * 1024 * 1024) addSet("挑战清理 100 MB", large)
    }
}
