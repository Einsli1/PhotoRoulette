package com.einsli.photoroulette.ui

import android.app.Activity
import com.einsli.photoroulette.data.canTrash
import androidx.core.net.toUri
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.einsli.photoroulette.PhotoViewModel
import com.einsli.photoroulette.model.PhotoComparison
import com.einsli.photoroulette.model.PhotoItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun SimilarPhotos(vm: PhotoViewModel, onBack: () -> Unit) {
    val dc = designColors()
    val scan by vm.similarScan.collectAsStateWithLifecycle()
    val groups = scan.groups
    var current by rememberSaveable { mutableIntStateOf(0) }
    var moved by rememberSaveable { mutableIntStateOf(0) }
    var pending by rememberSaveable { mutableStateOf(longArrayOf()) }
    var checking by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    var preview by remember { mutableStateOf<PhotoItem?>(null) }
    val busy = checking || pending.isNotEmpty()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resolver = context.contentResolver
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK && pending.isNotEmpty()) {
            vm.confirmDeletedFromMemory(pending.toList())
            moved += pending.size
            current++
            message = ""
        } else {
            message = "已取消，照片未移入回收站"
        }
        pending = longArrayOf()
    }

    fun submit(photos: List<PhotoItem>, comparison: PhotoComparison) {
        if (checking || pending.isNotEmpty() || comparison.trash.isEmpty()) return
        checking = true
        message = ""
        scope.launch {
            try {
                val request = withContext(Dispatchers.IO) {
                    // Recheck the keeper too. If it disappeared, don't trash the remaining copies.
                    val uris = photos.associate { it.mediaId to it.uri.toUri() }
                    for (uri in uris.values) {
                        val columns = arrayOf(MediaStore.MediaColumns.IS_TRASHED)
                        val live = resolver.query(uri, columns, null, null, null)?.use {
                            it.moveToFirst() && it.getInt(0) == 0
                        }
                        check(live == true)
                        resolver.openFileDescriptor(uri, "r")?.close() ?: error("Missing photo")
                    }
                    check(photos.filter { it.mediaId in comparison.trash }.all { context.canTrash(it) })
                    MediaStore.createTrashRequest(resolver, comparison.trash.map { uris.getValue(it) }, true)
                }
                pending = comparison.trash.toLongArray()
                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pending = longArrayOf()
                message = "无法访问这组照片，请检查权限或重新扫描"
            } finally {
                checking = false
            }
        }
    }

    BackHandler { if (preview != null) preview = null else if (!busy) onBack() }
    Surface(Modifier.fillMaxSize(), color = dc.pageBg, contentColor = dc.ink) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, enabled = !busy) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回首页")
                }
                Text("相似照片", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (groups != null && current < groups.size) {
                    Text("第 ${current + 1} / ${groups.size} 组", color = dc.accentText)
                }
            }
            if (groups == null || current >= groups.size) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
                ) {
                    when {
                        scan.failed -> Text("扫描失败，请检查相册访问权限")
                        groups == null -> {
                            if (scan.total == 0) CircularProgressIndicator()
                            else CircularProgressIndicator(
                                progress = { scan.checked.toFloat() / scan.total },
                                modifier = Modifier.size(64.dp),
                                trackColor = dc.track,
                            )
                            Text(if (scan.total == 0) "正在读取相册…" else "已检查 ${scan.checked} / ${scan.total} 张")
                            Text("本机分析 · 已找到 ${scan.found} 组", color = dc.slate)
                            if (scan.found > 0) {
                                Button(onClick = vm::finishSimilarScan) { Text("停止扫描并查看结果") }
                            }
                            TextButton(onClick = onBack) { Text("取消扫描") }
                        }
                        groups.isEmpty() -> {
                            Text("未找到相似照片", fontWeight = FontWeight.Bold, fontSize = 21.sp)
                            Text("可在设置中扩大相册或日期范围", color = dc.slate)
                        }
                        else -> {
                            Icon(Icons.Default.Check, null, Modifier.size(52.dp), tint = dc.success)
                            Text("本次整理完成", fontWeight = FontWeight.Bold, fontSize = 21.sp)
                            Text("已查看 ${groups.size} 组 · ${moved} 张移入回收站", color = dc.slate)
                            Button(onClick = onBack) { Text("返回首页") }
                        }
                    }
                    if (scan.skipped > 0) Text("${scan.skipped} 张无法读取，已跳过", color = dc.slate)
                    if (groups != null || scan.failed) {
                        TextButton(onClick = {
                            current = 0
                            moved = 0
                            vm.clearSimilarScan()
                            vm.startSimilarScan()
                        }) { Text("重新扫描") }
                    }
                }
            } else {
                val photos = groups[current]
                key(photos.first().mediaId) {
                    ComparisonRound(photos, busy, message, onPreview = { preview = it },
                        onSkip = { current++; message = "" },
                        onSubmit = { submit(photos, it) })
                }
            }
        }
    }
    preview?.let { photo ->
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            ZoomablePhoto(photo, doubleTapZoom = true, onTap = { preview = null })
            IconButton(onClick = { preview = null }, modifier = Modifier.safeDrawingPadding().align(Alignment.TopEnd)) {
                Icon(Icons.Default.Close, "关闭预览", tint = Color.White)
            }
        }
    }
}

