package com.github.you9you.zukumon.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.util.LruCache
import com.github.you9you.zukumon.MonitorViewModel
import com.github.you9you.zukumon.ProcFilter
import com.github.you9you.zukumon.SortKey
import com.github.you9you.zukumon.proc.AppNames
import com.github.you9you.zukumon.proc.ProcInfo
import com.github.you9you.zukumon.proc.Snapshot
import com.github.you9you.zukumon.proc.formatUid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.runtime.collectAsState

private val iconCache = object : LruCache<String, ImageBitmap>(96) {}

@Composable
fun MainScreen(vm: MonitorViewModel, onDetail: (Int) -> Unit, paused: Boolean = false, modifier: Modifier = Modifier) {
    val snap by vm.snapshot.collectAsState()
    val context = LocalContext.current
    val pm = context.packageManager
    val listState = rememberLazyListState()
    val scrolling = listState.isScrollInProgress

    // 滚动中冻结当前帧：新快照先攒着，惯性滚动结束后一次性应用，避免行在手指下跳变重组
    var shown by remember { mutableStateOf(snap) }
    var pending by remember { mutableStateOf<Snapshot?>(null) }
    LaunchedEffect(snap) {
        if (scrolling || paused) pending = snap
        else { shown = snap; pending = null }
    }
    LaunchedEffect(scrolling, paused) {
        if (!scrolling && !paused) pending?.let { shown = it; pending = null }
    }
    // 数据空→有（启动首帧到位）或用户切换视图时回顶；周期刷新保持原位
    LaunchedEffect(shown != null, vm.sortKey, vm.filter, vm.query) {
        if (shown != null) listState.scrollToItem(0)
    }

    LaunchedEffect(vm.autoRefresh, vm.foreground) {
        while (vm.autoRefresh && vm.foreground) {
            vm.tick()
            delay(2_000)
        }
    }

    Column(
        modifier = modifier.fillMaxSize()
            .statusBarsPadding(),
    ) {
        OverviewBar(shown?.cpuPct, shown?.memTotalKb, shown?.memAvailKb, shown?.load1, shown?.ts)
        Controls(vm)
        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            singleLine = true,
            placeholder = { Text("搜索名称 / 包名 / PID") },
        )
        val rows = remember(shown, vm.sortKey, vm.sortAsc, vm.filter, vm.query) {
            buildRows(shown?.procs, vm.filter, vm.query, vm.sortKey, vm.sortAsc, pm)
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            // 不用 key：带 key 时 LazyListState 会跟随行的新位置漂移滚动锚点，
            // CPU 排序刷新会导致视口"跟着某行走"跳到列表中间；纯 index 锚定则顶恒为顶
            items(rows, contentType = { "proc" }) { p ->
                ProcRow(p, pm, onDetail)
            }
        }
    }
}

private fun buildRows(
    procs: List<ProcInfo>?,
    filter: ProcFilter,
    query: String,
    sortKey: SortKey,
    asc: Boolean,
    pm: android.content.pm.PackageManager,
): List<ProcInfo> {
    var list = procs ?: return emptyList()
    if (filter != ProcFilter.ALL) {
        val app = filter == ProcFilter.APP
        list = list.filter { AppNames.isAppProcess(pm, it) == app }
    }
    val q = query.trim()
    if (q.isNotEmpty()) {
        list = list.filter { p ->
            p.pid.toString() == q ||
                p.displayName.contains(q, true) ||
                AppNames.labelFor(pm, p.uid, p.baseName)?.contains(q, true) == true
        }
    }
    // 次级键消除并列时的随机序（CPU 空闲全 0 时按内存排，视觉上始终"任务管理器"式有序）
    val cmp: Comparator<ProcInfo> = when (sortKey) {
        SortKey.CPU -> compareBy({ it.cpuPct ?: -1.0 }, { it.rssBytes })
        SortKey.MEM -> compareBy({ it.rssBytes }, { it.cpuPct ?: -1.0 })
        SortKey.PID -> compareBy { it.pid }
        SortKey.NAME -> compareBy({ it.displayName.lowercase() }, { it.pid })
    }
    return list.sortedWith(if (asc) cmp else cmp.reversed())
}

