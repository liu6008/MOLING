package com.autopilot.app.tools

import android.content.Context
import android.util.Base64
import com.autopilot.app.core.ScheduleManager
import com.autopilot.app.core.ShizukuManager
import com.autopilot.app.core.WorkdirStore
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * P0 工具（借鉴 DSH 能力，按手机端重做）：
 * file.edit / file.glob / file.grep / web.fetch / todo.write / schedule.create,list,view,update
 */
object P0Tools {

    private const val MAX_EDIT_BYTES = 1024 * 1024
    private const val MAX_GREP_FILE_BYTES = 2 * 1024 * 1024
    private const val MAX_FETCH_BYTES = 512 * 1024
    private const val PREFS = "autopilot_store"
    private const val KEY_TODOS = "todo_items"

    private val webClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun registerAll() {
        registerFileEdit()
        registerFileGlob()
        registerFileGrep()
        registerWebFetch()
        registerTodoWrite()
        registerScheduleTools()
    }

    // ---------------- 通用小工具 ----------------

    private fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun optBool(p: JSONObject, key: String, def: Boolean): Boolean {
        if (!p.has(key) || p.isNull(key)) return def
        return when (val v = p.opt(key)) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            else -> when (v?.toString()?.trim()?.lowercase()) {
                "true", "1", "yes", "y", "on" -> true
                "false", "0", "no", "n", "off" -> false
                else -> def
            }
        }
    }

    private fun optIntStrict(p: JSONObject, key: String): Int? {
        if (!p.has(key) || p.isNull(key)) return null
        val raw = p.opt(key)?.toString()?.trim() ?: return null
        if (raw.isEmpty()) return null
        return raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt()
    }

    private fun shReady(): Boolean = try { ShizukuManager.isReady() } catch (_: Exception) { false }

    private fun shOut(cmd: String, timeoutSec: Long = 20): String {
        if (!shReady()) return ""
        return try {
            val r = ShizukuManager.exec(cmd, timeoutSec)
            if (r.ok) r.out else ""
        } catch (_: Exception) { "" }
    }

    private fun shellFileExists(path: String): Boolean {
        if (!shReady()) return false
        return shOut("[ -f ${q(path)} ] && echo __MOLING_FILE_OK__") == "__MOLING_FILE_OK__"
    }

    private fun readFileBytes(path: String, maxBytes: Long): ByteArray? {
        val f = File(path)
        try {
            if (f.exists() && f.isFile && f.canRead() && f.length() <= maxBytes) {
                return f.readBytes()
            }
        } catch (_: Exception) {}
        if (!shellFileExists(path)) return null
        val b64 = shOut("base64 < ${q(path)}", 20).filterNot { it.isWhitespace() }
        if (b64.isEmpty()) return null
        return try { Base64.decode(b64, Base64.DEFAULT) } catch (_: Exception) { null }
    }

    private fun writeFileBytes(path: String, bytes: ByteArray): Boolean {
        val f = File(path)
        try {
            f.parentFile?.mkdirs()
            FileOutputStream(f).use { it.write(bytes) }
            if (f.exists() && f.length() == bytes.size.toLong()) return true
        } catch (_: Exception) {}
        if (!shReady()) return false
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        if (b64.length > 480_000) return false
        val parent = f.parentFile?.absolutePath ?: "/"
        shOut("mkdir -p ${q(parent)} && echo ${q(b64)} | base64 -d > ${q(path)}", 30)
        return try {
            f.exists() || shOut("[ -f ${q(path)} ] && echo __MOLING_FILE_OK__") == "__MOLING_FILE_OK__"
        } catch (_: Exception) { false }
    }

    private fun isSymlink(f: File): Boolean = try {
        Files.isSymbolicLink(f.toPath())
    } catch (_: Exception) { false }

    /** 列出 base 下最多 maxDepth 层的文件；直读失败时回退 Shizuku find。 */
    private fun collectFiles(base: String, maxDepth: Int, hardLimit: Int): Pair<List<String>, Boolean> {
        val baseFile = File(base)
        val out = LinkedHashSet<String>()
        var directAccessible = false
        try {
            if (baseFile.exists() && baseFile.isFile) return listOf(baseFile.absolutePath) to true
            if (baseFile.exists() && baseFile.isDirectory && baseFile.canRead() && baseFile.listFiles() != null) {
                directAccessible = true
                val visited = HashSet<String>()
                fun walk(dir: File, depth: Int) {
                    if (out.size >= hardLimit || depth >= maxDepth) return
                    val canonical = try { dir.canonicalPath } catch (_: Exception) { dir.absolutePath }
                    if (!visited.add(canonical)) return
                    val children = try { dir.listFiles() } catch (_: Exception) { null } ?: return
                    for (c in children.sortedBy { it.name }) {
                        if (out.size >= hardLimit) break
                        if (isSymlink(c)) continue
                        if (c.isDirectory) walk(c, depth + 1)
                        else if (c.isFile) out.add(c.absolutePath)
                    }
                }
                walk(baseFile, 0)
            }
        } catch (_: Exception) {}
        if (!directAccessible && shReady()) {
            val depth = maxDepth.coerceIn(1, 16)
            val text = shOut(
                "find ${q(base)} -maxdepth $depth -type f 2>/dev/null | head -n $hardLimit",
                30
            )
            for (line in text.lines()) {
                val s = line.trim()
                if (s.startsWith("/")) out.add(s)
                if (out.size >= hardLimit) break
            }
            return out.toList() to true
        }
        return out.toList() to directAccessible
    }

    private fun globToRegex(pattern: String): Regex {
        val p = pattern.replace('\\', '/').trim().removePrefix("./").removePrefix("/")
        val sb = StringBuilder("^")
        var i = 0
        while (i < p.length) {
            val c = p[i]
            when (c) {
                '*' -> {
                    if (i + 1 < p.length && p[i + 1] == '*') {
                        i++
                        if (i + 1 < p.length && p[i + 1] == '/') {
                            i++
                            sb.append("(?:.*/)?")
                        } else {
                            sb.append(".*")
                        }
                    } else {
                        sb.append("[^/]*")
                    }
                }
                '?' -> sb.append("[^/]")
                '[' -> {
                    val end = p.indexOf(']', i + 1)
                    if (end > i) {
                        var cls = p.substring(i + 1, end)
                        if (cls.startsWith("!")) cls = "^" + cls.substring(1)
                        sb.append('[').append(cls).append(']')
                        i = end
                    } else {
                        sb.append("\\[")
                    }
                }
                in "\\.^$|+(){}".toCharArray() -> sb.append('\\').append(c)
                else -> sb.append(c)
            }
            i++
        }
        sb.append("$")
        return Regex(sb.toString(), setOf(RegexOption.IGNORE_CASE))
    }

    private fun relPath(base: String, path: String): String {
        val b = base.replace('\\', '/').trimEnd('/')
        val p = path.replace('\\', '/')
        return if (p.startsWith("$b/")) p.substring(b.length + 1) else File(path).name
    }

    private fun matchesGlob(pattern: String, base: String, path: String): Boolean {
        val normalized = pattern.replace('\\', '/').trim().removePrefix("./").removePrefix("/")
        val rel = relPath(base, path)
        val target = if (normalized.contains('/')) rel else rel.substringAfterLast('/')
        return globToRegex(normalized).matches(target)
    }

    // ---------------- 1. file.edit ----------------

    private fun registerFileEdit() {
        ToolRegistry.register(object : Tool {
            override val id = "file.edit"
            override val name = "文件局部编辑"
            override val category = "文件操作"
            override val desc = "按字面量替换文件中的文本片段，不必整文件重写。old_string 必须唯一匹配（多处匹配时设 replace_all=true）；参数按原文处理，不做 $ 变量替换。"
            override val params = listOf(
                ToolParam("path", "文件路径", ParamType.TEXT, "", required = true),
                ToolParam("old_string", "原文本", ParamType.TEXTAREA, "要被替换的原文，必须精确匹配", required = true),
                ToolParam("new_string", "新文本", ParamType.TEXTAREA, "替换后的内容，可为空", required = true),
                ToolParam("replace_all", "替换全部", ParamType.BOOLEAN, "false", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val path = ctx.substitute(p.optStr("path")).trim()
                    if (path.isEmpty()) return@withContext ToolResult.fail("E_INVALID_ARGS：path 不能为空")
                    val oldText = p.optStr("old_string")
                    val newText = p.optStr("new_string")
                    val replaceAll = optBool(p, "replace_all", false)
                    if (oldText.isEmpty()) return@withContext ToolResult.fail("E_INVALID_ARGS：old_string 不能为空")
                    val f = File(path)
                    if (f.exists() && f.isFile && f.length() > MAX_EDIT_BYTES) {
                        return@withContext ToolResult.fail("文件超过 1MB，file.edit 只处理不超过 1MB 的文本文件")
                    }
                    val bytes = readFileBytes(path, MAX_EDIT_BYTES.toLong())
                        ?: return@withContext ToolResult.fail("文件不存在或无法读取（已尝试 Shizuku 补读）")
                    if (bytes.size > MAX_EDIT_BYTES) return@withContext ToolResult.fail("文件超过 1MB，无法用 file.edit 编辑")
                    val text = String(bytes, Charsets.UTF_8)
                    val count = countOccurrences(text, oldText)
                    if (count == 0) {
                        return@withContext ToolResult.fail("old_string 未找到；请确认文本与换行完全一致（参数不做变量替换）")
                    }
                    if (count > 1 && !replaceAll) {
                        return@withContext ToolResult.fail("old_string 匹配到 $count 处；请补充上下文使其唯一，或设 replace_all=true")
                    }
                    val replaced = if (replaceAll) text.replace(oldText, newText) else text.replaceFirst(oldText, newText)
                    val outBytes = replaced.toByteArray(Charsets.UTF_8)
                    if (outBytes.size > MAX_EDIT_BYTES) return@withContext ToolResult.fail("编辑后文件超过 1MB，已拒绝写入")
                    if (!writeFileBytes(path, outBytes)) {
                        return@withContext ToolResult.fail("写入失败；请确认文件可写，或授权所有文件访问权限/Shizuku")
                    }
                    ToolResult.ok(
                        "已编辑 ${File(path).absolutePath}：替换 ${if (replaceAll) count else 1} 处，当前 ${outBytes.size} 字节",
                        mapOf("file_path" to File(path).absolutePath, "replacements" to (if (replaceAll) count else 1).toString())
                    )
                } catch (e: Exception) {
                    ToolResult.fail("编辑失败：${e.message}")
                }
            }
        })
    }

    private fun countOccurrences(text: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var from = 0
        while (true) {
            val idx = text.indexOf(needle, from)
            if (idx < 0) break
            count++
            from = idx + needle.length
        }
        return count
    }

    // ---------------- 2. file.glob ----------------

    private fun registerFileGlob() {
        ToolRegistry.register(object : Tool {
            override val id = "file.glob"
            override val name = "文件模式匹配"
            override val category = "文件操作"
            override val desc = "按通配符查找文件（支持 *、**、?、[abc]）。pattern 含 / 时匹配相对 dir 的路径，不含 / 时匹配文件名；默认取 fs.workdir 设置的目录，未设置时为 /sdcard。"
            override val params = listOf(
                ToolParam("pattern", "匹配模式", ParamType.TEXT, "例如 **/*.kt 或 *.log", required = true),
                ToolParam("dir", "搜索目录", ParamType.TEXT, "留空=fs.workdir 或 /sdcard"),
                ToolParam("max_depth", "最大深度", ParamType.NUMBER, "默认 8"),
                ToolParam("max_results", "最大结果数", ParamType.NUMBER, "默认 100，最多 500")
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val pattern = ctx.substitute(p.optStr("pattern")).trim()
                    if (pattern.isEmpty()) return@withContext ToolResult.fail("E_INVALID_ARGS：pattern 不能为空")
                    val dir = ctx.substitute(p.optStr("dir")).trim().ifBlank { WorkdirStore.fileDefault(ctx.app) }
                    val maxDepth = (optIntStrict(p, "max_depth") ?: 8).coerceIn(1, 16)
                    val maxResults = (optIntStrict(p, "max_results") ?: 100).coerceIn(1, 500)
                    val (files, accessible) = collectFiles(dir, maxDepth, 5000)
                    if (!accessible) {
                        return@withContext ToolResult.fail("目录不存在或无权访问：$dir（可授权所有文件访问权限或 Shizuku）")
                    }
                    val hits = files.filter { matchesGlob(pattern, dir, it) }.sorted().take(maxResults)
                    if (hits.isEmpty()) return@withContext ToolResult.ok("未找到匹配文件（已扫描 ${files.size} 个文件）")
                    val sb = StringBuilder()
                    for (h in hits) sb.append(h).append('\n')
                    if (files.size >= 5000) sb.append("（扫描达到 5000 个文件上限，结果可能不完整）")
                    ToolResult.ok(
                        sb.toString().trim(),
                        mapOf("count" to hits.size.toString(), "scan_count" to files.size.toString())
                    )
                } catch (e: Exception) {
                    ToolResult.fail("匹配失败：${e.message}")
                }
            }
        })
    }

    // ---------------- 3. file.grep ----------------

    private fun registerFileGrep() {
        ToolRegistry.register(object : Tool {
            override val id = "file.grep"
            override val name = "文件内容搜索"
            override val category = "文件操作"
            override val desc = "用正则表达式搜索目录内文本内容，返回“文件:行号:内容片段”。支持 glob 过滤文件、ignore_case 忽略大小写；单文件超过 2MB 会跳过。"
            override val params = listOf(
                ToolParam("pattern", "正则表达式", ParamType.TEXT, "例如 TODO|FIXME", required = true),
                ToolParam("dir", "搜索目录或文件", ParamType.TEXT, "留空=fs.workdir 或 /sdcard"),
                ToolParam("glob", "文件过滤", ParamType.TEXT, "*", required = false),
                ToolParam("ignore_case", "忽略大小写", ParamType.BOOLEAN, "false", required = false),
                ToolParam("max_depth", "最大深度", ParamType.NUMBER, "默认 8"),
                ToolParam("max_results", "最大匹配数", ParamType.NUMBER, "默认 50，最多 200")
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val pattern = ctx.substitute(p.optStr("pattern"))
                    if (pattern.isEmpty()) return@withContext ToolResult.fail("E_INVALID_ARGS：pattern 不能为空")
                    val dir = ctx.substitute(p.optStr("dir")).trim().ifBlank { WorkdirStore.fileDefault(ctx.app) }
                    val glob = ctx.substitute(p.optStr("glob")).trim()
                    val ignoreCase = optBool(p, "ignore_case", false)
                    val maxDepth = (optIntStrict(p, "max_depth") ?: 8).coerceIn(1, 16)
                    val maxResults = (optIntStrict(p, "max_results") ?: 50).coerceIn(1, 200)
                    val regex = try {
                        Regex(pattern, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
                    } catch (e: Exception) {
                        return@withContext ToolResult.fail("正则表达式无效：${e.message}")
                    }
                    val (allFiles, accessible) = collectFiles(dir, maxDepth, 600)
                    if (!accessible) return@withContext ToolResult.fail("路径不存在或无权访问：$dir")
                    val files = if (glob.isNotEmpty()) allFiles.filter { matchesGlob(glob, dir, it) } else allFiles
                    val results = ArrayList<String>()
                    var scanned = 0
                    var skippedLarge = 0
                    for (path in files) {
                        if (results.size >= maxResults || scanned >= 400) break
                        scanned++
                        val bytes = readFileBytes(path, MAX_GREP_FILE_BYTES.toLong())
                        if (bytes == null) continue
                        if (bytes.size > MAX_GREP_FILE_BYTES) { skippedLarge++; continue }
                        val text = try { String(bytes, Charsets.UTF_8) } catch (_: Exception) { continue }
                        if (text.indexOf('\u0000') >= 0) continue
                        val lines = text.split('\n')
                        for ((idx, line) in lines.withIndex()) {
                            if (regex.containsMatchIn(line)) {
                                results.add("$path:${idx + 1}:${line.trim().take(300)}")
                                if (results.size >= maxResults) break
                            }
                        }
                    }
                    if (results.isEmpty()) {
                        return@withContext ToolResult.ok("未找到匹配内容（已扫描 $scanned 个文件${if (skippedLarge > 0) "，跳过 $skippedLarge 个超 2MB 文件" else ""}）")
                    }
                    val sb = StringBuilder()
                    sb.append(results.joinToString("\n"))
                    sb.append("\n（共 ${results.size} 条，扫描 $scanned 个文件")
                    if (results.size >= maxResults) sb.append("，达到上限")
                    sb.append("）")
                    ToolResult.ok(sb.toString(), mapOf("match_count" to results.size.toString(), "scan_count" to scanned.toString()))
                } catch (e: Exception) {
                    ToolResult.fail("搜索失败：${e.message}")
                }
            }
        })
    }

    // ---------------- 4. web.fetch ----------------

    private fun registerWebFetch() {
        ToolRegistry.register(object : Tool {
            override val id = "web.fetch"
            override val name = "网页正文抓取"
            override val category = "网络请求"
            override val desc = "直接通过 HTTP(S) 抓取网页并提取标题和正文，无需 API Key。适合静态网页、文章、文档；不执行 JavaScript，动态渲染页面可能抓不到正文。"
            override val params = listOf(
                ToolParam("url", "网页地址", ParamType.TEXT, "http:// 或 https:// 开头", required = true),
                ToolParam("max_chars", "最大返回字符数", ParamType.NUMBER, "默认 6000，范围 500~30000"),
                ToolParam("timeout", "超时秒数", ParamType.NUMBER, "默认 20，范围 5~60")
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    val url = ctx.substitute(p.optStr("url")).trim()
                    if (!url.startsWith("http://") && !url.startsWith("https://")) {
                        return@withContext ToolResult.fail("url 必须是 http:// 或 https:// 地址")
                    }
                    val maxChars = (optIntStrict(p, "max_chars") ?: 6000).coerceIn(500, 30000)
                    val timeoutSec = (optIntStrict(p, "timeout") ?: 20).coerceIn(5, 60)
                    val client = webClient.newBuilder()
                        .connectTimeout(minOf(timeoutSec, 15).toLong(), TimeUnit.SECONDS)
                        .readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
                        .build()
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
                        .header("Accept", "text/html,application/xhtml+xml,application/json,text/plain;q=0.9,*/*;q=0.8")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@withContext ToolResult.fail("抓取失败：HTTP ${resp.code}")
                        val body = resp.body ?: return@withContext ToolResult.fail("抓取失败：响应为空")
                        val contentType = resp.header("Content-Type").orEmpty()
                        val lowerCt = contentType.lowercase()
                        if (lowerCt.startsWith("image/") || lowerCt.startsWith("audio/") || lowerCt.startsWith("video/") || lowerCt.contains("octet-stream")) {
                            return@withContext ToolResult.fail("该地址不是文本网页（Content-Type: $contentType）")
                        }
                        val bytes = readLimited(body.byteStream(), MAX_FETCH_BYTES)
                        val charsetName = contentType.substringAfter("charset=", "").substringBefore(';').trim().trim('"')
                        val charset = try { if (charsetName.isBlank()) Charsets.UTF_8 else Charset.forName(charsetName) } catch (_: Exception) { Charsets.UTF_8 }
                        val raw = String(bytes, charset)
                        val isHtml = lowerCt.contains("html") || raw.trimStart().startsWith("<!DOCTYPE", true) || raw.trimStart().startsWith("<html", true)
                        val (title, text) = if (isHtml) htmlToText(raw) else extractPlainTitle(raw, url)
                        val output = buildString {
                            append("【").append(title.ifBlank { url }).append("】\n")
                            append("URL：").append(resp.request.url).append('\n')
                            if (raw.length >= MAX_FETCH_BYTES) append("（响应超过 512KB，已截取前 512KB）\n")
                            append('\n').append(text.ifBlank { "（未提取到正文内容）" })
                        }.trim()
                        val clipped = if (output.length > maxChars) output.take(maxChars) + "\n...(已截断，原长 ${output.length} 字符)" else output
                        ToolResult.ok(clipped, mapOf("url" to resp.request.url.toString(), "content_type" to contentType))
                    }
                } catch (e: java.net.SocketTimeoutException) {
                    ToolResult.fail("抓取超时，请检查网络或增大 timeout")
                } catch (e: java.net.UnknownHostException) {
                    ToolResult.fail("无法解析域名：${e.message}")
                } catch (e: Exception) {
                    ToolResult.fail("抓取失败：${e.message}")
                }
            }
        })
    }

    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var left = limit
        try {
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size, left))
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
        } finally {
            try { input.close() } catch (_: Exception) {}
        }
        return out.toByteArray()
    }

    private fun extractPlainTitle(raw: String, url: String): Pair<String, String> {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            return (url to trimmed)
        }
        val first = trimmed.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return (first.take(80).ifBlank { url } to raw)
    }

    private fun htmlToText(html: String): Pair<String, String> {
        val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)
            ?.let { decodeEntities(it).replace(Regex("\\s+"), " ").trim() }.orEmpty()
        var s = html
        s = s.replace(Regex("(?is)<(script|style|noscript|svg|template)[^>]*>.*?</\\1\\s*>"), " ")
        s = s.replace(Regex("(?s)<!--.*?-->"), " ")
        s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
        s = s.replace(Regex("(?i)</(p|div|li|tr|h[1-6]|section|article|header|footer|pre|blockquote|table)\\s*>"), "\n")
        s = s.replace(Regex("(?s)<[^>]+>"), " ")
        s = decodeEntities(s)
        s = s.lines().joinToString("\n") { line ->
            line.replace(Regex("[\\t\\u000B\\f\\r ]+"), " ").trim()
        }.replace(Regex("\\n{3,}"), "\n\n").trim()
        return title to s
    }

    private fun decodeEntities(s: String): String {
        var out = Regex("&#(x?[0-9a-fA-F]+);").replace(s) { m ->
            val raw = m.groupValues[1]
            val cp = try {
                if (raw.startsWith("x", true)) raw.substring(1).toInt(16) else raw.toInt(10)
            } catch (_: Exception) { -1 }
            if (cp > 0 && cp <= 0x10FFFF) String(Character.toChars(cp)) else m.value
        }
        out = out.replace("&nbsp;", " ", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&apos;", "'", ignoreCase = true)
            .replace("&amp;", "&", ignoreCase = true)
        return out
    }

    // ---------------- 5. todo.write ----------------

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun loadTodos(ctx: Context): JSONArray {
        val raw = prefs(ctx).getString(KEY_TODOS, null) ?: return JSONArray()
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun saveTodos(ctx: Context, arr: JSONArray) {
        prefs(ctx).edit().putString(KEY_TODOS, arr.toString()).apply()
    }

    private fun normalizeTodoStatus(raw: String): String = when (raw.trim().lowercase()) {
        "done", "complete", "completed", "finished", "x", "完成", "已完成" -> "completed"
        "in_progress", "doing", "progress", "running", "~", "进行中" -> "in_progress"
        "cancelled", "canceled", "cancel", "skip", "-", "取消", "已取消" -> "cancelled"
        else -> "pending"
    }

    private fun parseTodoItems(raw: String): List<Triple<String, String, String>>? {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        if (text.startsWith("[") && text.endsWith("]")) {
            try {
                val arr = JSONArray(text)
                val out = ArrayList<Triple<String, String, String>>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i)
                    if (o != null) {
                        val content = o.optString("content").ifBlank { o.optString("text") }.ifBlank { o.optString("title") }.trim()
                        if (content.isNotEmpty()) {
                            out.add(Triple(o.optString("id").trim(), content, normalizeTodoStatus(o.optString("status", "pending"))))
                        }
                    } else {
                        val line = arr.optString(i).trim()
                        if (line.isNotEmpty()) out.add(Triple("", line, "pending"))
                    }
                }
                return out
            } catch (_: Exception) {
                // 不是 JSON，继续按纯文本行解析
            }
        }
        val out = ArrayList<Triple<String, String, String>>()
        for (rawLine in text.lines()) {
            var line = rawLine.trim()
            if (line.isEmpty()) continue
            var status = "pending"
            val checkbox = Regex("^(?:[-*+]\\s*)?\\[([ xX~\\-])\\]\\s*(.+)$").find(line)
            if (checkbox != null) {
                status = normalizeTodoStatus(checkbox.groupValues[1])
                line = checkbox.groupValues[2].trim()
            } else {
                line = line.replace(Regex("^(?:[-*+]\\s+|\\d+[.、)]\\s*)"), "").trim()
            }
            if (line.isNotEmpty()) out.add(Triple("", line, status))
        }
        return out
    }

    private fun nextTodoId(arr: JSONArray, used: MutableSet<String>): String {
        var max = 0
        for (i in 0 until arr.length()) {
            val id = arr.optJSONObject(i)?.optString("id").orEmpty()
            id.toIntOrNull()?.let { if (it > max) max = it }
        }
        var n = max + 1
        while (used.contains(n.toString())) n++
        used.add(n.toString())
        return n.toString()
    }

    private fun formatTodos(arr: JSONArray): String {
        if (arr.length() == 0) return "任务清单为空"
        val pending = ArrayList<String>()
        val doing = ArrayList<String>()
        val done = ArrayList<String>()
        val cancelled = ArrayList<String>()
        val lines = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val content = o.optString("content")
            val st = normalizeTodoStatus(o.optString("status", "pending"))
            val mark = when (st) {
                "completed" -> "[x]"
                "in_progress" -> "[~]"
                "cancelled" -> "[-]"
                else -> "[ ]"
            }
            lines.add("$mark #$id $content")
            when (st) {
                "completed" -> done.add(id)
                "in_progress" -> doing.add(id)
                "cancelled" -> cancelled.add(id)
                else -> pending.add(id)
            }
        }
        return "任务清单（${arr.length()} 项：${pending.size} 待办 / ${doing.size} 进行中 / ${done.size} 已完成${if (cancelled.isNotEmpty()) " / ${cancelled.size} 已取消" else ""}）\n" +
            lines.joinToString("\n")
    }

    private fun registerTodoWrite() {
        ToolRegistry.register(object : Tool {
            override val id = "todo.write"
            override val name = "任务清单"
            override val category = "流程控制"
            override val desc = "维护 AI 的多步任务清单，持久保存。action=replace 覆盖全部（默认）；append 追加；update 按 id 更新 content/status；clear 清空。items 可传 JSON 数组（id/content/status）或每行一条文本；status 支持 pending / in_progress / completed / cancelled。"
            override val params = listOf(
                ToolParam("action", "操作", ParamType.SELECT, "replace / append / update / clear", false, options = listOf("replace", "append", "update", "clear")),
                ToolParam("items", "任务项", ParamType.TEXTAREA, "JSON 数组或每行一条，如：- [ ] 写代码", false),
                ToolParam("id", "任务 ID", ParamType.TEXT, "action=update 时必填", false),
                ToolParam("content", "任务内容", ParamType.TEXT, "action=update 时可选", false),
                ToolParam("status", "任务状态", ParamType.SELECT, "action=update 时可选", false, options = listOf("pending", "in_progress", "completed", "cancelled"))
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                try {
                    val action = p.optStr("action", "replace").trim().lowercase().ifBlank { "replace" }
                    val arr = loadTodos(ctx.app)
                    when (action) {
                        "clear" -> {
                            val empty = JSONArray()
                            saveTodos(ctx.app, empty)
                            return ToolResult.ok("任务清单已清空", mapOf("todo_count" to "0"))
                        }
                        "replace", "append" -> {
                            val itemsVal = p.opt("items")
                            val rawItems = when (itemsVal) {
                                is JSONArray -> itemsVal.toString()
                                null -> ""
                                else -> itemsVal.toString()
                            }
                            val parsed = parseTodoItems(rawItems)
                                ?: return ToolResult.fail("items 解析失败")
                            if (action == "replace") {
                                val fresh = JSONArray()
                                val used = HashSet<String>()
                                for (item in parsed) {
                                    val id = item.first.ifBlank { nextTodoId(fresh, used) }
                                    used.add(id)
                                    fresh.put(JSONObject().put("id", id).put("content", item.second)
                                        .put("status", item.third).put("updatedAt", System.currentTimeMillis()))
                                }
                                saveTodos(ctx.app, fresh)
                                return ToolResult.ok(formatTodos(fresh), mapOf("todo_count" to fresh.length().toString(), "todos_json" to fresh.toString()))
                            } else {
                                val used = HashSet<String>()
                                for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("id")?.let { if (it.isNotEmpty()) used.add(it) }
                                for (item in parsed) {
                                    val id = item.first.ifBlank { nextTodoId(arr, used) }
                                    if (used.contains(id) && item.first.isNotBlank()) {
                                        // append 遇到重复 id 时自动换新 id，避免覆盖已有任务
                                        val newId = nextTodoId(arr, used)
                                        arr.put(JSONObject().put("id", newId).put("content", item.second)
                                            .put("status", item.third).put("updatedAt", System.currentTimeMillis()))
                                    } else {
                                        used.add(id)
                                        arr.put(JSONObject().put("id", id).put("content", item.second)
                                            .put("status", item.third).put("updatedAt", System.currentTimeMillis()))
                                    }
                                }
                                saveTodos(ctx.app, arr)
                                return ToolResult.ok(formatTodos(arr), mapOf("todo_count" to arr.length().toString(), "todos_json" to arr.toString()))
                            }
                        }
                        "update" -> {
                            val id = p.optStr("id").trim()
                            if (id.isEmpty()) return ToolResult.fail("action=update 需要 id")
                            val hasContent = p.has("content") && !p.isNull("content")
                            val hasStatus = p.has("status") && !p.isNull("status")
                            if (!hasContent && !hasStatus) return ToolResult.fail("action=update 至少提供 content 或 status")
                            var found: JSONObject? = null
                            for (i in 0 until arr.length()) {
                                val o = arr.optJSONObject(i)
                                if (o != null && o.optString("id") == id) { found = o; break }
                            }
                            val item = found ?: return ToolResult.fail("未找到任务 id=$id")
                            if (hasContent) {
                                val c = p.optStr("content").trim()
                                if (c.isEmpty()) return ToolResult.fail("content 不能为空")
                                item.put("content", c)
                            }
                            if (hasStatus) item.put("status", normalizeTodoStatus(p.optStr("status")))
                            item.put("updatedAt", System.currentTimeMillis())
                            saveTodos(ctx.app, arr)
                            return ToolResult.ok(formatTodos(arr), mapOf("todo_count" to arr.length().toString(), "todos_json" to arr.toString()))
                        }
                        else -> return ToolResult.fail("未知 action：$action（可用 replace / append / update / clear）")
                    }
                } catch (e: Exception) {
                    return ToolResult.fail("任务清单操作失败：${e.message}")
                }
            }
        })
    }

    // ---------------- 6-9. schedule ----------------

    private fun normalizeMode(raw: String): String {
        return when (raw.trim().lowercase()) {
            "once", "one", "single", "一次", "仅一次" -> ScheduleManager.MODE_ONCE
            "daily", "day", "每天", "每日" -> ScheduleManager.MODE_DAILY
            "weekly", "week", "每周", "按星期", "每星期" -> ScheduleManager.MODE_WEEKLY
            else -> ""
        }
    }

    private fun parseWeekdays(raw: String): MutableList<Int>? {
        val text = raw.trim()
        if (text.isEmpty()) return mutableListOf()
        val out = mutableListOf<Int>()
        val tokens = text.split(Regex("[,，/\\s]+")).filter { it.isNotBlank() }
        for (tok in tokens) {
            val t = tok.trim().lowercase()
            val dow = when (t) {
                "1", "mon", "monday", "一", "周一", "星期一" -> Calendar.MONDAY
                "2", "tue", "tues", "tuesday", "二", "周二", "星期二" -> Calendar.TUESDAY
                "3", "wed", "wednesday", "三", "周三", "星期三" -> Calendar.WEDNESDAY
                "4", "thu", "thur", "thursday", "四", "周四", "星期四" -> Calendar.THURSDAY
                "5", "fri", "friday", "五", "周五", "星期五" -> Calendar.FRIDAY
                "6", "sat", "saturday", "六", "周六", "星期六" -> Calendar.SATURDAY
                "7", "0", "sun", "sunday", "日", "天", "周日", "周天", "星期日", "星期天" -> Calendar.SUNDAY
                else -> return null
            }
            if (!out.contains(dow)) out.add(dow)
        }
        return out
    }

    private fun describeSchedule(item: ScheduleManager.Item): String {
        return "${item.id} | ${"%02d:%02d".format(item.hour, item.minute)} | ${ScheduleManager.repeatText(item)} | ${if (item.enabled) "已启用" else "已停用"} | 下次：${ScheduleManager.nextText(item)} | 指令：${item.message}"
    }

    private fun scheduleJson(item: ScheduleManager.Item): String {
        val days = JSONArray()
        item.weekdays.forEach { days.put(it) }
        return JSONObject()
            .put("id", item.id)
            .put("message", item.message)
            .put("hour", item.hour)
            .put("minute", item.minute)
            .put("mode", item.mode)
            .put("weekdays", days)
            .put("enabled", item.enabled)
            .put("repeat", ScheduleManager.repeatText(item))
            .put("next", ScheduleManager.nextText(item))
            .toString(2)
    }

    private fun registerScheduleTools() {
        ToolRegistry.register(object : Tool {
            override val id = "schedule.create"
            override val name = "创建定时任务"
            override val category = "定时任务"
            override val desc = "创建一个定时 AI 指令（到点自动把 message 发给 AI 执行）。支持 once/daily/weekly；weekly 需填 weekdays，如 1,3,5 或 一,三,五（1=周一，7=周日）。"
            override val params = listOf(
                ToolParam("message", "定时指令", ParamType.TEXTAREA, "例如：查天气并语音播报", required = true),
                ToolParam("hour", "小时", ParamType.NUMBER, "0~23", required = true),
                ToolParam("minute", "分钟", ParamType.NUMBER, "0~59", required = true),
                ToolParam("mode", "重复方式", ParamType.SELECT, "once=仅一次 / daily=每天 / weekly=按星期", false, options = listOf("once", "daily", "weekly")),
                ToolParam("weekdays", "星期几", ParamType.TEXT, "mode=weekly 时必填，如 1,3,5 或 一,三,五", false),
                ToolParam("enabled", "是否启用", ParamType.BOOLEAN, "true", false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val message = p.optStr("message").trim()
                    if (message.isEmpty()) return ToolResult.fail("message 不能为空")
                    val hour = optIntStrict(p, "hour") ?: return ToolResult.fail("hour 必填（0~23）")
                    val minute = optIntStrict(p, "minute") ?: return ToolResult.fail("minute 必填（0~59）")
                    if (hour !in 0..23) return ToolResult.fail("hour 必须在 0~23")
                    if (minute !in 0..59) return ToolResult.fail("minute 必须在 0~59")
                    val mode = normalizeMode(p.optStr("mode", "once").ifBlank { "once" })
                    if (mode.isEmpty()) return ToolResult.fail("mode 无效，可用 once / daily / weekly")
                    val days = parseWeekdays(p.optStr("weekdays"))
                        ?: return ToolResult.fail("weekdays 格式无效，可用 1~7 或 mon,tue,wed,thu,fri,sat,sun 或 一~日")
                    if (mode == ScheduleManager.MODE_WEEKLY && days.isEmpty()) {
                        return ToolResult.fail("mode=weekly 时 weekdays 不能为空")
                    }
                    val enabled = optBool(p, "enabled", true)
                    val item = ScheduleManager.Item(
                        id = Store.newId(),
                        message = message,
                        hour = hour,
                        minute = minute,
                        mode = mode,
                        weekdays = days,
                        enabled = enabled
                    )
                    ScheduleManager.upsert(ctx.app, item)
                    ToolResult.ok("已创建定时任务：\n${describeSchedule(item)}", mapOf("schedule_id" to item.id))
                } catch (e: Exception) {
                    ToolResult.fail("创建定时任务失败：${e.message}")
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "schedule.list"
            override val name = "获取定时任务列表"
            override val category = "定时任务"
            override val desc = "列出所有定时任务，包含任务 ID、时间、重复方式、启用状态、下次触发时间和指令内容。"
            override val params: List<ToolParam> = emptyList()

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val items = ScheduleManager.list(ctx.app)
                    if (items.isEmpty()) return ToolResult.ok("暂无定时任务")
                    val sb = StringBuilder("定时任务（${items.size} 个）：\n")
                    items.forEachIndexed { i, it -> sb.append("${i + 1}. ").append(describeSchedule(it)).append('\n') }
                    ToolResult.ok(sb.toString().trim(), mapOf("count" to items.size.toString()))
                } catch (e: Exception) {
                    ToolResult.fail("获取定时任务列表失败：${e.message}")
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "schedule.view"
            override val name = "查看定时任务"
            override val category = "定时任务"
            override val desc = "按任务 ID 查看单个定时任务的详细配置。"
            override val params = listOf(
                ToolParam("id", "任务 ID", ParamType.TEXT, "先用 schedule.list 获取", required = true)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val id = p.optStr("id").trim()
                    if (id.isEmpty()) return ToolResult.fail("id 不能为空")
                    val item = ScheduleManager.get(ctx.app, id) ?: return ToolResult.fail("未找到定时任务 id=$id")
                    return ToolResult.ok(scheduleJson(item), mapOf("schedule_id" to item.id))
                } catch (e: Exception) {
                    ToolResult.fail("查看定时任务失败：${e.message}")
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "schedule.update"
            override val name = "更新定时任务"
            override val category = "定时任务"
            override val desc = "修改定时任务的指令、时间、重复方式、星期或启用状态；只传需要修改的字段。enabled=false 可暂停，enabled=true 可恢复。"
            override val params = listOf(
                ToolParam("id", "任务 ID", ParamType.TEXT, "先用 schedule.list 获取", required = true),
                ToolParam("message", "新定时指令", ParamType.TEXTAREA, "不修改可留空", required = false),
                ToolParam("hour", "新小时", ParamType.NUMBER, "0~23，不修改可留空", required = false),
                ToolParam("minute", "新分钟", ParamType.NUMBER, "0~59，不修改可留空", required = false),
                ToolParam("mode", "新重复方式", ParamType.SELECT, "once / daily / weekly", false, options = listOf("once", "daily", "weekly")),
                ToolParam("weekdays", "新星期几", ParamType.TEXT, "mode=weekly 时必填，如 1,3,5 或 一,三,五", false),
                ToolParam("enabled", "启用状态", ParamType.BOOLEAN, "true=启用 / false=暂停", false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val id = p.optStr("id").trim()
                    if (id.isEmpty()) return ToolResult.fail("id 不能为空")
                    val item = ScheduleManager.get(ctx.app, id) ?: return ToolResult.fail("未找到定时任务 id=$id")
                    var changed = false
                    if (p.has("message") && !p.isNull("message")) {
                        val msg = p.optStr("message").trim()
                        if (msg.isEmpty()) return ToolResult.fail("message 不能为空")
                        item.message = msg; changed = true
                    }
                    if (p.has("hour") && !p.isNull("hour")) {
                        val h = optIntStrict(p, "hour") ?: return ToolResult.fail("hour 无效")
                        if (h !in 0..23) return ToolResult.fail("hour 必须在 0~23")
                        item.hour = h; changed = true
                    }
                    if (p.has("minute") && !p.isNull("minute")) {
                        val m = optIntStrict(p, "minute") ?: return ToolResult.fail("minute 无效")
                        if (m !in 0..59) return ToolResult.fail("minute 必须在 0~59")
                        item.minute = m; changed = true
                    }
                    if (p.has("mode") && !p.isNull("mode") && p.optStr("mode").isNotBlank()) {
                        val mode = normalizeMode(p.optStr("mode"))
                        if (mode.isEmpty()) return ToolResult.fail("mode 无效，可用 once / daily / weekly")
                        item.mode = mode; changed = true
                    }
                    if (p.has("weekdays") && !p.isNull("weekdays") && p.optStr("weekdays").isNotBlank()) {
                        val days = parseWeekdays(p.optStr("weekdays"))
                            ?: return ToolResult.fail("weekdays 格式无效，可用 1~7 或 mon,tue,wed,thu,fri,sat,sun 或 一~日")
                        item.weekdays = days; changed = true
                    }
                    if (item.mode == ScheduleManager.MODE_WEEKLY && item.weekdays.isEmpty()) {
                        return ToolResult.fail("weekly 任务必须至少选一个星期")
                    }
                    val hasEnabled = p.has("enabled") && !p.isNull("enabled")
                    val newEnabled = if (hasEnabled) optBool(p, "enabled", item.enabled) else item.enabled
                    if (hasEnabled) changed = true
                    if (!changed) return ToolResult.fail("没有要修改的字段，请至少提供 message/hour/minute/mode/weekdays/enabled 之一")
                    if (hasEnabled) {
                        item.enabled = newEnabled
                        ScheduleManager.upsert(ctx.app, item)
                        ScheduleManager.setEnabled(ctx.app, item, newEnabled)
                    } else {
                        ScheduleManager.upsert(ctx.app, item)
                    }
                    ToolResult.ok("已更新定时任务：\n${describeSchedule(item)}", mapOf("schedule_id" to item.id))
                } catch (e: Exception) {
                    ToolResult.fail("更新定时任务失败：${e.message}")
                }
            }
        })
    }
}