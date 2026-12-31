package com.github.you9you.zukumon

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlin.system.exitProcess
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.github.you9you.zukumon.shizuku.ShizukuStatus
import com.github.you9you.zukumon.ui.DetailScreen
import com.github.you9you.zukumon.ui.MainScreen
import com.github.you9you.zukumon.ui.StatusScreen
import com.github.you9you.zukumon.ui.theme.ZukuMonTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ZukuMonTheme {
                val app = LocalContext.current.applicationContext as Application
                val vm = remember { MonitorViewModel(app) }
                DisposableEffect(vm) {
                    onDispose { vm.clear() }
                }
                // 退到后台停轮询省电，回前台立即恢复
                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val obs = LifecycleEventObserver { _, event ->
                        vm.foreground = event == Lifecycle.Event.ON_RESUME
                    }
                    lifecycleOwner.lifecycle.addObserver(obs)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
                }
                AppRoot(vm)
            }
        }
    }
}

@Composable
fun AppRoot(vm: MonitorViewModel) {
    val status by vm.bridge.status.collectAsState()
    val activity = LocalContext.current as Activity
    var detailPid by remember { mutableStateOf<Int?>(null) }
    var backProgress by remember { mutableFloatStateOf(0f) }

    // 预测式返回：把手势进度流接到详情页的缩放动画上，取消则回弹，完成才出栈
    PredictiveBackHandler(enabled = detailPid != null) { progress ->
        try {
            progress.collect { backProgress = it.progress }
            // 手势完成（流正常结束）才出栈
            detailPid = null
        } catch (_: CancellationException) {
            // 手势取消：留在详情页
        }
        backProgress = 0f
    }

    // 列表页按返回 = 彻底退出：先同步送达 procmon 销毁事务，再清任务并终结自身进程
    // （仅 finish 会让进程转缓存驻留，应用管理仍可"结束运行"，监控类 App 应走干净）
    BackHandler(enabled = detailPid == null) {
        vm.clear()
        activity.finishAndRemoveTask()
        exitProcess(0)
    }

    if (status != ShizukuStatus.Ready) {
        StatusScreen(status, onRequest = vm.bridge::requestPermission, onRetry = vm.bridge::refresh)
        return
    }
    val detail = detailPid
    // 两页共存：MainScreen 永不销毁（刷新循环/列表状态/滚动位置全保住），
    // 详情页浮层覆盖；返回瞬间零重建不卡顿，预测返回动画还能透出底下的真实列表
    Box(Modifier.fillMaxSize()) {
        MainScreen(
            vm, onDetail = { detailPid = it },
            paused = detail != null,
            modifier = Modifier.fillMaxSize().alpha(if (detail != null) 0f else 1f),
        )
        if (detail != null) {
            DetailScreen(
                vm, pid = detail, onBack = { detailPid = null },
                modifier = Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .pointerInput(Unit) { } // 吞触摸，防止空白处穿透到底下列表
                    .graphicsLayer {
                        val p = backProgress
                        scaleX = 1f - 0.15f * p
                        scaleY = 1f - 0.15f * p
                        alpha = 1f - 0.35f * p
                    },
            )
        }
    }
}