@Composable
private fun OverviewBar(cpu: Double?, memTotalKb: Long?, memAvailKb: Long?, load1: Double?, ts: Long?) {
    val mem = if (memTotalKb != null && memAvailKb != null)
        "${fmtKb(memTotalKb - memAvailKb)} / ${fmtKb(memTotalKb)}" else "--"
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("CPU ${fmtPct(cpu)}", style = MaterialTheme.typography.titleSmall)
        Text("内存 $mem", style = MaterialTheme.typography.titleSmall)
        Text("负载 " + (load1?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "--"),
            style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.weight(1f))
        if (ts != null) Text(fmtClock(ts), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun Controls(vm: MonitorViewModel) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(selected = vm.filter == ProcFilter.ALL, onClick = { vm.filter = ProcFilter.ALL }, label = { Text("全部") })
        FilterChip(selected = vm.filter == ProcFilter.APP, onClick = { vm.filter = ProcFilter.APP }, label = { Text("应用") })
        FilterChip(selected = vm.filter == ProcFilter.SYSTEM, onClick = { vm.filter = ProcFilter.SYSTEM }, label = { Text("系统") })
        Spacer(Modifier.weight(1f))
        AssistChip(onClick = {
            if (vm.sortKey == SortKey.CPU) vm.sortAsc = !vm.sortAsc else { vm.sortKey = SortKey.CPU; vm.sortAsc = false }
        }, label = { Text("CPU${arrow(vm, SortKey.CPU)}") })
        AssistChip(onClick = {
            if (vm.sortKey == SortKey.MEM) vm.sortAsc = !vm.sortAsc else { vm.sortKey = SortKey.MEM; vm.sortAsc = false }
        }, label = { Text("内存${arrow(vm, SortKey.MEM)}") })
        AssistChip(onClick = {
            if (vm.sortKey == SortKey.PID) vm.sortAsc = !vm.sortAsc else { vm.sortKey = SortKey.PID; vm.sortAsc = true }
        }, label = { Text("PID${arrow(vm, SortKey.PID)}") })
        AssistChip(onClick = {
            if (vm.sortKey == SortKey.NAME) vm.sortAsc = !vm.sortAsc else { vm.sortKey = SortKey.NAME; vm.sortAsc = true }
        }, label = { Text("名${arrow(vm, SortKey.NAME)}") })
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
        Text("自动刷新", style = MaterialTheme.typography.labelLarge)
        Switch(checked = vm.autoRefresh, onCheckedChange = { vm.autoRefresh = it })
    }
}

private fun arrow(vm: MonitorViewModel, key: SortKey) =
    if (vm.sortKey == key) (if (vm.sortAsc) "↑" else "↓") else ""

@Composable
private fun ProcRow(p: ProcInfo, pm: android.content.pm.PackageManager, onDetail: (Int) -> Unit) {
    val label = remember(p.uid, p.baseName) {
        AppNames.labelFor(pm, p.uid, p.baseName)
    }
    val pkg = remember(p.uid, p.baseName) {
        AppNames.pkgFor(pm, p.uid, p.baseName)
    }
    val icon by produceState<ImageBitmap?>(initialValue = null, pkg) {
        // 解码+绘制放 IO：produceState 默认在 composition（主线程）上下文，
        // 快速滚动撞缓存未命中会直接卡帧
        value = withContext(Dispatchers.IO) {
            pkg?.let { p ->
                iconCache.get(p) ?: drawableToImageBitmap(pm.getApplicationIcon(p))?.also { iconCache.put(p, it) }
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onDetail(p.pid) }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            if (icon != null)
                Image(icon!!, contentDescription = null, modifier = Modifier.size(28.dp))
            else
                Text("·", fontSize = 20.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(
                label ?: p.displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${formatUid(p.uid)} · pid ${p.pid} · ${p.threads} 线程",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                fontFamily = FontFamily.Monospace,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(96.dp)) {
            Text(fmtPct(p.cpuPct), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
            // 手绘进度条替代 LinearProgressIndicator：lambda 版自带逐帧动画插值，
            // 屏上 20 行静止也在烧重绘；Canvas 只在数据变化时画一次
            val frac = ((p.cpuPct ?: 0.0) / 100.0).coerceIn(0.0, 1.0).toFloat()
            val track = MaterialTheme.colorScheme.surfaceVariant
            val fill = MaterialTheme.colorScheme.primary
            Canvas(modifier = Modifier.fillMaxWidth().height(3.dp)) {
                val h = size.height
                drawRoundRect(track, cornerRadius = CornerRadius(h / 2), size = Size(size.width, h))
                if (frac > 0f)
                    drawRoundRect(fill, cornerRadius = CornerRadius(h / 2), size = Size(size.width * frac, h))
            }
        }
        Text(
            fmtBytes(p.rssBytes),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(72.dp),
            textAlign = TextAlign.End,
        )
    }
}

private fun drawableToImageBitmap(d: android.graphics.drawable.Drawable): ImageBitmap? = runCatching {
    val w = d.intrinsicWidth.coerceAtLeast(1)
    val h = d.intrinsicHeight.coerceAtLeast(1)
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    d.setBounds(0, 0, w, h)
    d.draw(canvas)
    bmp.asImageBitmap()
}.getOrNull()
