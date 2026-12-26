package com.autopilot.app.core

import android.content.Context
import android.util.Base64
import java.io.File

/** 本地技能包（Markdown 指令包）读取：支持按名称或路径加载，供 skill.load 工具按需注入上下文。 */
object SkillPackManager {
    private const val MAX_BYTES = 96 * 1024
    private val EXTS = setOf("md", "markdown", "txt")

    data class Pack(val name: String, val path: String, val content: String, val truncated: Boolean)

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun skillDirs(ctx: Context): List<File> = listOf(
        File("/sdcard/MOLING/skills"),
        File(ctx.applicationContext.filesDir, "skills"),
        File(ctx.applicationContext.getExternalFilesDir(null), "skills")
    ).distinctBy { it.absolutePath }

    fun ensureDirs(ctx: Context) {
        for (d in skillDirs(ctx)) {
            try { d.mkdirs() } catch (_: Exception) {}
        }
        try {
            if (ShizukuManager.isReady()) {
                ShizukuManager.exec("mkdir -p /sdcard/MOLING/skills", 8)
            }
        } catch (_: Exception) {}
    }

    private fun shUsable(): Boolean = try { ShizukuManager.isReady() } catch (_: Exception) { false }

    private fun dirExists(d: File): Boolean {
        try { if (d.isDirectory) return true } catch (_: Exception) {}
        if (!shUsable()) return false
        return try {
            val r = ShizukuManager.exec("ls -1a ${q(d.absolutePath)} 2>/dev/null", 8)
            r.ok && r.out.isNotEmpty()
        } catch (_: Exception) { false }
    }

    private fun listDir(d: File): List<File> {
        try {
            if (d.isDirectory) {
                val direct = d.listFiles()?.toList() ?: emptyList()
                if (direct.isNotEmpty()) return direct
            }
        } catch (_: Exception) {}
        if (!shUsable()) return emptyList()
        return try {
            val r = ShizukuManager.exec("ls -1a ${q(d.absolutePath)} 2>/dev/null", 10)
            if (!r.ok) emptyList() else r.out.lineSequence()
                .map { it.trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }
                .map { File(d, it) }.toList()
        } catch (_: Exception) { emptyList() }
    }

    private fun isPackFile(f: File): Boolean =
        f.name.substringAfterLast('.', "").lowercase() in EXTS

    fun list(ctx: Context): List<File> {
        ensureDirs(ctx)
        val out = LinkedHashMap<String, File>() // 按文件名去重，靠前目录优先
        for (d in skillDirs(ctx)) {
            if (!dirExists(d)) continue
            for (f in listDir(d)) {
                try {
                    if (isPackFile(f)) {
                        out.putIfAbsent(f.name.lowercase(), f)
                    } else {
                        val sub = File(f, "SKILL.md")
                        if (sub.exists() || fileLike(sub)) {
                            out.putIfAbsent((f.name + ".md").lowercase(), sub)
                        }
                    }
                } catch (_: Exception) {}
            }
        }
        return out.values.sortedBy { it.absolutePath }
    }

    private fun fileLike(f: File): Boolean {
        if (!shUsable()) return false
        return try {
            val r = ShizukuManager.exec("[ -f ${q(f.absolutePath)} ] && echo __OK__", 6)
            r.ok && r.out.trim() == "__OK__"
        } catch (_: Exception) { false }
    }

    private fun readBytes(f: File, maxBytes: Int): ByteArray? {
        try {
            if (f.isFile && f.canRead() && f.length() <= maxBytes) return f.readBytes()
        } catch (_: Exception) {}
        if (!shUsable() || !fileLike(f)) return null
        return try {
            val r = ShizukuManager.exec("head -c $MAX_BYTES ${q(f.absolutePath)} | base64", 15)
            if (!r.ok || r.out.isBlank()) return null
            val b64 = r.out.filterNot { it.isWhitespace() }
            Base64.decode(b64, Base64.DEFAULT)
        } catch (_: Exception) { null }
    }

    private fun normalizeName(raw: String): String {
        var n = raw.trim()
        if (n.contains("..") || n.contains('/') || n.contains('\\')) return ""
        val lower = n.lowercase()
        for (ext in EXTS) if (lower.endsWith(".$ext")) { n = n.dropLast(ext.length + 1); break }
        return n.trim()
    }

    fun findByName(ctx: Context, rawName: String): File? {
        val name = normalizeName(rawName)
        if (name.isEmpty()) return null
        val packs = list(ctx)
        // 先精确匹配文件（<name>.md），再匹配目录式技能（<name>/SKILL.md）
        return packs.firstOrNull { f ->
            val base = f.name.substringBeforeLast('.').lowercase()
            val folder = f.parentFile?.name?.lowercase().orEmpty()
            base == name.lowercase() || (f.name.equals("SKILL.md", true) && folder == name.lowercase())
        }
    }

    fun load(ctx: Context, rawName: String, rawPath: String): Pair<Pack?, String> {
        val path = rawPath.trim()
        val name = rawName.trim()
        if (path.isEmpty() && name.isEmpty()) return null to "请提供 name（技能名称）或 path（.md 文件路径）"
        val f: File = if (path.isNotEmpty()) {
            File(path)
        } else {
            findByName(ctx, name) ?: run {
                val available = list(ctx).joinToString("、") { it.name }
                return null to "未找到技能「$name」。" +
                    (if (available.isBlank()) "技能目录为空，可在 /sdcard/MOLING/skills/ 放入「$name.md」。" else "可用技能：$available")
            }
        }
        val bytes = readBytes(f, MAX_BYTES) ?: return null to "技能文件不存在或不可读：${f.absolutePath}"
        if (bytes.isEmpty()) return null to "技能文件为空：${f.absolutePath}"
        val full = String(bytes, Charsets.UTF_8)
        val maxChars = 30_000
        val truncated = full.length > maxChars
        val content = if (truncated) full.substring(0, maxChars) + "\n\n…（技能内容过长，已截断至 ${maxChars} 字符）" else full
        val displayName = if (name.isNotEmpty()) normalizeName(name) else f.name.substringBeforeLast('.')
        return Pack(displayName.ifBlank { f.name }, f.absolutePath, content, truncated) to ""
    }
}