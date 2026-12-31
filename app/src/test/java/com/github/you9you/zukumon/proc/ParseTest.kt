package com.github.you9you.zukumon.proc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ParseTest {

    @Test
    fun `parseProcStat handles comm with spaces and parens`() {
        // idx(0基): 0=state 1=ppid 11=utime 12=stime 17=threads 19=starttime 21=rss
        val line = "1234 (my (weird) proc) S 1 0 0 0 -1 0 0 0 0 0 100 20 0 0 0 0 8 0 12345 0 88 0 0"
        val st = parseProcStat(line)!!
        assertEquals("my (weird) proc", st.comm)
        assertEquals('S', st.state)
        assertEquals(1, st.ppid)
        // ')' 后：state ppid pgrp session tty ... utime(idx11) stime(idx12)
        assertEquals(100L, st.utime)
        assertEquals(20L, st.stime)
        assertEquals(8, st.threads)
        assertEquals(12345L, st.starttime)
        assertEquals(88L, st.rssPages)
    }

    @Test
    fun `parseProcStat rejects garbage`() {
        assertNull(parseProcStat("no parens here"))
        assertNull(parseProcStat("(x) S 1"))
    }

    private fun snapText(p1utime: String, p2utime: String, total: String) = """
        S|$total|100|8|16000000|8000000|1.25|1700000000
        P|1|0|0|0|1|S|100|50|4096000|10|init|/init
        P|100|1|10123|10123|42|S|$p1utime|10|81920000|20|com.foo.app|com.foo.app
        P|200|1|10456|10456|8|S|$p2utime|5|2048000|30|webview|com.bar:webview
    """.trimIndent()

    @Test
    fun `parseSnapshot parses header and procs`() {
        val raw = parseSnapshot(snapText("500", "7", "20000"))!!
        assertEquals(8, raw.ncpu)
        assertEquals(1700000000L, raw.bootTimeSec)
        assertEquals(3, raw.procs.size)
        val app = raw.procs[1]
        assertEquals(100, app.pid)
        assertEquals(10123, app.uid)
        assertEquals(81920000L, app.rssBytes)
        assertEquals("com.foo.app", app.cmdline)
    }

    @Test
    fun `first frame has null cpu, second frame computes delta`() {
        val f1 = parseSnapshot(snapText("500", "7", "20000"))!!
        val s1 = f1.withCpuDiff(prev = null, ts = 1)
        assertNull(s1.cpuPct)
        assertNull(s1.procs[1].cpuPct)

        // 间隔内 total 增量 1000 jiffies；p100 utime +100 → 100/1000*8*100 = 80%
        val f2 = parseSnapshot(snapText("600", "27", "21000"))!!
        val s2 = f2.withCpuDiff(prev = f1, ts = 2)
        assertEquals(100.0, s2.cpuPct!!, 0.001)
        assertEquals(80.0, s2.procs[1].cpuPct!!, 0.001)
        assertEquals(16.0, s2.procs[2].cpuPct!!, 0.001)
    }

    @Test
    fun `new process gets null cpu and vanished one dropped`() {
        val f1 = parseSnapshot(snapText("500", "7", "20000"))!!
        val f2 = parseSnapshot("""
            S|21000|100|8|16000000|8000000|1.25|1700000000
            P|1|0|0|0|1|S|100|50|4096000|10|init|/init
            P|100|1|10123|10123|42|S|600|10|81920000|20|com.foo.app|com.foo.app
        """.trimIndent())!!
        val s2 = f2.withCpuDiff(prev = f1, ts = 2)
        assertEquals(2, s2.procs.size)
        assertEquals(80.0, s2.procs[1].cpuPct!!, 0.001)
    }

    @Test
    fun `parseSmapsRollup sums Pss and Rss`() {
        val text = """
            Rss:               1200 kB
            Pss:                800 kB
            Pss_Anon:           300 kB
            Pss_File:           500 kB
            Rss_Anon:           400 kB
        """.trimIndent()
        val (pss, rss) = parseSmapsRollup(text)
        assertEquals(800 * 1024L, pss)
        assertEquals(1200 * 1024L, rss)
    }

    @Test
    fun `parseSnapshot returns null without header`() {
        assertNull(parseSnapshot("P|1|0|0|0|1|S|1|1|1|1|a|b"))
        assertNotNull(parseSnapshot("S|1|1|1|1|1|1.0|0"))
    }
}
