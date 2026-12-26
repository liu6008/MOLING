package com.autopilot.app.core

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import com.autopilot.app.App

/**
 * Termux / MT 管理器运行状态。
 *
 * 普通应用在 Android 8+ 无法直接枚举其它进程，因此按以下顺序综合判断：
 * 1. ActivityManager 返回的进程（部分系统/旧版本仍可见）
 * 2. 无障碍服务当前窗口包名
 * 3. Shizuku 已授权时执行 pidof / ps
 * 4. 已授予“使用情况访问权限”时，用 UsageStats 最近一次前后台事件判断
 *
 * 结果短时缓存，避免每轮构造提示词时反复调用 Shizuku。
 */
object AppRuntimeStatus {
    const val TERMUX_PKG = "com.termux"
    val MT_PACKAGES = listOf("bin.mt.plus", "bin.mt.plus.canary")

    data class State(
        val installed: Boolean,
        val running: Boolean,
        val authorized: Boolean,
        val label: String,
        val packageName: String = ""
    )

    private data class Snapshot(val at: Long, val termux: State, val mt: State)

    @Volatile
    private var cache: Snapshot? = null
    private const val CACHE_MS = 1500L

    private fun appContext(): Context? = try {
        App.instance.applicationContext
    } catch (_: Throwable) {
        null
    }

    private fun snapshot(ctx: Context?): Snapshot {
        val c = (ctx?.applicationContext) ?: appContext()
        val now = SystemClock.elapsedRealtime()
        cache?.let { if (now - it.at in 0..CACHE_MS) return it }
        synchronized(this) {
            cache?.let { if (now - it.at in 0..CACHE_MS) return it }
            val termux = if (c == null) State(false, false, false, "暂未安装，无法使用")
            else detectTermux(c)
            val mt = if (c == null) State(false, false, false, "暂未安装，无法使用")
            else detectMt(c)
            val s = Snapshot(now, termux, mt)
            cache = s
            return s
        }
    }

    fun invalidate() {
        cache = null
    }

    fun termux(ctx: Context? = null): State = snapshot(ctx).termux
    fun mt(ctx: Context? = null): State = snapshot(ctx).mt

    private fun stateLabel(installed: Boolean, authorized: Boolean, running: Boolean): String = when {
        !installed -> "暂未安装，无法使用"
        !authorized -> "已安装，但没有授权"
        running -> "正在运行中，可以使用"
        else -> "已安装，暂时无法使用"
    }

    private fun detectTermux(ctx: Context): State {
        val installed = TermuxBridge.isInstalled(ctx)
        val pkg = TERMUX_PKG
        val runtime = installed && isProcessAlive(ctx, pkg)
        val authorized = installed && TermuxBridge.hasPermission(ctx)
        return State(installed, runtime, authorized, stateLabel(installed, authorized, runtime), if (installed) pkg else "")
    }

    private fun detectMt(ctx: Context): State {
        val pkg = MT_PACKAGES.firstOrNull { isInstalled(ctx, it) }
        val installed = pkg != null
        val runtime = pkg != null && isProcessAlive(ctx, pkg)
        val authorized = pkg != null && mtAuthorized(ctx, pkg, runtime)
        return State(installed, runtime, authorized, stateLabel(installed, authorized, runtime), pkg ?: "")
    }

    private fun isInstalled(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Exception) {
        false
    }

