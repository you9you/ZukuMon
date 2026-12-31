package com.github.you9you.zukumon.proc

import android.content.pm.PackageManager
import java.util.concurrent.ConcurrentHashMap

/** uid/包名 → 应用标签/图标映射，全负缓存，线程安全 */
object AppNames {

    data class Entry(val pkg: String, val label: String)

    private val byUid = ConcurrentHashMap<Int, Entry>()
    private val existsByPkg = ConcurrentHashMap<String, Boolean>()
    private val labelByPkg = ConcurrentHashMap<String, String>()

    /** CHM 禁 null 值：查不到包时用哨兵做负缓存（Android 17 上有 uid≥10000 但无包的进程） */
    private val NONE = Entry("", "")

    /** App 进程：普通应用 uid，或进程名本体是已安装包（systemui 等系统 uid 应用） */
    fun isAppProcess(pm: PackageManager, p: ProcInfo): Boolean =
        p.isAppUid || pkgByBaseName(pm, p.baseName) != null

    /** uid 优先，未命中按进程名查已安装包 */
    fun pkgFor(pm: PackageManager, uid: Int, nameBase: String): String? =
        entry(pm, uid, nameBase)?.pkg ?: pkgByBaseName(pm, nameBase)

    fun labelFor(pm: PackageManager, uid: Int, nameBase: String): String? {
        entry(pm, uid, nameBase)?.label?.let { return it }
        val pkg = pkgByBaseName(pm, nameBase) ?: return null
        return labelOfPkg(pm, pkg)
    }

    /** 进程名本体（已去 :子进程 后缀）是否已安装包 */
    fun pkgByBaseName(pm: PackageManager, name: String): String? {
        if (!name.contains('.')) return null
        existsByPkg[name]?.let { return if (it) name else null }
        val exists = runCatching { pm.getPackageInfo(name, 0); true }.getOrDefault(false)
        existsByPkg[name] = exists
        return if (exists) name else null
    }

    private fun labelOfPkg(pm: PackageManager, pkg: String): String {
        labelByPkg[pkg]?.let { return it }
        val label = runCatching {
            pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
        }.getOrNull() ?: pkg // 解析失败回退包名，绝不 put null
        labelByPkg[pkg] = label
        return label
    }

    private fun entry(pm: PackageManager, uid: Int, nameBase: String): Entry? {
        if (uid < 10000) return null
        byUid[uid]?.let { return if (it === NONE) null else it }
        val entry = runCatching {
            val pkgs = pm.getPackagesForUid(uid)?.toList() ?: return@runCatching null
            // 进程名通常是包名本体或 包名:子进程 后缀
            val pkg = pkgs.firstOrNull { it == nameBase }
                ?: pkgs.firstOrNull { nameBase.startsWith("$it:") }
                ?: pkgs.firstOrNull()
                ?: return@runCatching null
            Entry(pkg, labelOfPkg(pm, pkg))
        }.getOrNull()
        byUid[uid] = entry ?: NONE // 负缓存走哨兵，CHM 不接受 null
        return entry
    }
}

/** uid 展示：应用 uid 格式化为 u0_a123，其余显示数字 */
fun formatUid(uid: Int): String =
    if (uid >= 10000) "u${uid / 100000}_a${uid % 100000}" else uid.toString()
