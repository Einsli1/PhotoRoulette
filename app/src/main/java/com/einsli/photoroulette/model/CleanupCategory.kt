package com.einsli.photoroulette.model

private const val LARGE_VIDEO_BYTES = 100L * 1024 * 1024
private val separators = Regex("[ _.-]+")
private val screenshot = Regex("screenshots?|screencaptures?|截[图屏]|屏幕快照|屏幕截图|螢幕截圖")
private val recording = Regex("screenrecord|screencast|screenvideo|录屏|屏幕录[像制]|螢幕錄[影製]|屏幕錄[影製]")

internal enum class CleanupCategory(val title: String, val hint: String) {
    Screenshots("截图", "截屏相册或文件名"),
    Recordings("录屏", "屏幕录制视频"),
    LargeVideos("大视频", "至少 100 MB · 从大到小"),
    Downloads("下载图片", "Download 和 Downloads 目录");

    fun includes(photo: PhotoItem): Boolean {
        val video = photo.mimeType.startsWith("video/")
        val image = photo.mimeType.startsWith("image/")
        return when (this) {
            LargeVideos -> video && photo.size >= LARGE_VIDEO_BYTES
            Downloads -> image && photo.album.split('/').any {
                it.equals("Download", true) || it.equals("Downloads", true) || it == "下载"
            }
            Screenshots -> image && screenshot.containsMatchIn(normalized(photo))
            Recordings -> video && recording.containsMatchIn(normalized(photo))
        }
    }

    private fun normalized(photo: PhotoItem) =
        (photo.album + "/" + photo.displayName).lowercase().replace(separators, "")
}
