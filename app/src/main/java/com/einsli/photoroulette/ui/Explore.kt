package com.einsli.photoroulette.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.einsli.photoroulette.AppUiState
import com.einsli.photoroulette.PhotoViewModel
import com.einsli.photoroulette.data.Journal
import com.einsli.photoroulette.data.PhotoState
import com.einsli.photoroulette.model.*
import kotlinx.coroutines.*
import java.time.*
import kotlin.random.Random

@Composable
internal fun Explore(state: AppUiState, vm: PhotoViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val journal = remember { Journal(context) }
    val dc = designColors()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var topic by rememberSaveable { mutableStateOf<DailyTheme?>(null) }
    topic?.let {
        CleanupScreen(vm, it) { topic = null }
        return
    }
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize(), color = dc.pageBg, contentColor = dc.ink) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "首页") }
                Text("探索", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            TabRow(selectedTabIndex = tab, containerColor = dc.pageBg) {
                listOf("回忆胶囊", "主题轮盘", "成长报告").forEachIndexed { i, label ->
                    Tab(tab == i, onClick = { tab = i }, text = { Text(label) })
                }
            }
            when (tab) {
                0 -> JournalPage(vm, journal)
                1 -> ThemeWheel(vm) { topic = it }
                2 -> Growth(state, vm, journal)
            }
        }
    }
}

