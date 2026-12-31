package com.github.you9you.zukumon

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.github.you9you.zukumon.proc.ProcMonitor
import com.github.you9you.zukumon.shizuku.ShizukuBridge

enum class SortKey { CPU, MEM, PID, NAME }
enum class ProcFilter { ALL, APP, SYSTEM }

class MonitorViewModel(app: Application) : AndroidViewModel(app) {

    val bridge = ShizukuBridge(app)
    private val monitor = ProcMonitor(bridge)
    val snapshot = monitor.snapshot

    var sortKey by mutableStateOf(SortKey.CPU)
    var sortAsc by mutableStateOf(false)
    // 默认只看 App（普通应用 uid + systemui 等系统 uid 的已安装包），/system 守护与内核线程归"系统"
    var filter by mutableStateOf(ProcFilter.APP)
    var query by mutableStateOf("")
    var autoRefresh by mutableStateOf(true)
    /** 前台标记：后台时暂停 2s 轮询省电（由 MainActivity 的 lifecycle 观察器维护） */
    var foreground by mutableStateOf(true)

    suspend fun tick() = monitor.tick()

    suspend fun smapsRollup(pid: Int) = monitor.smapsRollup(pid)
    suspend fun fdCount(pid: Int) = monitor.fdCount(pid)
    suspend fun kill(pid: Int, sig: Int) = monitor.kill(pid, sig)

    /** 由 MainActivity 的 DisposableEffect 调用（未走 ViewModelStore，onCleared 不会触发） */
    fun clear() {
        bridge.destroy()
    }
}
