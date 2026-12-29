package com.einsli.photoroulette.ui

import android.app.Activity
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import coil.compose.AsyncImage
import com.einsli.photoroulette.data.canTrash
import com.einsli.photoroulette.media.*
import com.einsli.photoroulette.model.PhotoItem
import kotlinx.coroutines.*

@Composable
internal fun AnalysisScreen(
    duplicates: Boolean, load: suspend () -> List<PhotoItem>,
    onRemoved: (List<PhotoItem>) -> Unit, onBack: () -> Unit
) {
    val context = LocalContext.current
    val dc = designColors()
    val scope = rememberCoroutineScope()
    val resolver = context.contentResolver
    var status by remember { mutableStateOf("正在检查相册…") }
    var groups by remember { mutableStateOf<List<Findings>?>(null) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var pending by rememberSaveable { mutableStateOf<List<PhotoItem>>(emptyList()) }
    var checking by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<PhotoItem?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val busy = checking || pending.isNotEmpty()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK && pending.isNotEmpty()) {
            onRemoved(pending)
            selected = emptySet()
            reload++
        }
        pending = emptyList()
    }
    LaunchedEffect(reload) {
        groups = null
        try {
            groups = resolver.analyze(load(), duplicates) { status = it }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "无法读取，请检查相册权限"; groups = emptyList() }
    }
    val results = groups.orEmpty()
    fun submit() {
        if (busy) return
        checking = true
        scope.launch {
            try {
                val batch = results.flatMap { it.photos }.filter { it.mediaId in selected }
                val request = withContext(Dispatchers.IO) {
                    check(batch.size in 1..200 && batch.all { context.canTrash(it) })
                    if (duplicates) for (group in results) {
                        val removing = group.photos.filter { it.mediaId in selected }
                        if (removing.isEmpty()) continue
                        val keeper = group.photos.first { it.mediaId !in selected }
                        fun hash(item: PhotoItem) = resolver.openInputStream(item.uri.toUri())?.use {
                            digest(it) { ensureActive() }
                        } ?: error("Missing file")
                        check(context.canTrash(keeper))
                        val reference = hash(keeper)
                        check(removing.all { hash(it) == reference })
                    }
                    MediaStore.createTrashRequest(resolver, batch.map { it.uri.toUri() }, true)
                }
                pending = batch
                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                pending = emptyList()
                status = "照片内容或保护状态已变化，请返回后重新扫描"
            } finally { checking = false }
        }
    }
    BackHandler { if (preview != null) preview = null else if (!busy) onBack() }
    Surface(Modifier.fillMaxSize(), color = dc.pageBg, contentColor = dc.ink) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, enabled = !busy) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                Text(if (duplicates) "重复照片" else "画质检查", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Text(if (duplicates) "比对完整文件，每组至少保留一张。点图查看，勾选要移除的副本。"
                else "缩略图估算可能误判。请点图放大检查，勾选要移除的照片。", color = dc.slate)
            Text(status, color = dc.accentText, modifier = Modifier.padding(vertical = 10.dp))
            if (groups == null || checking) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (groups?.isEmpty() == true) Text("没有符合条件的照片")
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(results) { group ->
                    Text("${group.title} · ${group.photos.size} 张", fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(group.photos, key = { it.mediaId }) { item ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                AsyncImage(item.uri, item.displayName, Modifier.size(128.dp)
                                    .clip(RoundedCornerShape(14.dp)).clickable { preview = item }, contentScale = ContentScale.Crop)
                                val checked = item.mediaId in selected
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked, {
                                        selected = if (checked) selected - item.mediaId else selected + item.mediaId
                                    }, enabled = !busy && (checked || (selected.size < 200 &&
                                        (!duplicates || group.photos.count { it.mediaId !in selected } > 1))))
                                    Text(formatCapacity(item.size), fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
            if (duplicates && results.isNotEmpty()) TextButton(enabled = !busy, onClick = {
                selected = results.asSequence().flatMap { it.photos.drop(1).asSequence() }
                    .take(200).map { it.mediaId }.toSet()
            }) { Text("每组留第一张，选中其余副本（最多 200 张）") }
            Button(enabled = selected.isNotEmpty() && !busy, onClick = { confirm = true },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) { Text("移入回收站 · ${selected.size} 张") }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("移入系统回收站？") },
        text = { Text("已选择 ${selected.size} 张照片，请确认已经检查过这些照片。") },
        confirmButton = { TextButton(onClick = { confirm = false; submit() }) { Text("继续") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
    preview?.let { photo -> FullPhoto(photo) { preview = null } }
}
