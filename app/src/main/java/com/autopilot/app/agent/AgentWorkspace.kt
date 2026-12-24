package com.autopilot.app.agent

import android.content.Context
import android.os.Environment
import com.autopilot.app.data.AgentRecord
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AgentWorkspace {

    const val AGENT_QUOTA = 100L * 1024 * 1024
    const val FILE_LIMIT = 20L * 1024 * 1024
    const val GROUP_QUOTA = 500L * 1024 * 1024

    fun root(ctx: Context): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(base, "agents").apply { mkdirs() }
    }

    fun agentDir(ctx: Context, no: Int): File = File(root(ctx), String.format(Locale.US, "%04d", no))

    fun workspaceDir(ctx: Context, no: Int): File = File(agentDir(ctx, no), "workspace")

    fun inputDir(ctx: Context, no: Int): File = File(workspaceDir(ctx, no), "input").apply { mkdirs() }
    fun outputDir(ctx: Context, no: Int): File = File(workspaceDir(ctx, no), "output").apply { mkdirs() }
    fun tempDir(ctx: Context, no: Int): File = File(workspaceDir(ctx, no), "temp").apply { mkdirs() }

    fun sharedDir(ctx: Context, groupId: String): File =
        File(root(ctx), "_shared/group_$groupId").apply { mkdirs() }

    fun ensure(ctx: Context, a: AgentRecord) {
        try {
            val d = agentDir(ctx, a.agentNo)
            inputDir(ctx, a.agentNo); outputDir(ctx, a.agentNo); tempDir(ctx, a.agentNo)
            val meta = File(d, "meta.json")
            if (!meta.exists()) meta.writeText(JSONObject().apply {
                put("agent_id", a.id); put("agent_no", a.agentNo); put("name", a.name)
                put("created_at", a.createdAt); put("session_id", a.sessionId)
            }.toString())
            cleanOldInput(ctx, a.agentNo)
            val quota = File(d, "quota.json")
            if (!quota.exists()) quota.writeText(JSONObject().apply {
                put("limit_bytes", AGENT_QUOTA); put("file_limit_bytes", FILE_LIMIT)
                put("used_bytes", 0)
            }.toString())
        } catch (_: Exception) {}
    }

    fun dirSize(f: File): Long = try {
        if (!f.exists()) 0L
        else if (f.isFile) f.length()
        else (f.listFiles() ?: emptyArray()).sumOf { dirSize(it) }
    } catch (_: Exception) { 0L }

    fun copyInto(ctx: Context, a: AgentRecord, src: File, sub: String = "input"): File {
        if (!src.exists()) throw AgentRuntime.AgentError("E_FILE_NOT_FOUND", "源文件不存在: ${src.absolutePath}")
        if (src.length() > FILE_LIMIT)
            throw AgentRuntime.AgentError("E_FILE_TOO_LARGE", "单文件 ${src.length() / 1024 / 1024}MB 超过 20MB 上限")
        val dir = if (sub == "output") outputDir(ctx, a.agentNo) else inputDir(ctx, a.agentNo)
        val used = dirSize(workspaceDir(ctx, a.agentNo))
        if (used + src.length() > AGENT_QUOTA)
            throw AgentRuntime.AgentError("E_AGENT_QUOTA", "智能体 ${a.name} 工作区已用 ${used / 1024 / 1024}MB，超过 100MB 上限")
        var dest = File(dir, src.name)
        var i = 1
        while (dest.exists()) {
            val name = src.nameWithoutExtension
            val ext = src.extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
            dest = File(dir, "$name($i)$ext")
            i++
        }
        src.copyTo(dest, overwrite = false)
        return dest
    }

    fun export(ctx: Context, a: AgentRecord, src: File): File {

        val dir = try {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "魔导出")
                .apply { mkdirs() }
        } catch (_: Exception) {
            File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "exports/魔导出").apply { mkdirs() }
        }
        if (!dir.canWrite()) {
            return exportToPrivate(ctx, a, src)
        }
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = src.nameWithoutExtension
        val ext = src.extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
        val dest = File(dir, "${String.format(Locale.US, "%04d", a.agentNo)}_${name}_$ts$ext")
        return try { src.copyTo(dest, overwrite = true); dest }
        catch (_: Exception) { exportToPrivate(ctx, a, src) }
    }

    private fun exportToPrivate(ctx: Context, a: AgentRecord, src: File): File {
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "exports/魔导出").apply { mkdirs() }
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val ext = src.extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
        val dest = File(dir, String.format(Locale.US, "%04d_", a.agentNo) + src.nameWithoutExtension + "_$ts" + ext)
        src.copyTo(dest, overwrite = true)
        return dest
    }

    fun cleanOldInput(ctx: Context, no: Int, days: Int = 7) {
        try {
            val cutoff = System.currentTimeMillis() - days * 24L * 3600_000L
            inputDir(ctx, no).listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
        } catch (_: Exception) {}
    }

    fun clearTemp(ctx: Context, no: Int) {
        try { tempDir(ctx, no).deleteRecursively(); tempDir(ctx, no) } catch (_: Exception) {}
    }
}
