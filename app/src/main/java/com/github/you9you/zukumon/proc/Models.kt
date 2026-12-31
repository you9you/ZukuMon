package com.github.you9you.zukumon.proc

/** 单次采样快照（客户端侧，cpuPct 已由差值算出） */
data class Snapshot(
    val ts: Long,
    /** 整机 CPU 占用 0..100，首帧为 null */
    val cpuPct: Double?,
    val ncpu: Int,
    val memTotalKb: Long,
    val memAvailKb: Long,
    val load1: Double,
    val bootTimeSec: Long,
    val procs: List<ProcInfo>,
)

data class ProcInfo(
    val pid: Int,
    val ppid: Int,
    val uid: Int,
    val gid: Int,
    val threads: Int,
    val state: Char,
    val utime: Long,
    val stime: Long,
    val rssBytes: Long,
    val startTimeSec: Long,
    val comm: String,
    val cmdline: String,
    /** 单核口径 0..100*ncpu，首帧或数据缺失为 null */
    val cpuPct: Double?,
) {
    /** 展示名：cmdline 首段，内核线程回退 [comm] */
    val displayName: String
        get() = cmdline.ifBlank { "[$comm]" }

    /** 去掉 :子进程 后缀 */
    val baseName: String
        get() = displayName.substringBefore(':')

    val isAppUid: Boolean get() = uid >= 10000
}

/** 快照文本行前缀协议（与 ProcService 保持一致） */
object WireFormat {
    const val HEADER = "S|"
    const val PROC = "P|"
}