    /**
     * MT 管理器没有外部调用授权协议，这里按其存储授权状态近似判断：
     * - 正在运行时视为可用；
     * - 已授予旧版读写存储权限，或已授予 MANAGE_EXTERNAL_STORAGE（Android 11+）视为有授权；
     * - 包本身没有声明任何存储权限时，不把它误判成“没有授权”。
     */
    private fun mtAuthorized(ctx: Context, pkg: String, running: Boolean): Boolean {
        if (running) return true
        return try {
            val pm = ctx.packageManager
            val write = pm.checkPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE, pkg) == PackageManager.PERMISSION_GRANTED
            val read = pm.checkPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE, pkg) == PackageManager.PERMISSION_GRANTED
            if (write || read) return true
            val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            val requested = info.requestedPermissions?.toList() ?: emptyList()
            val wantsManage = requested.contains(android.Manifest.permission.MANAGE_EXTERNAL_STORAGE)
            val wantsLegacy = requested.contains(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ||
                requested.contains(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            if (!wantsManage && !wantsLegacy) return true
            if (wantsManage) {
                try {
                    val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
                    val uid = pm.getApplicationInfo(pkg, 0).uid
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        appOps.unsafeCheckOpNoThrow("android:manage_external_storage", uid, pkg)
                    } else {
                        @Suppress("DEPRECATION")
                        appOps.checkOpNoThrow("android:manage_external_storage", uid, pkg)
                    }
                    if (mode == AppOpsManager.MODE_ALLOWED) return true
                } catch (_: Exception) {}
            }
            false
        } catch (_: Exception) {
            true
        }
    }

    private fun isProcessAlive(ctx: Context, pkg: String): Boolean {
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.runningAppProcesses?.forEach {
                if (it.processName == pkg || it.processName.startsWith("$pkg:")) return true
            }
        } catch (_: Exception) {}

        try {
            val root = AutomationService.get()?.rootInActiveWindow
            if (root?.packageName?.toString() == pkg) return true
        } catch (_: Exception) {}

        if (ShizukuManager.isReady()) {
            try {
                val r = ShizukuManager.exec("pidof $pkg", 2)
                if (r.ok && r.out.trim().isNotEmpty()) return true
            } catch (_: Exception) {}
            try {
                val psPkg = pkg.replace(".", "\\.")
                val r2 = ShizukuManager.exec("ps -A 2>/dev/null | grep -E '(^| )${psPkg}(:| |$)' | grep -v grep", 2)
                if (r2.ok && r2.out.trim().isNotEmpty()) return true
            } catch (_: Exception) {}
        }

        try {
            val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            if (usm != null) {
                val now = System.currentTimeMillis()
                val events = usm.queryEvents(now - 15 * 60 * 1000L, now)
                val e = UsageEvents.Event()
                var lastType = -1
                var lastTs = 0L
                while (events.hasNextEvent()) {
                    events.getNextEvent(e)
                    if (e.packageName == pkg) {
                        val t = e.eventType
                        if (t == UsageEvents.Event.MOVE_TO_FOREGROUND || t == UsageEvents.Event.MOVE_TO_BACKGROUND ||
                            t == UsageEvents.Event.ACTIVITY_RESUMED || t == UsageEvents.Event.ACTIVITY_PAUSED) {
                            if (e.timeStamp >= lastTs) {
                                lastTs = e.timeStamp
                                lastType = t
                            }
                        }
                    }
                }
                if (lastType == UsageEvents.Event.MOVE_TO_FOREGROUND || lastType == UsageEvents.Event.ACTIVITY_RESUMED) {
                    return true
                }
            }
        } catch (_: Exception) {}

        return false
    }

    /** 在工具目录 / 工具 Schema 的“工具名”后动态附加当前状态。 */
    fun decorateToolName(toolId: String, baseName: String, ctx: Context? = null): String {
        val suffix = when (toolId) {
            "termux.status", "termux.run", "termux.open",
            "termux.job_list", "termux.job_output", "termux.job_kill",
            "termux.session_open", "termux.session_list", "termux.session_send",
            "termux.session_read", "termux.session_signal", "termux.session_close" -> termux(ctx).label
            "mt.status", "mt.open" -> mt(ctx).label
            else -> return baseName
        }
        return "$baseName（$suffix）"
    }

    /** 当工具被按需加载时，在描述开头再强调一次当前状态。 */
    fun decorateToolDesc(toolId: String, desc: String, ctx: Context? = null): String {
        val label = when (toolId) {
            "termux.status", "termux.run", "termux.open",
            "termux.job_list", "termux.job_output", "termux.job_kill",
            "termux.session_open", "termux.session_list", "termux.session_send",
            "termux.session_read", "termux.session_signal", "termux.session_close" -> termux(ctx).label
            "mt.status", "mt.open" -> mt(ctx).label
            else -> return desc
        }
        return "【当前状态：$label】$desc"
    }

    /** 写入系统提示词的权限/运行状态行。 */
    fun promptLines(ctx: Context): List<String> {
        val t = termux(ctx)
        val m = mt(ctx)
        val termuxExtra = try {
            TermuxBridge.statusText(ctx).removePrefix("Termux：")
        } catch (_: Exception) {
            ""
        }
        return listOf(
            "Termux：${t.label}" + if (termuxExtra.isNotBlank()) "（$termuxExtra）" else "",
            "MT 管理器：${m.label}" + if (m.packageName.isNotBlank()) "（${m.packageName}）" else ""
        )
    }

    fun describe(name: String, st: State): String = buildString {
        append(name).append("：").append(st.label)
        append("\n已安装：").append(if (st.installed) "是" else "否")
        if (st.packageName.isNotBlank()) append("（").append(st.packageName).append("）")
        append("\n进程存活：").append(if (st.running) "是" else "否")
        append("\n授权：").append(
            when {
                !st.installed -> "不适用"
                st.authorized -> "已授权"
                else -> "未授权"
            }
        )
    }
}