@Composable
private fun ThemeWheel(vm: PhotoViewModel, open: (DailyTheme) -> Unit) {
    val dc = designColors()
    val scope = rememberCoroutineScope()
    var choices by remember { mutableStateOf<List<DailyTheme>?>(null) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val angle = remember { Animatable(0f) }
    val today = LocalDate.now()
    LaunchedEffect(Unit) {
        choices = try {
            withContext(Dispatchers.Default) { themes(vm.analysisCandidates(), today).shuffled(Random(today.toEpochDay())) }
        } catch (_: SecurityException) { emptyList() }
    }
    val all = choices.orEmpty()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
        if (all.isEmpty()) {
            if (choices == null) CircularProgressIndicator() else Text("没有可整理的照片，请检查相册权限")
            return@Column
        }
        val current = all[index % all.size]
        val colors = listOf(0xff3773ca, 0xff3fbaab, 0xff925ec6, 0xffef9965, 0xff5b9bd7, 0xffdd718d)
        Text("每日主题 · ${today.monthValue} 月 ${today.dayOfMonth} 日", color = dc.slate)
        Box(Modifier.size(218.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(194.dp).rotate(angle.value)) {
                val sweep = 360f / all.size
                all.indices.forEach { i ->
                    drawArc(Color(colors[i]), -90f + (i - 0.5f) * sweep, sweep - 2f, true)
                }
                drawCircle(dc.card, size.minDimension * 0.31f)
            }
            Icon(Icons.Default.ArrowDropDown, null, Modifier.align(Alignment.TopCenter).size(34.dp))
            Icon(Icons.Default.AutoAwesome, null, Modifier.size(44.dp), tint = dc.accentText)
        }
        Text(current.title, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text("${current.photos.size} 项 · ${formatCapacity(current.photos.sumOf { it.size })}", color = dc.slate)
        Button(enabled = !angle.isRunning, onClick = { open(current) }) { Text("查看并整理") }
        OutlinedButton(enabled = !angle.isRunning && all.size > 1, onClick = {
            scope.launch {
                val next = (index + Random.nextInt(1, all.size)) % all.size
                angle.animateTo(angle.value - angle.value % 360f + 1080f - next * 360f / all.size, tween(1100))
                index = next
            }
        }) { Text("转一下，换个主题") }
        Text("从已授权的媒体中抽取，跳过收藏和胶囊。", fontSize = 12.sp, color = dc.slate)
    }
}

private fun Long.localDay() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()

@Composable
private fun JournalPage(vm: PhotoViewModel, journal: Journal) {
    val dc = designColors()
    val today = LocalDate.now()
    var revision by remember { mutableIntStateOf(0) }
    var photos by remember { mutableStateOf<List<PhotoItem>?>(null) }
    var preview by remember { mutableStateOf<PhotoItem?>(null) }
    var detail by remember { mutableStateOf<PhotoItem?>(null) }
    var randomDay by remember { mutableStateOf<LocalDate?>(null) }
    var all by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(revision) {
        photos = try { withContext(Dispatchers.IO) { vm.memories().filter {
            it.mimeType.startsWith("image/") && it.state != PhotoState.DELETE_PENDING
        } } } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    val items = photos.orEmpty()
    val dates = remember(items) { items.filter { it.dateTaken > 0 }.groupBy { it.dateTaken.localDay() } }
    val timeline = remember(items) { items.filter { it.dateTaken > 0 }.groupBy { YearMonth.from(it.dateTaken.localDay()) }.entries.toList() }
    val capsules = remember(items, revision) { val ids = journal.capsules(); items.filter { it.mediaId in ids } }
    val notes = remember(items, revision) { val ids = journal.annotated(); items.filter { it.mediaId in ids } }
    val anniversaries = remember(items) { dates.filterKeys { it.year < today.year && MonthDay.from(it) == MonthDay.from(today) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text("点照片放大，点下方文字写留言或封存一年。", color = dc.slate, fontSize = 13.sp)
            if (photos == null) LinearProgressIndicator()
            else if (items.isEmpty()) Text("请先扫描带有拍摄日期的照片")
        }
        if (items.any { it.dateTaken <= 0 }) item {
            FilmStrip("日期未知", items.filter { it.dateTaken <= 0 }, journal, { preview = it }, { detail = it })
        }
        if (capsules.isNotEmpty()) item {
            FilmStrip("回忆胶囊", capsules, journal, { preview = it }, { detail = it })
        }
        if (notes.isNotEmpty()) item {
            FilmStrip("我的留言", notes, journal, { preview = it }, { detail = it })
        }
        anniversaries.forEach { (day, group) ->
            item { FilmStrip("${today.year - day.year} 年前的今天", group, journal, { preview = it }, { detail = it }) }
        }
        if (dates.isNotEmpty()) item {
            FilledTonalButton(onClick = { randomDay = dates.keys.random() }) { Text("随机回到某一天") }
            randomDay?.let { day ->
                FilmStrip(day.toString(), dates[day].orEmpty(), journal, { preview = it }, { detail = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("年度时间线", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = { all = !all }) { Text(if (all) "只看每月精选" else "查看全部") }
            }
        }
        items(timeline) { (month, group) ->
            val highlights = remember(group, all) {
                if (all) group else group.sortedByDescending { it.state == PhotoState.KEEP }
                    .distinctBy { it.dateTaken.localDay() }.take(6)
            }
            FilmStrip("${month.year} 年 ${month.monthValue} 月 · ${group.size} 张", highlights, journal,
                { preview = it }, { detail = it })
        }
    }
    preview?.let { FullPhoto(it) { preview = null } }
    detail?.let { PhotoDetails(it) { detail = null; revision++ } }
}

@Composable
private fun FilmStrip(title: String, photos: List<PhotoItem>, journal: Journal,
                      preview: (PhotoItem) -> Unit, detail: (PhotoItem) -> Unit) {
    val dc = designColors()
    Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = dc.ink)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(photos, key = { it.mediaId }) { photo ->
            val date = journal.due(photo.mediaId)
            Column(Modifier.width(134.dp)) {
                AsyncImage(photo.uri, photo.displayName, Modifier.size(134.dp).clip(RoundedCornerShape(18.dp))
                    .clickable { preview(photo) }, contentScale = ContentScale.Crop)
                Text(if (date != null) {
                    if (date <= LocalDate.now()) "到期啦 · 打开" else "$date 到期"
                } else journal.note(photo.mediaId).ifEmpty { "留言 · 封存" },
                    Modifier.fillMaxWidth().clickable { detail(photo) }.padding(vertical = 10.dp),
                    color = dc.accentText, fontSize = 13.sp, maxLines = 2)
            }
        }
    }
}

@Composable
private fun Growth(state: AppUiState, vm: PhotoViewModel, journal: Journal) {
    val dc = designColors()
    var goal by remember { mutableIntStateOf(journal.weeklyGoal) }
    val progress = (state.week.organized.toFloat() / goal).coerceIn(0f, 1f)
    val records by produceState(emptyList<com.einsli.photoroulette.data.PhotoDao.MonthSummary>(), vm) { value = vm.history() }
    val annual = remember(records) { records.groupBy { it.month.take(4).toInt() } }
    val now = LocalDate.now().year
    val years = remember(annual) { (annual.keys + now).sortedDescending() }
    var page by remember { mutableIntStateOf(0) }
    val year = years[page.coerceAtMost(years.lastIndex)]
    val entries = annual[year].orEmpty()
    val days = entries.sumOf { it.days }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = dc.card), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("本周成长", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        Text("${state.week.organized} / $goal 张 · 连续 ${state.stats.streak} 天")
                    }
                    Canvas(Modifier.size(88.dp)) {
                        val w = size.width
                        val h = w * (0.18f + 0.62f * progress)
                        val base = Offset(w / 2, w * 0.9f)
                        drawLine(dc.success, base, base - Offset(0f, h), w * 0.05f, StrokeCap.Round)
                        repeat(2 + (progress * 5).toInt()) { i ->
                            val side = if (i % 2 == 0) 1 else -1
                            val stem = base - Offset(0f, h * (i + 1) / (2 + (progress * 5).toInt()))
                            drawLine(dc.success, stem, stem + Offset(side * w * 0.16f, -w * 0.08f), w * 0.105f, StrokeCap.Round)
                        }
                        if (progress >= 1f) drawCircle(Color(0xffffb340), w * 0.1f, base - Offset(0f, h))
                    }
                }
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("每周目标", Modifier.weight(1f))
                    TextButton(enabled = goal > 10, onClick = { goal -= 10; journal.weeklyGoal = goal }) { Text("−10") }
                    Text("$goal")
                    TextButton(enabled = goal < 700, onClick = { goal += 10; journal.weeklyGoal = goal }) { Text("+10") }
                }
            }
        }
        val percent = (state.processed * 100L / state.total.coerceAtLeast(1)).coerceIn(0, 100)
        Text("当前相册已整理 $percent% · ${state.processed} / ${state.total} 张", color = dc.slate)
        Text("成就徽章", fontWeight = FontWeight.Bold, fontSize = 19.sp)
        listOf("第一步 · 整理 1 张" to (state.organized > 0), "百张纪念 · 整理 100 张" to (state.organized >= 100),
            "七日同行 · 连续 7 天" to (state.stats.streak >= 7), "本周达标" to (progress >= 1f)).forEach { (name, earned) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (earned) Icons.Default.EmojiEvents else Icons.Default.Lock, null, tint = if (earned) dc.accentText else dc.labelGray)
                Text(name, Modifier.padding(start = 10.dp), color = if (earned) dc.ink else dc.slate)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$year 年整理报告", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 19.sp)
            IconButton(enabled = page < years.lastIndex, onClick = { page++ }) { Text("‹", fontSize = 24.sp) }
            IconButton(enabled = page > 0, onClick = { page-- }) { Text("›", fontSize = 24.sp) }
        }
        Text("活跃 $days 天 · 整理 ${entries.sumOf { it.total }} 张 · 保留 ${entries.sumOf { it.kept }} 张")
        Text("按每张照片最后一次处理日期统计", color = dc.slate, fontSize = 12.sp)
        val peak = entries.maxOfOrNull { it.total } ?: 1
        entries.forEach { month ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${month.month.takeLast(2)} 月")
                LinearProgressIndicator(progress = { month.total.toFloat() / peak }, modifier = Modifier.weight(1f))
                Text("${month.total} 张")
            }
        }
        HorizontalDivider()
        Text("当前回收站  ${formatCapacity(state.stats.trashBytes)}")
        Text("累计已清除  ${formatCapacity(state.stats.freedBytes)}")
        Text("按已确认清除的文件大小估算，实际可用空间以系统为准。", color = dc.slate, fontSize = 12.sp)
    }
}
