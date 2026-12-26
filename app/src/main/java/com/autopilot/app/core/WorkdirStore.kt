package com.autopilot.app.core

import android.content.Context
import com.autopilot.app.data.ToolResult
import java.io.File

/** 默认工作目录：文件工具和 Termux 未显式指定目录时共用；未设置时各自使用默认值。 */
object WorkdirStore {
    private const val PREFS = "autopilot_store"
    private const val KEY = "fs_workdir"
    const val DEFAULT_FILE_DIR = "/sdcard"
    const val DEFAULT_TERMUX_DIR = "/data/data/com.termux/files/home"

    fun get(ctx: Context): String? {
        val v = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)?.trim()
        return v?.takeIf { it.isNotEmpty() }
    }

    fun set(ctx: Context, path: String) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, path.trim()).apply()
    }

    fun clear(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
    }

    fun fileDefault(ctx: Context): String = get(ctx) ?: DEFAULT_FILE_DIR
    fun termuxDefault(ctx: Context): String = get(ctx) ?: DEFAULT_TERMUX_DIR

    fun dirExists(path: String): Boolean {
        try {
            if (File(path).isDirectory) return true
        } catch (_: Exception) {}
        return try {
            if (ShizukuManager.isReady()) {
                val q = "'" + path.replace("'", "'\\''") + "'"
                val r = ShizukuManager.exec("[ -d $q ] && echo __DIR_OK__", 8)
                r.ok && r.out.trim() == "__DIR_OK__"
            } else false
        } catch (_: Exception) { false }
    }
}