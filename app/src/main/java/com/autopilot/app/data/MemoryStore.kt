package com.autopilot.app.data

import android.content.Context
import android.os.Environment
import java.io.File

object MemoryStore {

    val FILE_NAMES = listOf(
        "01_用户性格", "02_重要事件", "03_偏好与底线", "04_项目架构",
        "05_人际关系", "06_工作与学习", "07_生活与健康", "08_兴趣与创作"
    )

    private const val MAX_ITEMS = 30

    private fun dir(ctx: Context): File =
        File(ctx.filesDir, "memory").apply { if (!exists()) mkdirs() }

    private fun file(ctx: Context, name: String): File? {
        val n = name.trim().removeSuffix(".md")
        if (n !in FILE_NAMES) return null
        return File(dir(ctx), "$n.md")
    }

    fun isValidName(name: String): Boolean =
        name.trim().removeSuffix(".md") in FILE_NAMES

    fun list(ctx: Context): List<String> = FILE_NAMES.map { "$it.md" }

    private const val BACKUP_DIR = "魔记忆备份"
    private const val BACKUP_FILE = "memory_backup.json"

    fun backupPath(ctx: Context): File =
        File(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), BACKUP_DIR), BACKUP_FILE)

    fun lastBackupTime(ctx: Context): Long = backupPath(ctx).let { if (it.exists()) it.lastModified() else 0L }

    fun backupNow(ctx: Context): Boolean {
        return try {
            val root = org.json.JSONObject()
            root.put("app", "AutoPilot")
            root.put("version", 1)
            root.put("exported_at", System.currentTimeMillis())
            val files = org.json.JSONObject()
            for (name in FILE_NAMES) files.put(name, read(ctx, name) ?: "")
            root.put("files", files)
            val tf = tempFile(ctx)
            if (tf.exists()) root.put("temp_memo", tf.readText())
            val f = backupPath(ctx)
            f.parentFile?.mkdirs()
            f.writeText(root.toString(2))
            true
        } catch (_: Exception) { false }
    }

    fun restoreIfNeeded(ctx: Context): String? {
        return try {
            val f = backupPath(ctx)
            if (!f.exists()) return null
            if (FILE_NAMES.any { (read(ctx, it) ?: "").isNotBlank() }) return null
            val root = org.json.JSONObject(f.readText())
            val files = root.optJSONObject("files") ?: return null
            var restored = 0
            for (name in FILE_NAMES) {
                val content = files.optString(name, "")
                if (content.isNotBlank()) {
                    file(ctx, name)?.writeText(content.trim() + "\n")
                    restored++
                }
            }
            val temp = root.optString("temp_memo", "")
            if (temp.isNotBlank()) tempFile(ctx).writeText(temp)
            if (restored > 0) "已从 ${f.absolutePath} 恢复 $restored 个记忆文件" else null
        } catch (_: Exception) { null }
    }

    fun read(ctx: Context, name: String): String? {
        val f = file(ctx, name) ?: return null
        return if (f.exists()) f.readText() else ""
    }

    fun digest(ctx: Context): String = FILE_NAMES.joinToString("\n") { name ->
        val f = file(ctx, name)
        val head = try {
            f?.readText()?.trim()?.lines()?.filter { it.isNotBlank() }?.take(2)
                ?.joinToString(" ") { it.removePrefix("- ").trim() } ?: ""
        } catch (_: Exception) { "" }
        "- $name.md：${if (head.isBlank()) "（空）" else head.take(60)}"
    }

    fun write(ctx: Context, name: String, content: String): Boolean {
        val f = file(ctx, name) ?: return false
        f.writeText(content.trim() + if (content.trim().isNotBlank()) "\n" else "")
        backupNow(ctx)
        return true
    }

    fun reset(ctx: Context, name: String): Boolean {
        val f = file(ctx, name) ?: return false
        f.writeText("")
        backupNow(ctx)
        return true
    }

    fun add(ctx: Context, name: String, item: String, remove: String = ""): Pair<Boolean, String> {
        val f = file(ctx, name)
            ?: return false to "文件名不合法，仅允许：${FILE_NAMES.joinToString(" / ")}"
        val itemTrim = item.trim().removePrefix("- ").trim()
        if (itemTrim.isBlank()) return false to "记忆内容为空"

        val lines = readLines(f)
        if (lines.any { it.removePrefix("- ").trim() == itemTrim }) {
            backupNow(ctx)
            return true to "该记忆已存在，未重复写入（${name}.md 共 ${lines.size} 条）"
        }

        if (lines.size >= MAX_ITEMS) {
            val rm = remove.trim().removePrefix("- ").trim()
            if (rm.isBlank()) {
                return false to "已达 $MAX_ITEMS 条上限，请先判断哪条最不重要并删除后再写入。当前记忆：\n" + numbered(lines)
            }
            val idx = lines.indexOfFirst { it.removePrefix("- ").trim() == rm }
            if (idx < 0) {
                return false to "未找到要删除的记忆「$rm」。当前记忆：\n" + numbered(lines)
            }
            lines.removeAt(idx)
            lines.add("- $itemTrim")
            f.writeText(lines.joinToString("\n") + "\n")
            backupNow(ctx)
            return true to "已删除旧记忆并写入新记忆（${name}.md 共 ${lines.size} 条）"
        }

        lines.add("- $itemTrim")
        f.writeText(lines.joinToString("\n") + "\n")
        backupNow(ctx)
        return true to "已写入「${name}.md」（共 ${lines.size} 条）"
    }

    fun delete(ctx: Context, name: String, recordId: String = ""): Pair<Boolean, String> {
        val f = file(ctx, name)
            ?: return false to "文件名不合法，仅允许：${FILE_NAMES.joinToString(" / ")}"
        val lines = readLines(f)
        if (lines.isEmpty()) return true to "「$name」本来就是空的"
        val rid = recordId.trim().removePrefix("- ").trim()
        if (rid.isBlank()) {
            f.writeText("")
            backupNow(ctx)
            return true to "已清空「$name」整个文件"
        }

        rid.toIntOrNull()?.let { n ->
            if (n in 1..lines.size) {
                val removed = lines.removeAt(n - 1)
                f.writeText(lines.joinToString("\n") + "\n")
                backupNow(ctx)
                return true to "已删除第 $n 条：${removed.removePrefix("- ").trim()}（剩余 ${lines.size} 条）"
            }
            return false to "序号 $n 超出范围（共 ${lines.size} 条）。当前记忆：\n" + numbered(lines)
        }

        val idx = lines.indexOfFirst { it.removePrefix("- ").trim() == rid }
        if (idx < 0) return false to "未找到要删除的记忆「$rid」。当前记忆：\n" + numbered(lines)
        lines.removeAt(idx)
        f.writeText(lines.joinToString("\n") + "\n")
        backupNow(ctx)
        return true to "已删除记忆：$rid（剩余 ${lines.size} 条）"
    }

    private fun readLines(f: File): MutableList<String> {
        if (!f.exists()) return mutableListOf()
        return try {
            f.readText().lines().map { it.trim() }.filter { it.isNotBlank() }.toMutableList()
        } catch (_: Exception) { mutableListOf() }
    }

    private fun numbered(lines: List<String>): String =
        lines.withIndex().joinToString("\n") { (i, l) -> "${i + 1}. ${l.removePrefix("- ").trim()}" }

    private const val TEMP_TTL_MS = 7L * 24 * 3600 * 1000
    private const val TEMP_FILE = "temp_memo.json"

    private fun tempFile(ctx: Context): File = File(dir(ctx), TEMP_FILE)

    private fun tempLoad(ctx: Context): org.json.JSONArray {
        val f = tempFile(ctx)
        if (!f.exists()) return org.json.JSONArray()
        return try { org.json.JSONArray(f.readText()) } catch (_: Exception) { org.json.JSONArray() }
    }

    private fun tempFresh(ctx: Context, now: Long = System.currentTimeMillis()): org.json.JSONArray {
        val arr = tempLoad(ctx)
        val out = org.json.JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (now - o.optLong("ts", 0) < TEMP_TTL_MS) out.put(o)
        }
        return out
    }

    private fun tempSaveAll(ctx: Context, arr: org.json.JSONArray) {
        tempFile(ctx).writeText(arr.toString())
    }

    fun tempAdd(ctx: Context, content: String): String {
        val c = content.trim()
        if (c.isBlank()) return "临时记忆内容为空"
        var arr = tempFresh(ctx)
        val now = System.currentTimeMillis()
        arr.put(org.json.JSONObject().put("ts", now).put("content", c))

        while (arr.length() > 100) {
            val out = org.json.JSONArray()
            for (i in 1 until arr.length()) out.put(arr.get(i))
            arr = out
        }
        tempSaveAll(ctx, arr)
        backupNow(ctx)
        return "已保存临时记忆（备忘，7 天后自动删除；当前共 ${arr.length()} 条）。"
    }

    fun tempList(ctx: Context): String {
        val arr = tempFresh(ctx)
        if (arr.length() == 0) return "（暂无临时记忆）"
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(java.util.Date(o.optLong("ts", 0)))
            sb.append("\n").append(i + 1).append(". [").append(time).append("] ")
                .append(o.optString("content"))
        }
        return "临时记忆（7 天内有效）：" + sb.toString()
    }

    fun tempDelete(ctx: Context, index: String = ""): String {
        val idx = index.trim().toIntOrNull()
        if (idx == null || idx < 1) {
            tempSaveAll(ctx, org.json.JSONArray())
            return "已清空全部临时记忆"
        }
        val arr = tempFresh(ctx)
        if (idx > arr.length()) return "序号 $idx 超出范围（共 ${arr.length()} 条）"
        val out = org.json.JSONArray()
        for (i in 0 until arr.length()) if (i != idx - 1) out.put(arr.get(i))
        tempSaveAll(ctx, out)
        backupNow(ctx)
        return "已删除第 $idx 条临时记忆（剩余 ${out.length()} 条）"
    }
}
