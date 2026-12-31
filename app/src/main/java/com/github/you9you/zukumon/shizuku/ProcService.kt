package com.github.you9you.zukumon.shizuku

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.system.Os
import android.system.OsConstants
import com.github.you9you.zukumon.proc.WireFormat
import com.github.you9you.zukumon.proc.parseProcStat
import java.io.File
import java.nio.file.Files

/**
 * Shizuku UserService：运行在 shell(2000) 或 root(0) 身份的独立进程，
 * 负责一切 /proc 读取与 kill（App 自身进程受 hidepid 限制看不到别的进程）。
 *
 * 手写 Binder（AGP9 无 AIDL 代码生成）：
 * - RPC_TX(1)   : data=命令字符串, reply=结果字符串
 * - 16777115    : Shizuku 约定 destroy 事务码，直接退进程
 *
 * 命令协议：
 * - "S"             快照（S 头行 + 每进程 P 行）
 * - "C <path>"      读文件（≤512KB，NUL 转空格）
 * - "F <path>"      目录条目数（fd 计数）
 * - "K <sig> <pid>" 杀进程
 */
class ProcService @JvmOverloads constructor(@Suppress("unused") private val context: Context? = null) : Binder() {

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = when (code) {
        DESTROY_TX -> {
            reply?.writeInt(0)
            System.exit(0)
            true
        }

        RPC_TX -> {
            val cmd = data.readString().orEmpty()
            val out = try {
                dispatch(cmd)
            } catch (t: Throwable) {
                "E|${t.javaClass.simpleName}: ${t.message}"
            }
            reply?.writeString(out)
            true
        }

        else -> super.onTransact(code, data, reply, flags)
    }

    private fun dispatch(cmd: String): String = when {
        cmd == "S" -> snapshot()
        cmd.startsWith("C ") -> cat(cmd.substring(2))
        cmd.startsWith("F ") -> (File(cmd.substring(2)).list()?.size ?: -1).toString()
        cmd.startsWith("K ") -> kill(cmd.substring(2))
        else -> "E|unknown command"
    }

    private fun snapshot(): String {
        var total = 0L
        var idle = 0L
        var ncpu = 0
        var btime = 0L
        File("/proc/stat").forEachLine { line ->
            when {
                line.startsWith("cpu ") -> {
                    val f = line.substring(4).split(' ').filter { it.isNotEmpty() }.map { it.toLongOrNull() ?: 0L }
                    if (f.size >= 5) {
                        total = f.sum()
                        idle = f[4] + (f.getOrNull(5) ?: 0L) // idle + iowait
                    }
                }

                line.length > 3 && line.startsWith("cpu") && line[3].isDigit() -> ncpu++
                line.startsWith("btime ") -> btime = line.substring(6).trim().toLongOrNull() ?: 0L
            }
        }
        var memTotal = 0L
        var memAvail = 0L
        File("/proc/meminfo").forEachLine { line ->
            when {
                line.startsWith("MemTotal:") -> memTotal = kb(line)
                line.startsWith("MemAvailable:") -> memAvail = kb(line)
            }
        }
        val load1 = runCatching { File("/proc/loadavg").readText().trim().split(' ')[0].toDouble() }.getOrDefault(0.0)

        val pageSize = pageSize()
        // 复用线程本地缓冲：每 2s 生成 ~150KB 快照文本，免去垃圾分配（Binder 线程池并发安全）
        val sb = sbPool.get().apply { setLength(0) }
        sb.append(WireFormat.HEADER)
            .append(total).append('|').append(idle).append('|').append(ncpu).append('|')
            .append(memTotal).append('|').append(memAvail).append('|').append(load1).append('|').append(btime)
        File("/proc").listFiles { f -> f.isDirectory && f.name.length <= 7 && f.name.all(Char::isDigit) }
            ?.forEach { dir ->
                val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach
                val st = parseProcStat(stat) ?: return@forEach
                val uid = runCatching { Files.getAttribute(dir.toPath(), "unix:uid") as? Int }.getOrNull() ?: -1
                val gid = runCatching { Files.getAttribute(dir.toPath(), "unix:gid") as? Int }.getOrNull() ?: -1
                val cmdline = runCatching {
                    File(dir, "cmdline").readBytes().toString(Charsets.UTF_8).substringBefore('\u0000')
                }.getOrDefault("")
                sb.append('\n').append(WireFormat.PROC)
                    .append(dir.name).append('|').append(st.ppid).append('|').append(uid).append('|').append(gid)
                    .append('|').append(st.threads).append('|').append(st.state)
                    .append('|').append(st.utime).append('|').append(st.stime)
                    .append('|').append(st.rssPages * pageSize).append('|').append(st.starttime)
                    .append('|').append(sanitize(st.comm)).append('|').append(sanitize(cmdline))
            }
        return sb.toString()
    }

    private fun cat(path: String): String {
        val text = File(path).readText()
        return text.take(512_000).replace('\u0000', ' ')
    }

    private fun kill(arg: String): String {
        val f = arg.split(' ')
        val sig = f.getOrNull(0)?.toIntOrNull() ?: return "E|bad sig"
        val pid = f.getOrNull(1)?.toIntOrNull() ?: return "E|bad pid"
        return try {
            Os.kill(pid, sig)
            "OK"
        } catch (e: Exception) {
            "E|kill: ${e.message}"
        }
    }

    private fun kb(line: String): Long =
        line.substringAfter(':').trim().removeSuffix("kB").trim().toLongOrNull() ?: 0L

    private fun pageSize(): Long = try {
        Os.sysconf(OsConstants._SC_PAGESIZE).takeIf { it > 0 } ?: 4096L
    } catch (t: Throwable) {
        4096L // sysconf 需 API 33；Android 内核页大小兜底 4KB
    }

    companion object {
        const val RPC_TX = IBinder.FIRST_CALL_TRANSACTION
        const val DESTROY_TX = 16777115
        private val sbPool = ThreadLocal.withInitial { StringBuilder(192 * 1024) }

        /** comm/cmdline 可能含分隔符与控制字符，统一消毒 */
        private fun sanitize(s: String): String =
            s.map { if (it == '|' || it == '\n' || it == '\r' || it.code < 32) '?' else it }.joinToString("")
    }
}
