package com.autopilot.app.tools

import com.autopilot.app.data.ToolResult
import com.autopilot.app.util.AllFilesAccess
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object FileTools {

    private fun failHint(e: Exception): String {
        val msg = e.message ?: "未知错误"
        val hint = if (msg.contains("Permission", true) || msg.contains("denied", true) ||
            msg.contains("EACCES", true) || msg.contains("没有权限", true) || msg.contains("Operation not permitted", true)
        ) {
            "（Android 11+ 分区存储：写 /sdcard 根目录需要「所有文件访问权限」，未授权时 file.write 会自动降级到 Documents；" +
                "也可以改用应用外部私有目录 /storage/emulated/0/Android/data/com.autopilot.app.mod/files/）"
        } else ""
        return msg + hint
    }

    fun registerAll() {
        ToolRegistry.register(object : Tool {
            override val id = "file.read"
            override val name = "读取文件"
            override val category = "文件操作"
            override val desc = "读取文本文件内容"
            override val params = listOf(
                ToolParam("path", "文件路径", ParamType.TEXT, "", true),
                ToolParam("encoding", "编码", ParamType.TEXT, "默认 UTF-8"),
                ToolParam("max_len", "最大字符数", ParamType.NUMBER, "默认 8000")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val f = File(ctx.substitute(p.optStr("path")))
                    if (!f.exists()) return ToolResult.fail("文件不存在")
                    val max = ctx.substitute(p.optStr("max_len")).toIntOrNull() ?: 8000

                    if (f.length() > 8 * 1024 * 1024) {
                        return ToolResult.fail("文件过大（${f.length() / 1024 / 1024}MB），请用 shell 或分块方式处理")
                    }
                    val text = f.readText(Charsets.UTF_8)
                    ToolResult.ok(text.take(max), mapOf("file_path" to f.absolutePath, "file_size" to f.length().toString()))
                } catch (e: Exception) {
                    ToolResult.fail(failHint(e))
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "file.write"
            override val name = "写入文件"
            override val category = "文件操作"
            override val desc = "将文本写入文件（覆盖或追加）"
            override val params = listOf(
                ToolParam("path", "文件路径", ParamType.TEXT, "", true),
                ToolParam("content", "内容", ParamType.TEXTAREA, "支持变量", true),
                ToolParam("mode", "模式", ParamType.SELECT, "overwrite=覆盖 / append=追加", options = listOf("overwrite", "append"))
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val rawPath = ctx.substitute(p.optStr("path")).trim()
                if (rawPath.isEmpty()) return ToolResult.fail("E_INVALID_ARGS：path 为空。收到参数结构：" + p.toString().take(200))
                val content = ctx.substitute(p.optStr("content"))
                val append = p.optStr("mode", "overwrite") == "append"
                var target = File(rawPath)
                var note = ""

                if (!AllFilesAccess.hasAccess(ctx.app) && AllFilesAccess.isRestrictedPath(target.absolutePath)) {
                    val fallback = AllFilesAccess.fallbackFile(target.absolutePath)
                    note = "\n【E_NEED_ALL_FILES】原目标 $rawPath 需「所有文件访问权限」，已自动降级写入 ${fallback.absolutePath}。" +
                        AllFilesAccess.guideText(ctx.app)
                    target = fallback
                }
                return try {
                    if (target.parentFile?.exists() == false) target.parentFile?.mkdirs()
                    val bytes = content.toByteArray(Charsets.UTF_8)
                    val expected = bytes.size.toLong()
                    val before = if (append) target.length() else 0L
                    FileOutputStream(target, append).use { os ->

                        var off = 0
                        val chunk = 64 * 1024
                        while (off < bytes.size) {
                            val n = minOf(chunk, bytes.size - off)
                            os.write(bytes, off, n)
                            off += n
                        }
                        os.flush()
                    }
                    val after = target.length()
                    val actual = after - before
                    if (actual != expected) {
                        return ToolResult.fail(
                            "E_PARTIAL_WRITE：写入不完整。期望 $expected 字节，实际 $actual 字节（文件当前 $after 字节）。" +
                                "请减少单次写入量或分段重试。路径=${target.absolutePath}"
                        )
                    }
                    ToolResult.ok(
                        "已写入 ${target.absolutePath}（本次 $expected 字节，累计 $after 字节，回读校验通过）$note",
                        mapOf("file_path" to target.absolutePath, "file_size" to after.toString())
                    )
                } catch (e: Exception) {
                    val msg = e.message ?: "未知错误"
                    val code = when {
                        msg.contains("ENOSPC", true) || msg.contains("No space", true) -> "E_NO_SPACE"
                        msg.contains("Permission", true) || msg.contains("EACCES", true) ||
                            msg.contains("denied", true) || msg.contains("Operation not permitted", true) -> "E_PERM_DENIED"
                        msg.contains("Is a directory", true) -> "E_IS_DIR"
                        else -> "E_WRITE_FAILED"
                    }
                    ToolResult.fail("$code：$msg（路径=${target.absolutePath}）" + failHint(e))
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "file.copy"
            override val name = "复制文件/目录"
            override val category = "文件操作"
            override val desc = "复制文件或整个目录"
            override val params = listOf(
                ToolParam("src", "源路径", ParamType.TEXT, "", true),
                ToolParam("dst", "目标路径", ParamType.TEXT, "", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val src = File(ctx.substitute(p.optStr("src"))); val dst = File(ctx.substitute(p.optStr("dst")))
                    if (!src.exists()) return ToolResult.fail("源不存在")
                    if (src.isDirectory) src.copyRecursively(dst, true) else { dst.parentFile?.mkdirs(); src.copyTo(dst, true) }
                    ToolResult.ok("复制完成")
                } catch (e: Exception) {
                    ToolResult.fail(failHint(e))
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "file.move"
            override val name = "移动文件/目录"
            override val category = "文件操作"
            override val desc = "移动文件或目录"
            override val params = listOf(
                ToolParam("src", "源路径", ParamType.TEXT, "", true),
                ToolParam("dst", "目标路径", ParamType.TEXT, "", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val src = File(ctx.substitute(p.optStr("src"))); val dst = File(ctx.substitute(p.optStr("dst")))
                    if (!src.exists()) return ToolResult.fail("源不存在")
                    dst.parentFile?.mkdirs()
                    if (!src.renameTo(dst)) { src.copyRecursively(dst, true); src.deleteRecursively() }
                    ToolResult.ok("移动完成")
                } catch (e: Exception) {
                    ToolResult.fail(failHint(e))
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "file.delete"
            override val name = "删除文件/目录"
            override val category = "文件操作"
            override val desc = "删除文件或目录（可递归）"
            override val params = listOf(ToolParam("path", "路径", ParamType.TEXT, "", true))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val f = File(ctx.substitute(p.optStr("path")))
                    if (!f.exists()) return ToolResult.fail("不存在")
                    val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
                    if (ok) ToolResult.ok("已删除") else ToolResult.fail("删除失败")
                } catch (e: Exception) {
                    ToolResult.fail(failHint(e))
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "file.mkdir"
            override val name = "创建目录"
            override val category = "文件操作"
            override val desc = "递归创建目录"
            override val params = listOf(ToolParam("path", "目录路径", ParamType.TEXT, "", true))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val f = File(ctx.substitute(p.optStr("path")))
                return if (f.mkdirs()) ToolResult.ok("已创建") else ToolResult.fail("创建失败（可能已存在或无权限）")
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "file.zip"
            override val name = "压缩文件"
            override val category = "文件操作"
            override val desc = "将文件/目录压缩为 zip"
            override val params = listOf(
                ToolParam("src", "源路径", ParamType.TEXT, "", true),
                ToolParam("dst", "zip 输出路径", ParamType.TEXT, "", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val src = File(ctx.substitute(p.optStr("src")))
                    val dst = File(ctx.substitute(p.optStr("dst")))
                    if (!src.exists()) return ToolResult.fail("源不存在")
                    dst.parentFile?.mkdirs()
                    ZipOutputStream(dst.outputStream()).use { zos ->
                        fun add(f: File, base: String) {
                            val entryName = if (base.isEmpty()) f.name else "$base/${f.name}"
                            if (f.isDirectory) {
                                zos.putNextEntry(ZipEntry("$entryName/"))
                                f.listFiles()?.forEach { add(it, entryName) }
                            } else {
                                zos.putNextEntry(ZipEntry(entryName))
                                f.inputStream().use { it.copyTo(zos) }
                            }
                            zos.closeEntry()
                        }
                        add(src, "")
                    }
                    ToolResult.ok("已压缩到 ${dst.absolutePath}", mapOf("file_path" to dst.absolutePath))
                } catch (e: Exception) {
                    ToolResult.fail(failHint(e))
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "file.unzip"
            override val name = "解压文件"
            override val category = "文件操作"
            override val desc = "解压 zip 到指定目录"
            override val params = listOf(
                ToolParam("src", "zip 路径", ParamType.TEXT, "", true),
                ToolParam("dst", "解压目录", ParamType.TEXT, "", true)
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                return try {
                    val src = File(ctx.substitute(p.optStr("src"))); val dst = File(ctx.substitute(p.optStr("dst")))
                    if (!src.exists()) return ToolResult.fail("zip 不存在")
                    dst.mkdirs()
                    val baseDir = dst.canonicalFile
                    ZipInputStream(src.inputStream()).use { zis ->
                        var e = zis.nextEntry
                        while (e != null) {

                            val out = File(baseDir, e.name).canonicalFile
                            if (!out.path.startsWith(baseDir.path + File.separator)) {
                                throw RuntimeException("解压条目路径非法（已拦截路径穿越）: ${e.name}")
                            }
                            if (e.isDirectory) out.mkdirs()
                            else {
                                out.parentFile?.mkdirs()
                                out.outputStream().use { zis.copyTo(it) }
                            }
                            zis.closeEntry()
                            e = zis.nextEntry
                        }
                    }
                    ToolResult.ok("解压完成")
                } catch (e: Exception) {
                    ToolResult.fail(failHint(e))
                }
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "file.info"
            override val name = "文件信息"
            override val category = "文件操作"
            override val desc = "获取文件大小、修改时间、路径信息"
            override val params = listOf(ToolParam("path", "路径", ParamType.TEXT, "", true))
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val f = File(ctx.substitute(p.optStr("path")))
                if (!f.exists()) return ToolResult.fail("不存在")
                val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                val o = JSONObject()
                o.put("路径", f.absolutePath); o.put("类型", if (f.isDirectory) "目录" else "文件")
                o.put("大小(字节)", f.length()); o.put("修改时间", fmt.format(java.util.Date(f.lastModified())))
                return ToolResult.ok(o.toString(2), mapOf("file_size" to f.length().toString()))
            }
        })

        ToolRegistry.register(object : Tool {
            override val id = "file.search"
            override val name = "搜索文件"
            override val category = "文件操作"
            override val desc = "按文件名关键词在目录中递归搜索"
            override val params = listOf(
                ToolParam("dir", "搜索目录", ParamType.TEXT, "", true),
                ToolParam("keyword", "关键词", ParamType.TEXT, "文件名包含", true),
                ToolParam("depth", "最大深度", ParamType.NUMBER, "默认 5")
            )
            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
                val dir = File(ctx.substitute(p.optStr("dir")))
                val kw = ctx.substitute(p.optStr("keyword"))
                val maxDepth = ctx.substitute(p.optStr("depth")).toIntOrNull() ?: 5
                if (!dir.exists()) return ToolResult.fail("目录不存在")
                val results = mutableListOf<String>()
                fun walk(f: File, depth: Int) {
                    if (depth > maxDepth) return
                    if (f.isDirectory) f.listFiles()?.forEach { walk(it, depth + 1) }
                    else if (f.name.contains(kw, true)) results.add(f.absolutePath)
                }
                walk(dir, 0)
                return if (results.isEmpty()) ToolResult.ok("未找到匹配文件") else ToolResult.ok(results.joinToString("\n"))
            }
        })
    }
}
