package com.github.you9you.zukumon.proc

import android.util.Log
import com.github.you9you.zukumon.shizuku.ShizukuBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 轮询 SNAP、做 CPU 差值、提供详情/kill 入口 */
class ProcMonitor(private val bridge: ShizukuBridge) {

    private companion object { const val TAG = "ZukuMon" }

    private val _snapshot = MutableStateFlow<Snapshot?>(null)
    val snapshot: StateFlow<Snapshot?> = _snapshot

    private var prev: RawSnapshot? = null

    /** 拉一帧快照；失败返回 false 并保留旧数据 */
    suspend fun tick(): Boolean {
        val wasFirst = prev == null
        if (!tickOnce()) return false
        // 首帧无 CPU 差值（需两帧相减）：短间隔补采一帧，让列表一出现就按真实 CPU 排序
        if (wasFirst) {
            delay(600)
            tickOnce()
        }
        return true
    }

    private suspend fun tickOnce(): Boolean {
        val text = try {
            bridge.rpc("S")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "tick rpc failed", e)
            return false
        }
        if (!text.startsWith(WireFormat.HEADER)) {
            Log.w(TAG, "tick bad reply: ${text.take(120)}")
            return false
        }
        val raw = parseSnapshot(text) ?: return false
        _snapshot.value = raw.withCpuDiff(prev, ts = System.currentTimeMillis())
        prev = raw
        return true
    }

    suspend fun smapsRollup(pid: Int): String? =
        safeRpc("C /proc/$pid/smaps_rollup")?.takeIf { !it.startsWith("E|") }

    suspend fun fdCount(pid: Int): Int =
        safeRpc("F /proc/$pid/fd")?.toIntOrNull() ?: -1

    /** 返回 "OK" 或 "E|..." */
    suspend fun kill(pid: Int, sig: Int): String =
        safeRpc("K $sig $pid") ?: "E|service unavailable"

    fun reset() {
        prev = null
        _snapshot.value = null
    }

    private suspend fun safeRpc(cmd: String): String? = try {
        bridge.rpc(cmd)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
