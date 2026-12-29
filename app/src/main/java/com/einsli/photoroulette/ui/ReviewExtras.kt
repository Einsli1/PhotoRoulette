package com.einsli.photoroulette.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.exifinterface.media.ExifInterface
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import coil.compose.AsyncImage
import com.einsli.photoroulette.ReviewSession
import com.einsli.photoroulette.data.Journal
import com.einsli.photoroulette.data.canTrash
import com.einsli.photoroulette.model.PhotoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.*
import java.time.format.DateTimeFormatter

@Composable
internal fun FullPhoto(photo: PhotoItem, close: () -> Unit) {
    BackHandler(onBack = close)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (photo.mimeType.startsWith("video/")) VideoPhoto(photo, Modifier.fillMaxSize().navigationBarsPadding())
        else ZoomablePhoto(photo, doubleTapZoom = true, onTap = close)
        IconButton(onClick = close, modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding()) {
            Icon(Icons.Default.Close, "关闭预览", tint = Color.White)
        }
    }
}

@Composable
internal fun RoundSummary(
    session: ReviewSession, load: suspend () -> List<PhotoItem>, submit: (List<Long>) -> Unit,
    undo: () -> Unit, home: () -> Unit
) {
    val dc = designColors()
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<PhotoItem>?>(null) }
    var protectedIds by remember { mutableStateOf(emptySet<Long>()) }
    var spared by rememberSaveable { mutableStateOf(longArrayOf()) }
    var preview by remember { mutableStateOf<PhotoItem?>(null) }
    val pop = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val list = load()
        protectedIds = withContext(Dispatchers.IO) { list.filterNot { context.canTrash(it) }.map { it.mediaId }.toSet() }
        items = list
        pop.animateTo(1f, spring(dampingRatio = 0.48f, stiffness = 250f))
    }
    val pending = items.orEmpty()
    val chosen = pending.filter { it.mediaId !in spared && it.mediaId !in protectedIds }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.CheckCircle, null, Modifier.size(66.dp).scale(pop.value), tint = dc.success)
        Text(if (session.queue.isEmpty()) "暂时没有待整理的照片" else "本轮已看 ${session.position} 张",
            fontSize = 22.sp, fontWeight = FontWeight.Bold, color = dc.ink)
        if (session.position > 0) TextButton(onClick = undo) { Text("撤销上一步") }
        if (pending.isNotEmpty()) {
            Text("待移入回收站 · ${chosen.size} 张 · ${formatCapacity(chosen.sumOf { it.size })}", color = dc.ink)
            Text("可取消勾选改为保留，受保护的照片自动保留", color = dc.slate, fontSize = 12.sp)
        }
        LazyVerticalGrid(GridCells.Adaptive(94.dp), Modifier.weight(1f).padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(pending, key = { it.mediaId }) { photo ->
                Box {
                    VideoAwareImage(photo, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                        .clickable { preview = photo }, contentScale = ContentScale.Crop)
                    val id = photo.mediaId
                    Checkbox(id !in spared && id !in protectedIds, { checked ->
                        spared = if (checked) spared.filterNot { it == id }.toLongArray() else spared + id
                    }, Modifier.align(Alignment.TopEnd), enabled = id !in protectedIds)
                }
            }
        }
        Button(onClick = { submit(chosen.map { it.mediaId }) }, enabled = items != null,
            modifier = Modifier.fillMaxWidth()) {
            Text(when {
                chosen.isNotEmpty() -> "确认移入回收站，再来一组"
                pending.isNotEmpty() -> "全部保留，再来一组"
                else -> "再来一组"
            })
        }
        TextButton(onClick = home) { Text(if (pending.isEmpty()) "返回首页" else "稍后处理，返回首页") }
    }
    preview?.let { FullPhoto(it) { preview = null } }
}

private fun Context.metadata(photo: PhotoItem, location: Boolean): String = buildString {
    val uri = photo.uri.toUri()
    val date = Instant.ofEpochMilli(photo.dateTaken).atZone(ZoneId.systemDefault())
    if (photo.dateTaken > 0) appendLine(date.format(DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm")))
    appendLine("${photo.mimeType} · ${formatCapacity(photo.size)}")
    appendLine(photo.album)
    runCatching {
        contentResolver.query(uri, arrayOf("width", "height"), null, null, null)?.use {
            if (it.moveToFirst()) appendLine("${it.getInt(0)} × ${it.getInt(1)}")
        }
    }
    if (photo.mimeType.startsWith("image/")) {
        val exif = runCatching {
            contentResolver.openInputStream(if (location) MediaStore.setRequireOriginal(uri) else uri)?.use { ExifInterface(it) }
        }.getOrNull()
        appendLine("设备  " + (exif?.getAttribute(ExifInterface.TAG_MODEL) ?: "未知"))
        if (location) appendLine(exif?.latLong?.let { "坐标  ${it[0]}, ${it[1]}" } ?: "无可用坐标")
    }
}

@Composable
internal fun PhotoDetails(photo: PhotoItem, close: () -> Unit) {
    val context = LocalContext.current
    val journal = remember { Journal(context) }
    val id = photo.mediaId
    var note by rememberSaveable(id) { mutableStateOf(journal.note(id)) }
    var isSealed by remember(id) { mutableStateOf(journal.due(id) != null) }
    var location by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED) }
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { location = it }
    val info by produceState("", id, location) { value = withContext(Dispatchers.IO) { context.metadata(photo, location) } }
    AlertDialog(onDismissRequest = close, title = { Text("照片信息") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(photo.displayName, fontWeight = FontWeight.Bold)
            Text(info)
            if (!location && photo.mimeType.startsWith("image/")) TextButton(onClick = {
                grant.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
            }) { Text("授权读取原图拍摄坐标") }
            OutlinedTextField(note, { note = it.take(160) }, label = { Text("给这张照片留一句话") })
            if (photo.mimeType.startsWith("image/")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(isSealed, { isSealed = it })
                    Text("回忆胶囊 · ${journal.due(id) ?: LocalDate.now().plusYears(1)} 提醒我")
                }
                Text("封存后从整理和清理中排除。仅保留引用，请勿删除原图。", fontSize = 12.sp)
            }
        }
    }, confirmButton = { TextButton(onClick = {
        journal.annotate(id, note)
        if (isSealed != (journal.due(id) != null)) journal.seal(id, if (isSealed) LocalDate.now().plusYears(1) else null)
        close()
    }) { Text("保存") } }, dismissButton = { TextButton(onClick = close) { Text("关闭") } })
}
