package com.github.you9you.zukumon.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.github.you9you.zukumon.shizuku.ShizukuStatus

private const val DOWNLOAD_URL = "https://shizuku.rikka.app/download/"

@Composable
fun StatusScreen(status: ShizukuStatus, onRequest: () -> Unit, onRetry: () -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("ZukuMon", style = MaterialTheme.typography.headlineMedium)
        Card(modifier = Modifier.widthIn(max = 420.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val (title, desc) = when (status) {
                    ShizukuStatus.Checking -> "检测中…" to "正在查找 Shizuku 服务"
                    ShizukuStatus.NotInstalled -> "未安装 Shizuku" to
                        "ZukuMon 依赖 Shizuku 提供的 shell 权限读取全量进程数据，请先安装并激活 Shizuku。"
                    ShizukuStatus.NotRunning -> "Shizuku 未运行" to
                        "请打开 Shizuku 并通过无线调试或 Root 启动服务，然后返回本页重试。"
                    ShizukuStatus.OldServer -> "Shizuku 版本过旧" to "服务端协议低于 v11，请升级 Shizuku。"
                    ShizukuStatus.NoPermission -> "等待授权" to "点击下方按钮，在 Shizuku 弹窗中允许授权。"
                    ShizukuStatus.DeniedForever -> "授权已被永久拒绝" to
                        "请在 Shizuku 应用里重新允许 ZukuMon 的访问，或重装本应用。"
                    ShizukuStatus.Ready -> "就绪" to ""
                }
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(desc, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Start)
            }
        }
        when (status) {
            ShizukuStatus.NotInstalled, ShizukuStatus.OldServer ->
                Button(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD_URL)))
                }) { Text("下载 Shizuku") }

            ShizukuStatus.NoPermission -> Button(onClick = onRequest) { Text("请求授权") }

            ShizukuStatus.NotRunning, ShizukuStatus.Checking ->
                OutlinedButton(onClick = onRetry) { Text("重新检测") }

            ShizukuStatus.DeniedForever -> OutlinedButton(onClick = onRetry) { Text("重新检测") }

            ShizukuStatus.Ready -> {}
        }
    }
}
