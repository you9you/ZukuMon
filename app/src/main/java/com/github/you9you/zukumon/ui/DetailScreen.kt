package com.github.you9you.zukumon.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.github.you9you.zukumon.MonitorViewModel
import com.github.you9you.zukumon.proc.AppNames
import com.github.you9you.zukumon.proc.formatUid
import com.github.you9you.zukumon.proc.parseSmapsRollup
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(vm: MonitorViewModel, pid: Int, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val snap by vm.snapshot.collectAsState()
    val proc = snap?.procs?.firstOrNull { it.pid == pid }
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var fd by remember(pid) { mutableStateOf(-1) }
    var pss by remember(pid) { mutableStateOf(-1L) }
    var smapsRss by remember(pid) { mutableStateOf(-1L) }
    var killMsg by remember(pid) { mutableStateOf<String?>(null) }
    var showKill by remember(pid) { mutableStateOf(false) }

    LaunchedEffect(pid) {
        fd = vm.fdCount(pid)
        vm.smapsRollup(pid)?.let { t -> val pr = parseSmapsRollup(t); pss = pr.first; smapsRss = pr.second }
    }

    Scaffold(modifier = modifier, topBar = {
        TopAppBar(
            title = { Text("进程 $pid", style = MaterialTheme.typography.titleMedium) },
            navigationIcon = {
                TextButton(onClick = onBack) { Text("←") }
            },
        )
    }) { padding ->
        if (proc == null) {
            Column(modifier = Modifier.fillMaxSize().padding(padding), verticalArrangement = Arrangement.Center) {
                Text("  进程已退出", color = MaterialTheme.colorScheme.outline)
            }
            return@Scaffold
        }
        val label = if (proc.isAppUid) AppNames.labelFor(context.packageManager, proc.uid, proc.baseName) else null
        Column(
            modifier = Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(label ?: proc.displayName, style = MaterialTheme.typography.titleLarge)
            FieldRow("用户 / PID", "${formatUid(proc.uid)} (${proc.uid}) · pid ${proc.pid} · ppid ${proc.ppid}")
            FieldRow("状态 / 线程", "${proc.state} · ${proc.threads} 线程")
            FieldRow("CPU", fmtPct(proc.cpuPct) + "（单核口径）")
            FieldRow("RSS", fmtBytes(proc.rssBytes))
            FieldRow("PSS", fmtBytes(pss))
            FieldRow("smaps Rss", fmtBytes(smapsRss))
            FieldRow("FD 数", if (fd >= 0) fd.toString() else "--")
            FieldRow("启动时间", fmtEpoch(proc.startTimeSec))
            FieldRow("jiffies", "utime ${proc.utime} · stime ${proc.stime}")
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("cmdline", style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = { clipboard.setText(AnnotatedString(proc.cmdline)) }) { Text("复制") }
            }
            Text(
                proc.cmdline.ifBlank { "（内核线程，无 cmdline）" },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { showKill = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("结束进程") }
                killMsg?.let {
                    AssistChip(onClick = {}, label = { Text(if (it == "OK") "已发送信号" else it) })
                }
            }
        }
    }

    if (showKill) {
        KillSignalDialog(
            onSignal = { sig ->
                showKill = false
                scope.launch { killMsg = vm.kill(pid, sig) }
            },
            onDismiss = { showKill = false },
        )
    }
}

@Composable
private fun KillSignalDialog(onSignal: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择信号") },
        text = { Text("SIGTERM (15)：礼貌请求退出，可能被忽略。\nSIGKILL (9)：内核直接杀死。") },
        confirmButton = { Button(onClick = { onSignal(9) }) { Text("SIGKILL") } },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onSignal(15) }) { Text("SIGTERM") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

@Composable
private fun FieldRow(key: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(key, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}
