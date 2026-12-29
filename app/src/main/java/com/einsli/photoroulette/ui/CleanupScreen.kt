package com.einsli.photoroulette.ui

import android.app.Activity
import com.einsli.photoroulette.data.canTrash
import androidx.core.net.toUri
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.einsli.photoroulette.PhotoViewModel
import com.einsli.photoroulette.model.CleanupCategory
import com.einsli.photoroulette.model.PhotoItem
import com.einsli.photoroulette.model.DailyTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CleanupScreen(vm: PhotoViewModel, topic: DailyTheme? = null, onBack: () -> Unit) {
    val dc = designColors()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var category by rememberSaveable { mutableStateOf<CleanupCategory?>(null) }
    var removedIds by rememberSaveable { mutableStateOf(longArrayOf()) }
    var groups by remember { mutableStateOf<Map<CleanupCategory, List<PhotoItem>>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var preparing by remember { mutableStateOf(false) }
    // Keep only the current batch across recreation, including metadata for out-of-scope files.
    var pending by rememberSaveable { mutableStateOf<List<PhotoItem>>(emptyList()) }
    var remaining by rememberSaveable { mutableStateOf(longArrayOf()) }

    var analysis by rememberSaveable { mutableStateOf<Boolean?>(null) }
    analysis?.let { duplicates ->
        AnalysisScreen(duplicates, vm::analysisCandidates, { vm.confirmCleanup(it) }) {
            analysis = null
            refresh++
        }
        return
    }
    LaunchedEffect(refresh) {
        if (topic != null) return@LaunchedEffect
        failed = false
        groups = null
        try {
            groups = vm.cleanupGroups()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK && pending.isNotEmpty()) {
            val removed = pending.mapTo(hashSetOf()) { photo -> photo.mediaId }
            vm.confirmCleanup(pending)
            // A large recording may also appear in the large-video category.
            groups = groups?.mapValues { entry -> entry.value.filterNot { photo -> photo.mediaId in removed } }
            if (topic != null) removedIds += removed.toLongArray() else if (groups == null) refresh++
        } else {
            remaining = longArrayOf()
        }
        pending = arrayListOf()
    }

    fun submit(ids: List<Long>, photos: List<PhotoItem>) {
        if (preparing || pending.isNotEmpty() || ids.isEmpty()) return
        preparing = true
        scope.launch {
            try {
                // Bound the saved state and stay below SQLite and system request limits.
                val selected = ids.take(200).toHashSet()
                val batch = photos.filterTo(arrayListOf()) { it.mediaId in selected }
                val request = withContext(Dispatchers.IO) {
                    check(batch.isNotEmpty() && batch.all { context.canTrash(it) })
                    MediaStore.createTrashRequest(context.contentResolver, batch.map { it.uri.toUri() }, true)
                }
                remaining = ids.drop(200).toLongArray()
                pending = batch
                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pending = arrayListOf()
                remaining = longArrayOf()
                Toast.makeText(context, "媒体已变化或权限不足，请刷新后再试", Toast.LENGTH_LONG).show()
            } finally {
                preparing = false
            }
        }
    }

    val current = category
    val data = groups
    val batch = if (topic != null) topic.photos.filterNot { it.mediaId in removedIds }
        else current?.let { data?.get(it) }
    if (batch != null) {
        val photos = batch
        val title = topic?.title ?: current?.title.orEmpty()
        val bytes = remember(photos) { photos.sumOf { it.size } }
        val close = { if (topic == null) category = null else onBack() }
        MediaGridScreen(
            photos = photos, onBack = close, pageBackground = dc.pageBg,
            emptyText = if (topic == null) "没有可清理的$title" else "本组已整理完", emptyTextColor = dc.slate,
            gridBottomPadding = 96.dp, headerBottomPadding = 48.dp, dummyKeyPrefix = "cleanup",
            scrollBar = true, showSizes = true,
            selection = MediaGridSelection(onDelete = { submit(it, photos) }),
            headerContent = { select ->
                Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回分类", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.Bold, fontSize = 21.sp, color = Color.White)
                        Text("${photos.size} 项 · ${formatCapacity(bytes)}", fontSize = 12.sp, color = Color.White)
                    }
                    IconButton(onClick = { select?.invoke() }) { Icon(Icons.Outlined.Delete, "选择清理", tint = Color.White) }
                }
            }
        )
        if (remaining.isNotEmpty() && pending.isEmpty() && !preparing) {
            AlertDialog(onDismissRequest = { remaining = longArrayOf() },
                title = { Text("继续移入回收站？") },
                text = { Text("还有 ${remaining.size} 项，下一批最多处理 200 项。") },
                confirmButton = { TextButton(onClick = { submit(remaining.toList(), photos) }) { Text("继续") } },
                dismissButton = { TextButton(onClick = { remaining = longArrayOf() }) { Text("停止") } })
        }
        BackHandler(enabled = preparing || pending.isNotEmpty()) { }
        return
    }

    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize(), color = dc.pageBg, contentColor = dc.ink) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回首页") }
                Text("专项清理", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = { refresh++ }, enabled = failed || data != null) {
                    Icon(Icons.Default.Refresh, "刷新")
                }
            }
            Text("查看所有已授权的照片和视频，不受每日任务范围限制。长按可多选，系统确认后移入回收站。",
                color = dc.slate, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { analysis = true }, modifier = Modifier.weight(1f)) { Text("重复照片") }
                FilledTonalButton(onClick = { analysis = false }, modifier = Modifier.weight(1f)) { Text("画质检查") }
            }
            if (failed) Text("无法扫描，请检查相册权限后刷新。", color = dc.danger)
            else if (data == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else for ((type, photos) in data) {
                val bytes = remember(photos) { photos.sumOf { it.size } }
                val icon = when (type) {
                    CleanupCategory.Screenshots -> Icons.Default.Screenshot
                    CleanupCategory.Recordings -> Icons.Default.Videocam
                    CleanupCategory.LargeVideos -> Icons.Default.Movie
                    CleanupCategory.Downloads -> Icons.Default.Download
                }
                Card(onClick = { category = type }, shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = dc.card)) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, Modifier.size(26.dp), tint = dc.accentText)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(type.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = dc.ink)
                            Text(type.hint, fontSize = 12.sp, color = dc.slate)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(formatCapacity(bytes), color = dc.accentText, fontWeight = FontWeight.Bold)
                            Text("${photos.size} 项", fontSize = 12.sp, color = dc.slate)
                        }
                    }
                }
            }
            if (data != null && data.values.all { it.isEmpty() }) {
                Text("未找到符合条件的媒体，请检查照片和视频访问权限。", color = dc.slate)
            }
        }
    }
}
