package com.github.you9you.zukumon.proc

/** /proc/<pid>/stat 解析结果（数值单位：jiffies / 页） */
data class StatFields(
    val comm: String,
    val state: Char,
    val ppid: Int,
    val utime: Long,
    val stime: Long,
    val threads: Int,
    val starttime: Long,
    val rssPages: Long,
)

/**
 * 解析 /proc/<pid>/stat 单行文本。comm 可含空格与括号，
 * 以最后一个 ')' 之后的字段为准：state=0, ppid=1, utime=11, stime=12,
 * threads=17, starttime=19, rss=21（0 基）。
 */
fun parseProcStat(line: String): StatFields? {
    val open = line.indexOf('(')
    val close = line.lastIndexOf(')')
    if (open < 0 || close <= open) return null
    val comm = line.substring(open + 1, close)
    val rest = line.substring(close + 2).split(' ').filter { it.isNotEmpty() }
    if (rest.size < 22) return null
    val pidStr = line.substring(0, open).trim()
    if (pidStr.isEmpty() || rest[0].length != 1) return null
    return StatFields(
        comm = comm,
        state = rest[0][0],
        ppid = rest[1].toIntOrNull() ?: return null,
        utime = rest[11].toLongOrNull() ?: return null,
        stime = rest[12].toLongOrNull() ?: return null,
        threads = rest[17].toIntOrNull() ?: return null,
        starttime = rest[19].toLongOrNull() ?: return null,
        rssPages = rest[21].toLongOrNull() ?: return null,
    )
}

/** 快照原始行（未做 CPU 差值） */
data class RawProc(
    val pid: Int,
    val ppid: Int,
    val uid: Int,
    val gid: Int,
    val threads: Int,
    val state: Char,
    val utime: Long,
    val stime: Long,
    val rssBytes: Long,
    val starttime: Long,
    val comm: String,
    val cmdline: String,
)

data class RawSnapshot(
    val totalJiffies: Long,
    val idleJiffies: Long,
    val ncpu: Int,
    val memTotalKb: Long,
    val memAvailKb: Long,
    val load1: Double,
    val bootTimeSec: Long,
    val procs: List<RawProc>,
)

/**
 * 解析 ProcService 返回的快照文本：
 * S|total|idle|ncpu|memTotalKb|memAvailKb|load1|btime
 * P|pid|ppid|uid|gid|threads|state|utime|stime|rssBytes|starttime|comm|cmdline
 */
fun parseSnapshot(text: String): RawSnapshot? {
    var header: List<String>? = null
    val procs = ArrayList<RawProc>()
    for (line in text.lineSequence()) {
        when {
            line.startsWith(WireFormat.HEADER) ->
                header = line.substring(WireFormat.HEADER.length).split('|')

            line.startsWith(WireFormat.PROC) -> {
                val f = line.substring(WireFormat.PROC.length).split('|')
                if (f.size < 12) continue
                procs += RawProc(
                    pid = f[0].toIntOrNull() ?: continue,
                    ppid = f[1].toIntOrNull() ?: continue,
                    uid = f[2].toIntOrNull() ?: continue,
                    gid = f[3].toIntOrNull() ?: -1,
                    threads = f[4].toIntOrNull() ?: continue,
                    state = f[5].firstOrNull() ?: '?',
                    utime = f[6].toLongOrNull() ?: continue,
                    stime = f[7].toLongOrNull() ?: continue,
                    rssBytes = f[8].toLongOrNull() ?: continue,
                    starttime = f[9].toLongOrNull() ?: continue,
                    comm = f[10],
                    cmdline = f[11],
                )
            }
        }
    }
    val h = header ?: return null
    if (h.size < 7) return null
    return RawSnapshot(
        totalJiffies = h[0].toLongOrNull() ?: return null,
        idleJiffies = h[1].toLongOrNull() ?: return null,
        ncpu = h[2].toIntOrNull() ?: return null,
        memTotalKb = h[3].toLongOrNull() ?: return null,
        memAvailKb = h[4].toLongOrNull() ?: return null,
        load1 = h[5].toDoubleOrNull() ?: return null,
        bootTimeSec = h[6].toLongOrNull() ?: return null,
        procs = procs,
    )
}

/** Linux USER_HZ 固定 100 */
private const val USER_HZ = 100L

/** 结合上一帧计算 CPU 差值；prev 为 null 时所有 cpuPct 为 null */
fun RawSnapshot.withCpuDiff(prev: RawSnapshot?, ts: Long): Snapshot {
    val dTotal = if (prev != null) totalJiffies - prev.totalJiffies else 0
    val dIdle = if (prev != null) idleJiffies - prev.idleJiffies else 0
    val totalPct = if (prev != null && dTotal > 0)
        (dTotal - dIdle).toDouble() / dTotal * 100.0 else null

    val prevTimes: Map<Int, Long>? = prev?.procs?.associate { it.pid to it.utime + it.stime }
    val procs = procs.map { p ->
        val cpu = if (prevTimes != null && dTotal > 0) {
            val old = prevTimes[p.pid]
            val d = p.utime + p.stime - (old ?: p.utime + p.stime)
            if (old != null && d >= 0) d.toDouble() / dTotal * ncpu * 100.0 else null
        } else null
        ProcInfo(
            pid = p.pid, ppid = p.ppid, uid = p.uid, gid = p.gid,
            threads = p.threads, state = p.state,
            utime = p.utime, stime = p.stime,
            rssBytes = p.rssBytes,
            startTimeSec = bootTimeSec + p.starttime / USER_HZ,
            comm = p.comm, cmdline = p.cmdline,
            cpuPct = cpu?.coerceAtMost(ncpu * 100.0),
        )
    }
    return Snapshot(
        ts = ts, cpuPct = totalPct?.coerceIn(0.0, 100.0), ncpu = ncpu,
        memTotalKb = memTotalKb, memAvailKb = memAvailKb,
        load1 = load1, bootTimeSec = bootTimeSec, procs = procs,
    )
}

/** 解析 smaps_rollup 文本，返回 (Pss 字节, Rss 字节)；全 0 表示未取到 */
fun parseSmapsRollup(text: String): Pair<Long, Long> {
    var pss = 0L
    var rss = 0L
    for (line in text.lineSequence()) {
        when {
            line.startsWith("Pss:") -> pss += kbFrom(line)
            line.startsWith("Rss:") -> rss += kbFrom(line)
        }
    }
    return pss to rss
}

private fun kbFrom(line: String): Long =
    line.substringAfter(':').trim().removeSuffix("kB").trim().toLongOrNull()?.times(1024) ?: 0L
