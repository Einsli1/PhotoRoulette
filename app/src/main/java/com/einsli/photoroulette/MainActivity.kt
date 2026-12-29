package com.einsli.photoroulette

import android.Manifest
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.Box
import com.einsli.photoroulette.ui.LockGate
import com.einsli.photoroulette.ui.authenticate
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.einsli.photoroulette.data.*
// Application 类与 ui 包的 Composable PhotoRouletteApp 同名,别名区分。
import com.einsli.photoroulette.PhotoRouletteApp as PhotoRouletteApplication
import com.einsli.photoroulette.ui.PhotoRouletteApp
import com.einsli.photoroulette.worker.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    companion object {
        /** 通知/系统闹钟点击携带该 extra 时,App 直达整理页(路由见 ui/App.kt 的 openReviewRequest)。 */
        const val EXTRA_OPEN_REVIEW = "com.einsli.photoroulette.open_review"
    }
    // 仓库/设置/扫描器/数据库统一从 Application 上的 AppContainer 取(进程唯一实例),
    // 不再在本 Activity 里各自 lazy 组装——worker 层的 ReminderScheduler 取的也是同一份。
    private val container by lazy { (application as PhotoRouletteApplication).container }
    private val viewModel by viewModels<PhotoViewModel> { PhotoViewModel.Factory(container.repository, container.settings) }
    private enum class PendingOp { TRASH, RESTORE, MEMORY_TRASH }
    private var pendingOp: PendingOp? = null
    private var pendingIds: List<Long> = emptyList()
    // 每次"/通知点开直达整理页"请求 +1,驱动 Compose 侧重新导航(冷启动时由初始值直接落到整理页)。
    private val openReviewRequest = mutableIntStateOf(0)
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.any { (key, allowed) -> allowed && key != Manifest.permission.POST_NOTIFICATIONS }) {
            viewModel.reload()
            Toast.makeText(this, "已授权相册访问，请点击“重新扫描相册”选择要包含的相册。", Toast.LENGTH_LONG).show()
        }
    }
    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == RESULT_OK && pendingIds.isNotEmpty()) {
            when (pendingOp) {
                PendingOp.TRASH -> viewModel.finishRound(pendingIds)
                PendingOp.RESTORE -> viewModel.restoreFromTrash(pendingIds)
                // 回忆时光机的删除:系统确认后才落库 + 计统计(见 moveMemoryToTrash)。
                PendingOp.MEMORY_TRASH -> viewModel.confirmDeletedFromMemory(pendingIds)
                null -> {}
            }
        }
        // Cancellation leaves the reviewed batch intact for edits or retry.
        pendingOp = null
        pendingIds = emptyList()
    }

    private val journal by lazy { Journal(this) }
    private val locked = mutableStateOf(false)
    private val openExplore = mutableIntStateOf(0)

    override fun onStop() {
        if (journal.locked) locked.value = true
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("op", pendingOp?.name)
        outState.putLongArray("ids", pendingIds.toLongArray())
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        locked.value = journal.locked
        setRecentsScreenshotEnabled(!journal.locked && !journal.privateMode)
        pendingOp = savedInstanceState?.getString("op")?.let(PendingOp::valueOf)
        pendingIds = savedInstanceState?.getLongArray("ids")?.toList().orEmpty()
        if (intent.getBooleanExtra("capsule", false)) openExplore.intValue = 1
        // 图片加载器的全局配置（视频帧解码器 + 40% 内存缓存）统一在 PhotoRouletteApp
        // 的 newImageLoader() 里，不要在这里再调 Coil.setImageLoader 覆盖单例——覆盖
        // 不合并配置，会把那里的 40% 内存缓存整体顶掉（历史坑，见该文件注释）。
        if (intent.getBooleanExtra(EXTRA_OPEN_REVIEW, false)) openReviewRequest.intValue = 1
        // 用设置的提醒时间重排每日闹钟(不依赖上一次打开时硬编码的 20:00)。DataStore 读取失败时
        // 退回默认时间,保证闹钟总能被注册。
        rescheduleFromSettings()
        if (!locked.value) requestPermissionsIfNeeded()
        setContent {
            // Preserve launcher registrations while removing all visible and accessible content.
            Box(if (locked.value) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier) {
                PhotoRouletteApp(
                    viewModel = viewModel,
                    onAction = { mediaId, state, dir, userTouchedAt -> viewModel.action(mediaId, state, dir, userTouchedAt) },
                    onCommitDeletes = ::movePendingToTrash,
                    onRestoreFromTrash = ::restoreFromSystemTrash,
                    onMemoryDelete = ::moveMemoryToTrash,
                    openReviewRequest = openReviewRequest.intValue,
                    openExploreRequest = openExplore.intValue
                )
            }
            if (locked.value) LockGate { authenticate {
                locked.value = false
                requestPermissionsIfNeeded()
            } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("capsule", false)) openExplore.intValue++
        if (intent.getBooleanExtra(EXTRA_OPEN_REVIEW, false)) openReviewRequest.intValue++
    }

    // 注意:刻意不在 onResume 里重排闹钟。onResume 重排会与 onCreate 的重排竞态——onCreate 刚
    // 补发(now+15s)后 onResume 读到新状态又按 SET 语义换回明天,把补发取消(真机已复现)。
    // 权限变化(精确闹钟授权)后的升级会在下一次触发的重排里自然生效。

    private fun rescheduleFromSettings() = lifecycleScope.launch {
        val cfg = try { container.settings.settings.first() } catch (_: Exception) { AppSettings() }
        ReminderScheduler.schedule(this@MainActivity, cfg.reminderHour, cfg.reminderMinute, replace = false)
    }

    private fun requestPermissionsIfNeeded() {
        val permissions = mutableListOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.POST_NOTIFICATIONS)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            val partial = Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            if (checkSelfPermission(partial) == PackageManager.PERMISSION_GRANTED) {
                permissions.remove(Manifest.permission.READ_MEDIA_IMAGES)
                permissions.remove(Manifest.permission.READ_MEDIA_VIDEO)
            } else if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED) {
                permissions.add(partial)
            }
        }
        if (permissions.any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }) permissionLauncher.launch(permissions.toTypedArray())
    }

    private var preparing = false

    private fun movePendingToTrash(ids: List<Long>) = requestChange(PendingOp.TRASH, ids)
    private fun moveMemoryToTrash(ids: List<Long>) = requestChange(PendingOp.MEMORY_TRASH, ids)
    private fun restoreFromSystemTrash(ids: List<Long>) = requestChange(PendingOp.RESTORE, ids)

    private fun requestChange(op: PendingOp, ids: List<Long>) {
        if (preparing || pendingOp != null) return
        preparing = true
        lifecycleScope.launch {
            try {
                val request = withContext(Dispatchers.IO) {
                    val items = when (op) {
                        PendingOp.TRASH -> viewModel.pendingDeletes()
                        PendingOp.RESTORE -> viewModel.trashList()
                        PendingOp.MEMORY_TRASH -> ids.chunked(800).flatMap { viewModel.photosForMemoryDelete(it) }
                    }
                    val wanted = ids.toHashSet()
                    val valid = items.filter { it.mediaId in wanted && (op == PendingOp.RESTORE || canTrash(it)) }
                    if (valid.size != wanted.size) error("Protected or unavailable media")
                    if (valid.isEmpty()) null else MediaStore.createTrashRequest(
                        contentResolver, valid.map { it.uri.toUri() }, op != PendingOp.RESTORE)
                }
                if (request == null) {
                    if (op == PendingOp.TRASH) viewModel.finishRound(emptyList())
                    return@launch
                }
                pendingOp = op
                pendingIds = ids
                deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                pendingOp = null
                pendingIds = emptyList()
                Toast.makeText(this@MainActivity, "请取消勾选已收藏、封存或不可访问的项目，再分批重试", Toast.LENGTH_LONG).show()
            } finally {
                preparing = false
            }
        }
    }
}
