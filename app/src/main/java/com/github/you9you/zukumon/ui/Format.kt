package com.github.you9you.zukumon.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun fmtPct(v: Double?): String =
    if (v == null) "--" else String.format(Locale.US, "%.1f%%", v)

fun fmtBytes(b: Long): String = when {
    b < 0 -> "--"
    b >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", b / 1073741824.0)
    b >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
    else -> "${b / 1024} KB"
}

/** kB → 人类可读 */
fun fmtKb(kb: Long): String = fmtBytes(kb * 1024)

private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

fun fmtClock(ts: Long): String = timeFmt.format(Date(ts))

fun fmtEpoch(sec: Long): String =
    SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(sec * 1000))