@Composable
private fun ColumnScope.ComparisonRound(
    photos: List<PhotoItem>,
    busy: Boolean,
    message: String,
    onPreview: (PhotoItem) -> Unit,
    onSkip: () -> Unit,
    onSubmit: (PhotoComparison) -> Unit,
) {
    val dc = designColors()
    val ids = photos.map { it.mediaId }
    val saver = listSaver<PhotoComparison, LongArray>(
        save = { listOf(it.ids.toLongArray(), it.winners.toLongArray(), it.spared.toLongArray()) },
        restore = {
            if (it[0].toList() == ids) PhotoComparison(ids, it[1].toList(), it[2].toSet()) else null
        }
    )
    var comparison by rememberSaveable(ids, stateSaver = saver) { mutableStateOf(PhotoComparison(ids)) }
    val round = comparison
    val winner = photos.first { it.mediaId == round.leader }
    val date = remember { SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.getDefault()) }
    val trash = round.trash
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { comparison = round.undo() }, enabled = !busy && round.winners.size > 1) {
            Text("上一步")
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onSkip, enabled = !busy) { Text("跳过整组") }
    }
    if (!round.ready) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text("哪张更好？", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("第 ${round.winners.size} / ${photos.size - 1} 轮 · 点照片放大，选完再确认", color = dc.slate)
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(winner, photos[round.winners.size]).forEachIndexed { i, photo ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        AsyncImage(
                            model = photo.uri, contentDescription = photo.displayName, contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 390.dp).aspectRatio(0.65f)
                                .clip(RoundedCornerShape(18.dp)).background(dc.cardSoft)
                                .clickable { onPreview(photo) }
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(photo.displayName, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (photo.dateTaken > 0) date.format(Date(photo.dateTaken)) else "日期未知",
                            fontSize = 12.sp, color = dc.slate)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { comparison = round.choose(photo.mediaId) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (i == 0) "选左边" else "选右边")
                        }
                    }
                }
            }
        }
    } else {
        Text("确认保留与移除", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("取消勾选即可多保留几张", color = dc.slate)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf(winner) + photos.filterNot { it == winner }, key = { it.mediaId }) { photo ->
                val chosen = photo == winner
                val remove = photo.mediaId in trash
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if (chosen) dc.successContainer else dc.card)
                        .clickable(enabled = !busy) { onPreview(photo) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(photo.uri, photo.displayName, Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (chosen) "保留首选" else if (remove) "移入回收站" else "同时保留",
                            color = if (remove) dc.danger else dc.success, fontWeight = FontWeight.Bold)
                        Text(photo.displayName, fontSize = 12.sp, color = dc.slate, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (chosen) Icon(Icons.Default.Check, "已保留", tint = dc.success)
                    else Checkbox(checked = remove, enabled = !busy, onCheckedChange = {
                        comparison = round.toggle(photo.mediaId)
                    }, colors = CheckboxDefaults.colors(checkedColor = dc.danger))
                }
            }
        }
        if (message.isNotEmpty()) Text(message, color = dc.slate)
        Button(
            onClick = { if (trash.isEmpty()) onSkip() else onSubmit(round) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = if (trash.isEmpty()) dc.accent else dc.danger,
                contentColor = Color.White)
        ) { Text(if (trash.isEmpty()) "全部保留，下一组" else "将 ${trash.size} 张移入系统回收站") }
    }
}
